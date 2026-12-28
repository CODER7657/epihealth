package io.github.coder7657.epihealth

import android.content.Context
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Behaves like backend/epihealth/sync.py, and can be told to fail. */
class FakeSync : AutoCloseable {
    private class Row(
        var version: Long,
        var preferences: JSONObject,
    )

    private val web = MockWebServer()
    private val rows = mutableMapOf<String, Row>()
    private var made = 0
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    @Volatile var isOffline = false

    /** Answers every request with this status and body until it is null again. */
    @Volatile var broken: Pair<Int, String>? = null

    init {
        web.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = answer(request)
            }
        web.start()
    }

    val url get() = web.url("/").toString()

    @Synchronized fun codes() = rows.keys.toList()

    @Synchronized fun shared(code: String) = rows[code]?.preferences

    @Synchronized fun forget() = rows.clear()

    @Synchronized
    private fun answer(request: RecordedRequest): MockResponse {
        requests += request
        if (isOffline) return MockResponse.Builder().onResponseStart(SocketEffect.ShutdownConnection).build()
        broken?.let { return reply(it.first, it.second) }
        val sent =
            request.body
                ?.utf8()
                ?.takeIf { it.isNotEmpty() }
                ?.let(::JSONObject)
        if (request.method == "POST") {
            val code = "ABCD-EFGH-JKMN-PQRS-TUVW-XY2" + (3 + made++)
            val row = Row(1, sent!!.getJSONObject("preferences")).also { rows[code] = it }
            return reply(201, state(row).put("code", code).toString())
        }
        val code = request.headers["X-Sync-Code"]
        val row = rows[code] ?: return reply(404, "{}")
        return when (request.method) {
            "GET" -> {
                reply(200, state(row).toString())
            }

            "DELETE" -> {
                reply(204, "").also { rows.remove(code) }
            }

            else -> {
                if (sent!!.getLong("version") != row.version) return reply(409, state(row).toString())
                row.version++
                row.preferences = sent.getJSONObject("preferences")
                reply(200, state(row).toString())
            }
        }
    }

    private fun state(row: Row) = JSONObject().put("version", row.version).put("preferences", row.preferences)

    private fun reply(
        code: Int,
        body: String,
    ) = MockResponse
        .Builder()
        .code(code)
        .apply { if (code != 204) body(body) }
        .build()

    override fun close() = web.close()
}

/** A phone of its own: its choices and its private files. */
internal class Phone(
    val name: String,
) {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    val folder = File(app.cacheDir, name).apply { mkdirs() }
    private val context =
        object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = folder
        }
    val store = app.getSharedPreferences(name, Context.MODE_PRIVATE)
    val storage = SyncStorage(context)
    val file = File(folder, "shared-choices")
}
