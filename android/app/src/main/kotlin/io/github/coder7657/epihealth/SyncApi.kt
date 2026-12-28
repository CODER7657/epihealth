package io.github.coder7657.epihealth

import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.StringReader
import java.util.Locale
import java.util.concurrent.TimeUnit

internal enum class Choice(
    val key: String,
) {
    READ("read_aloud"),
    PICTURE("picture_3d"),
    CLICKS("dial_clicks"),
}

internal data class SyncChoices(
    val read: Boolean,
    val picture: Boolean,
    val clicks: Boolean,
) {
    operator fun get(choice: Choice) =
        when (choice) {
            Choice.READ -> read
            Choice.PICTURE -> picture
            Choice.CLICKS -> clicks
        }

    fun with(edits: Map<Choice, Boolean>) =
        SyncChoices(
            edits[Choice.READ] ?: read,
            edits[Choice.PICTURE] ?: picture,
            edits[Choice.CLICKS] ?: clicks,
        )
}

internal data class SharedChoices(
    val version: Long,
    val choices: SyncChoices,
)

// Keep the bearer code out of generated toString methods.
internal class SyncCode private constructor(
    val grouped: String,
) {
    companion object {
        fun read(input: String): SyncCode? {
            if (input.length > 128 || input.any { it.code > 127 }) return null
            val compact = input.filterNot { it == '-' || it in " \t\r\n" }.uppercase(Locale.ROOT)
            if (compact.length != 24 || compact.any { it !in "ABCDEFGHJKMNPQRSTUVWXYZ23456789" }) return null
            return SyncCode(compact.chunked(4).joinToString("-"))
        }
    }
}

internal sealed interface SyncReply {
    class State(
        val shared: SharedChoices,
        val code: SyncCode? = null,
        val conflict: Boolean = false,
    ) : SyncReply

    data object Deleted : SyncReply

    enum class Failure : SyncReply { OFFLINE, MISSING, LIMITED, UNAVAILABLE, BROKEN }
}

internal interface SyncServer {
    suspend fun create(choices: SyncChoices): SyncReply

    suspend fun read(code: SyncCode): SyncReply

    suspend fun update(
        code: SyncCode,
        version: Long,
        choices: SyncChoices,
    ): SyncReply

    suspend fun delete(code: SyncCode): SyncReply
}

internal class SyncApi(
    baseUrl: String,
) : SyncServer {
    private val url =
        baseUrl
            .toHttpUrl()
            .newBuilder()
            .query(null)
            .fragment(null)
            .addPathSegments("api/sync")
            .build()
    private val client =
        OkHttpClient
            .Builder()
            .callTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            // As in [Api]: a kept connection is dead after airplane mode.
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .build()

    override suspend fun create(choices: SyncChoices) = request("POST", choices = choices)

    override suspend fun read(code: SyncCode) = request("GET", code)

    override suspend fun update(
        code: SyncCode,
        version: Long,
        choices: SyncChoices,
    ) = request("PUT", code, choices, version)

    override suspend fun delete(code: SyncCode) = request("DELETE", code)

    private suspend fun request(
        method: String,
        code: SyncCode? = null,
        choices: SyncChoices? = null,
        version: Long? = null,
    ): SyncReply {
        val body =
            choices?.let { selected ->
                val fields = Choice.entries.joinToString(",") { field -> "\"${field.key}\":${selected[field]}" }
                val revision = version?.let { "\"version\":$it," }.orEmpty()
                "{${revision}\"preferences\":{$fields,\"language\":\"en\"}}"
                    .toRequestBody("application/json".toMediaType())
            }
        val request =
            Request
                .Builder()
                .url(url)
                .method(method, body)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-store")
                .header("User-Agent", "EpiHealth-Android")
                .apply { code?.let { header("X-Sync-Code", it.grouped) } }
                .build()
        return suspendCancellableCoroutine { waiting ->
            val call = client.newCall(request)
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) = waiting.resume(SyncReply.Failure.OFFLINE) { _, _, _ -> }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) = waiting.resume(response.use { checked(it, method, version, choices) }) { _, _, _ -> }
                },
            )
        }
    }

    private fun checked(
        response: Response,
        method: String,
        version: Long?,
        sent: SyncChoices?,
    ): SyncReply {
        val status = response.code
        when (status) {
            404 -> return SyncReply.Failure.MISSING
            429 -> return SyncReply.Failure.LIMITED
            503 -> return SyncReply.Failure.UNAVAILABLE
        }
        if (method == "DELETE" && status == 204) return SyncReply.Deleted
        val created = method == "POST" && status == 201
        val conflict = method == "PUT" && status == 409
        if (!created && !conflict && !(status == 200 && method in setOf("GET", "PUT"))) {
            return SyncReply.Failure.BROKEN
        }
        return try {
            val source = response.body.source()
            require(!source.request(1025))
            val state = parse(source.readUtf8(), created, conflict)
            val shared = state.shared
            if (created) require(shared.version == 1L && shared.choices == sent)
            if (version != null) {
                if (conflict) {
                    require(shared.version != version)
                } else {
                    require(shared.version - 1 == version && shared.choices == sent)
                }
            }
            state
        } catch (_: IllegalArgumentException) {
            SyncReply.Failure.BROKEN
        } catch (_: IllegalStateException) {
            SyncReply.Failure.BROKEN
        } catch (_: IOException) {
            SyncReply.Failure.BROKEN
        }
    }

    private fun parse(
        body: String,
        created: Boolean,
        conflict: Boolean,
    ): SyncReply.State =
        JsonReader(StringReader(body)).use { json ->
            var version: Long? = null
            var choices: SyncChoices? = null
            var code: SyncCode? = null
            json.fields { field ->
                when (field) {
                    "version" -> {
                        require(json.peek() == JsonToken.NUMBER)
                        version = json.nextString().toLong().also { require(it > 0) }
                    }

                    "preferences" -> {
                        choices = json.preferences()
                    }

                    "code" -> {
                        require(created && json.peek() == JsonToken.STRING)
                        code = requireNotNull(SyncCode.read(json.nextString()))
                    }

                    else -> {
                        error("Unknown field")
                    }
                }
            }
            require(json.peek() == JsonToken.END_DOCUMENT && (!created || code != null))
            SyncReply.State(SharedChoices(requireNotNull(version), requireNotNull(choices)), code, conflict)
        }

    private fun JsonReader.preferences(): SyncChoices {
        val values = mutableMapOf<Choice, Boolean>()
        var english = false
        fields { field ->
            if (field == "language") {
                require(peek() == JsonToken.STRING && nextString() == "en")
                english = true
            } else {
                val choice = requireNotNull(Choice.entries.find { it.key == field })
                values[choice] = nextBoolean()
            }
        }
        require(english && values.size == Choice.entries.size)
        return SyncChoices(
            values.getValue(Choice.READ),
            values.getValue(Choice.PICTURE),
            values.getValue(Choice.CLICKS),
        )
    }

    private inline fun JsonReader.fields(read: (String) -> Unit) {
        val seen = mutableSetOf<String>()
        beginObject()
        while (hasNext()) {
            val field = nextName()
            require(seen.add(field))
            read(field)
        }
        endObject()
    }
}
