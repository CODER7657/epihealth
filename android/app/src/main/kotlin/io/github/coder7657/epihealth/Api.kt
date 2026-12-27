package io.github.coder7657.epihealth

import io.github.coder7657.epihealth.core.AnswerReader
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.City
import io.github.coder7657.epihealth.core.Conditions
import io.github.coder7657.epihealth.core.ZoneList
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Every call gives a checked answer, or null when there is none to trust. */
interface Server {
    suspend fun city(): City?

    suspend fun zones(): ZoneList?

    /** Takes an [Area], so an exact place can't be sent by mistake. */
    suspend fun conditions(area: Area): Conditions?
}

/** Reads the EpiHealth server. */
class Api(
    baseUrl: String,
    maxSeconds: Long = 20,
) : Server {
    private val base = baseUrl.toHttpUrl()
    private val client =
        OkHttpClient
            .Builder()
            .callTimeout(maxSeconds, TimeUnit.SECONDS)
            // The server never redirects. Following one could take the area to another site.
            .followRedirects(false)
            // A new connection each time: a kept one is dead after airplane mode, and waiting for it takes 20 seconds.
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .followSslRedirects(false)
            .build()

    override suspend fun city(): City? = get("city", AnswerReader::city)

    override suspend fun zones(): ZoneList? = get("zones", AnswerReader::zones)

    override suspend fun conditions(area: Area): Conditions? =
        get(
            "conditions",
            { AnswerReader.conditions(it, area) },
            "lat" to area.lat.toString(),
            "lon" to area.lon.toString(),
        )

    private suspend fun <T : Any> get(
        path: String,
        read: (String) -> T,
        vararg query: Pair<String, String>,
    ): T? {
        val url = base.newBuilder().addPathSegments("api/$path")
        query.forEach { (name, value) -> url.addQueryParameter(name, value) }
        val request =
            Request
                .Builder()
                .url(url.build())
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .header("User-Agent", "EpiHealth-Android")
                .build()
        return suspendCancellableCoroutine { waiting ->
            val call = client.newCall(request)
            waiting.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) = waiting.resume(null) { _, _, _ -> }

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) = waiting.resume(checked(response, read)) { _, _, _ -> }
                },
            )
        }
    }

    private fun <T : Any> checked(
        response: Response,
        read: (String) -> T,
    ): T? =
        try {
            response.use {
                val source = it.body.source()
                // Never reads an endless answer into memory.
                if (it.code != 200 || source.request(MAX_BYTES + 1)) null else read(source.readUtf8())
            }
        } catch (_: Exception) {
            null // whatever went wrong, there is no answer to trust
        } catch (_: OutOfMemoryError) {
            null // an old phone and a huge list: better "can't check" than a crash
        }

    companion object {
        /** The largest list that the server can make, 500 zones with 500 points each, has 10.2 MB. */
        const val MAX_BYTES = 16L * 1024 * 1024
    }
}
