package io.github.coder7657.epihealth

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Against the real backend, started by hand with its memory store. Set EPIHEALTH_SYNC_URL to its
 * address; without it this is skipped. It uses up the server's limits, so restart it for each run.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RealServerSyncTest {
    /** Passes bytes on to the server, keeps what the app sent, and can lose the connection. */
    private class Relay(
        address: URI,
    ) : AutoCloseable {
        private val server = ServerSocket(0)
        private val sent = CopyOnWriteArrayList<ByteArrayOutputStream>()

        @Volatile var isDown = false
        val url = "http://127.0.0.1:${server.localPort}/"
        val requests get() = sent.map { it.toString("UTF-8") }.filter { it.isNotEmpty() }

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val phone =
                        try {
                            server.accept()
                        } catch (_: IOException) {
                            break
                        }
                    if (isDown) {
                        phone.close()
                        continue
                    }
                    val real = Socket(address.host, address.port)
                    val copy = ByteArrayOutputStream().also { sent += it }
                    pass(phone, real, copy)
                    pass(real, phone, null)
                }
            }
        }

        private fun pass(
            from: Socket,
            to: Socket,
            copy: ByteArrayOutputStream?,
        ) = thread(isDaemon = true) {
            try {
                val bytes = ByteArray(4096)
                while (true) {
                    val count = from.getInputStream().read(bytes)
                    if (count < 0) break
                    copy?.write(bytes, 0, count)
                    to.getOutputStream().write(bytes, 0, count)
                }
                to.close()
            } catch (_: IOException) {
                to.close()
            }
        }

        override fun close() = server.close()
    }

    private class Device(
        val phone: Phone,
        url: String,
        scope: CoroutineScope,
    ) {
        val choices = Choices(phone.store)
        val sync = ChoiceSync(choices, phone.storage, SyncApi(url), scope)

        suspend fun settle() = withTimeout(30_000) { while (sync.isBusy) delay(5) }

        suspend fun reopen() {
            sync.closed()
            sync.opened()
            settle()
        }
    }

    @Test
    fun `two phones against the real server`() {
        val address = System.getenv("EPIHEALTH_SYNC_URL")
        assumeTrue("no server address given", !address.isNullOrBlank())
        Relay(URI(address)).use { relay -> runBlocking { story(relay, this) } }
    }

    private suspend fun story(
        relay: Relay,
        outer: CoroutineScope,
    ) {
        val scope = CoroutineScope(outer.coroutineContext + Job())

        fun device(name: String) = Device(Phone("real-$name"), relay.url, scope)
        var first = device("first")
        val second = device("second")

        // Make a code, type it on the second.
        first.choices.chooseReadAloud(true)
        first.sync.opened()
        first.sync.make()
        first.settle()
        assertEquals(null, first.sync.message)
        val code = checkNotNull(first.sync.shownCode)
        second.sync.opened()
        second.sync.join(" " + code.grouped.lowercase().replace('-', ' ') + " ")
        second.settle()
        assertEquals(null, second.sync.message)
        assertTrue(second.choices.readAloud)

        suspend fun shared(): SharedChoices {
            val reply = SyncApi(relay.url).read(code)
            return (reply as SyncReply.State).shared
        }

        // Changes on both sides.
        first.choices.choosePicture(false)
        first.settle()
        second.reopen()
        assertFalse(second.choices.showPicture)
        second.choices.chooseClicks(false)
        second.settle()
        first.reopen()
        assertFalse(first.choices.dialClicks)

        // The second is behind and changes another switch.
        first.choices.chooseReadAloud(false)
        first.settle()
        second.choices.choosePicture(true)
        second.settle()
        assertFalse(second.choices.readAloud)
        assertEquals(SyncChoices(read = false, picture = true, clicks = false), shared().choices)

        // The second is behind and changes the same switch: the later change stays.
        first.reopen()
        first.choices.chooseClicks(true)
        first.settle()
        second.choices.chooseClicks(false)
        second.settle()
        assertFalse(shared().choices.clicks)
        first.reopen()
        assertFalse(first.choices.dialClicks)

        // Server gone and back, with the app ended in between.
        val before = shared().version
        relay.isDown = true
        first.choices.chooseClicks(true)
        first.settle()
        second.choices.chooseReadAloud(true)
        second.settle()
        assertEquals(null, first.sync.message)
        relay.isDown = false
        assertEquals(before, shared().version)
        first = device("first")
        first.sync.opened()
        first.settle()
        second.reopen()
        first.reopen()
        assertEquals(SyncChoices(read = true, picture = true, clicks = true), shared().choices)
        assertEquals(shared().choices, first.choices.forSync())
        assertEquals(shared().choices, second.choices.forSync())

        // Stop on one device.
        second.sync.stop()
        first.choices.choosePicture(false)
        first.settle()
        second.reopen()
        assertTrue(second.choices.showPicture)
        assertFalse(shared().choices.picture)

        // Delete everywhere, first without the server.
        second.sync.join(code.grouped)
        second.settle()
        relay.isDown = true
        first.sync.deleteShared()
        first.settle()
        assertEquals(R.string.sync_offline_delete, first.sync.message)
        assertTrue(first.sync.isLinked)
        relay.isDown = false
        first.sync.deleteShared()
        first.settle()
        assertEquals(R.string.sync_deleted, first.sync.message)
        second.reopen() // the first wrong code the server counts
        assertEquals(R.string.sync_gone, second.sync.message)
        assertFalse(second.choices.showPicture)

        // Wrong codes until the limit: twenty in ten minutes for one address.
        val third = device("third")
        third.sync.opened()
        var misses = 1
        while (misses <= 30) {
            third.sync.join(code.grouped)
            third.settle()
            if (third.sync.message != R.string.sync_no_code) break
            misses++
        }
        assertEquals(20, misses)
        assertEquals(R.string.sync_limited, third.sync.message)

        // Five new codes in ten minutes; one was made above. The right code waits too.
        repeat(4) {
            third.sync.make()
            third.settle()
            assertTrue(third.sync.isLinked)
            if (it < 3) third.sync.stop()
        }
        third.reopen()
        assertEquals(R.string.sync_limited, third.sync.message)
        assertTrue(third.sync.isLinked)
        third.sync.stop()
        third.sync.make()
        third.settle()
        assertEquals(R.string.sync_limited, third.sync.message)

        // Only the four choices went out, and no code in an address.
        val allowed = setOf("read_aloud", "picture_3d", "dial_clicks", "language")
        relay.requests.forEach { request ->
            assertTrue(request.substringBefore("\r\n").matches(Regex("(GET|PUT|POST|DELETE) /api/sync HTTP/1\\.1")))
            val body = request.substringAfter("\r\n\r\n")
            if (body.isNotEmpty()) {
                val preferences = JSONObject(body).getJSONObject("preferences")
                assertEquals(allowed, preferences.keys().asSequence().toSet())
            }
        }
        scope.cancel()
    }
}
