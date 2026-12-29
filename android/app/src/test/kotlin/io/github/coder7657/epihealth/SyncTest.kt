package io.github.coder7657.epihealth

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val CODE = "ABCD-EFGH-JKMN-PQRS-TUVW-XY23"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SyncTest {
    private val web = FakeSync()

    @After
    fun stop() = web.close()

    private class Device(
        val phone: Phone,
        url: String,
        scope: CoroutineScope,
    ) {
        val choices = Choices(phone.store)
        var applied = 0
        val sync = ChoiceSync(choices, phone.storage, SyncApi(url), scope) { applied++ }

        suspend fun settle() = withTimeout(10_000) { while (sync.isBusy) delay(5) }
    }

    private fun devices(run: suspend (device: (String) -> Device) -> Unit) =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + Job())
            try {
                run { Device(Phone(it), web.url, scope) }
            } finally {
                scope.cancel()
            }
        }

    /** Two phones that share, both open. */
    private suspend fun pair(device: (String) -> Device): Pair<Device, Device> {
        val first = device("first")
        val second = device("second")
        first.sync.opened()
        first.sync.make()
        first.settle()
        second.sync.opened()
        second.sync.join(checkNotNull(first.sync.shownCode).grouped)
        second.settle()
        return first to second
    }

    private fun Device.reopen() {
        sync.closed()
        sync.opened()
    }

    @Test
    fun `two devices share changes both ways`() =
        devices { device ->
            val first = device("first").apply { choices.chooseReadAloud(true) }
            val second = device("second")
            first.sync.opened()
            first.sync.make()
            first.settle()
            second.sync.opened()
            second.sync.join(" abcd efgh-jkmn pqrs tuvw xy23 ")
            second.settle()
            assertTrue(second.choices.readAloud)
            assertEquals(1, second.applied)
            assertNull("only the first device shows the code", second.sync.shownCode)
            assertEquals(CODE, first.sync.shownCode?.grouped)

            second.choices.chooseClicks(false)
            second.settle()
            first.reopen()
            first.settle()
            assertFalse(first.choices.dialClicks)
            assertFalse(Choices(first.phone.store).dialClicks)
        }

    @Test
    fun `only the four choices are sent and the code is never in an address`() =
        devices { device ->
            val (first, _) = pair(device)
            first.choices.choosePicture(false)
            first.settle()
            val bodies = web.requests.mapNotNull { it.body?.utf8()?.takeIf(String::isNotEmpty) }.map(::JSONObject)
            assertEquals(2, bodies.size)
            assertEquals(setOf("preferences"), bodies[0].keys().asSequence().toSet())
            assertEquals(setOf("preferences", "version"), bodies[1].keys().asSequence().toSet())
            bodies.forEach { body ->
                assertEquals(
                    setOf("read_aloud", "picture_3d", "dial_clicks", "language"),
                    body
                        .getJSONObject("preferences")
                        .keys()
                        .asSequence()
                        .toSet(),
                )
            }
            web.requests.forEach { assertEquals("/api/sync", it.target) }
        }

    @Test
    fun `after a conflict only my own change goes on top`() =
        devices { device ->
            val (first, second) = pair(device)
            // The same switch and another one change elsewhere.
            first.choices.chooseReadAloud(true)
            first.settle()
            first.choices.chooseClicks(false)
            first.settle()
            second.choices.choosePicture(false)
            second.settle()
            val shared = web.shared(CODE)!!
            assertTrue(shared.getBoolean("read_aloud"))
            assertFalse(shared.getBoolean("dial_clicks"))
            assertFalse(shared.getBoolean("picture_3d"))
            assertTrue(second.choices.readAloud)
            assertFalse(second.choices.dialClicks)
            assertNull(second.sync.message)
        }

    @Test
    fun `the newest change of the same switch wins a conflict`() =
        devices { device ->
            val (first, second) = pair(device)
            first.choices.chooseClicks(false)
            first.settle()
            second.choices.chooseClicks(false)
            second.settle()
            second.choices.chooseClicks(true)
            second.settle()
            assertTrue(web.shared(CODE)!!.getBoolean("dial_clicks"))
            assertTrue(second.choices.dialClicks)
        }

    @Test
    fun `without network a change stays, survives a restart and is sent later`() =
        devices { device ->
            val (first, _) = pair(device)
            web.isOffline = true
            first.choices.chooseClicks(false)
            first.settle()
            assertNull("no nagging", first.sync.message)
            assertTrue(
                "kept for later",
                first.phone.file
                    .readText()
                    .endsWith("--0"),
            )
            assertFalse(first.choices.dialClicks)
            // Android ends the app, and another device changes something meanwhile.
            web.isOffline = false
            web.shared(CODE)!!.put("read_aloud", true)
            val again = device("first")
            assertTrue(again.sync.isLinked)
            assertEquals(CODE, again.sync.shownCode?.grouped)
            again.sync.opened()
            again.settle()
            assertFalse(web.shared(CODE)!!.getBoolean("dial_clicks"))
            assertTrue(again.choices.readAloud)
            assertFalse(again.choices.dialClicks)
        }

    @Test
    fun `opening the app reads at once after a failure`() =
        devices { device ->
            val (first, _) = pair(device)
            web.broken = 503 to "{}"
            first.reopen()
            first.settle()
            assertEquals(R.string.sync_unavailable, first.sync.message)
            web.broken = null
            web.shared(CODE)!!.put("dial_clicks", false)
            first.reopen()
            first.settle()
            assertFalse(first.choices.dialClicks)
            assertNull(first.sync.message)
        }

    @Test
    fun `gone shared choices keep the local ones and forget the code`() =
        devices { device ->
            val (first, _) = pair(device)
            first.choices.chooseReadAloud(true)
            first.settle()
            web.forget()
            first.reopen()
            first.settle()
            assertEquals(R.string.sync_gone, first.sync.message)
            assertFalse(first.sync.isLinked)
            assertTrue(first.choices.readAloud)
            assertFalse(first.phone.file.exists())
        }

    @Test
    fun `failures have their own words and change nothing`() =
        devices { device ->
            val phone = device("first")
            phone.sync.opened()
            val cases =
                listOf(
                    (429 to "{}") to R.string.sync_limited,
                    (503 to "{}") to R.string.sync_unavailable,
                    (404 to "{}") to R.string.sync_unavailable,
                    (500 to "oops") to R.string.sync_broken,
                    (201 to "") to R.string.sync_broken,
                    (201 to "<html>") to R.string.sync_broken,
                    (201 to """{"code":"$CODE","version":1}""") to R.string.sync_broken,
                    (201 to "[".repeat(100_000)) to R.string.sync_broken,
                    (201 to " ".repeat(5_000_000)) to R.string.sync_broken,
                )
            cases.forEach { (answer, words) ->
                web.broken = answer
                phone.sync.make()
                phone.settle()
                assertEquals(answer.first.toString() + answer.second.take(40), words, phone.sync.message)
                assertFalse(phone.sync.isLinked)
            }
            web.broken = null
            web.isOffline = true
            phone.sync.make()
            phone.settle()
            assertEquals(R.string.sync_offline_setup, phone.sync.message)
            assertFalse(phone.phone.file.exists())
        }

    @Test
    fun `a broken answer while sharing keeps the choices and the code`() =
        devices { device ->
            val (first, _) = pair(device)
            val bad =
                """{"version":9,"preferences":{"read_aloud":"yes","picture_3d":false,"dial_clicks":false,"language":"en"}}"""
            web.broken = 200 to bad
            first.reopen()
            first.settle()
            assertEquals(R.string.sync_broken, first.sync.message)
            assertTrue(first.sync.isLinked)
            assertTrue(first.choices.showPicture)
        }

    @Test
    fun `wrong codes`() =
        devices { device ->
            val phone = device("first")
            listOf("", "ABCD", CODE + "2", CODE.replace('A', '0'), CODE.replace('A', 'é'), "A".repeat(10_000)).forEach {
                phone.sync.join(it)
                assertEquals(R.string.sync_bad_code, phone.sync.message)
            }
            assertTrue(web.requests.isEmpty())
            phone.sync.join(CODE)
            phone.settle()
            assertEquals(R.string.sync_no_code, phone.sync.message)
            assertFalse(phone.sync.isLinked)
        }

    @Test
    fun `stop keeps the shared copy and delete removes it`() =
        devices { device ->
            val (first, second) = pair(device)
            second.sync.stop()
            assertFalse(second.sync.isLinked)
            assertFalse(second.phone.file.exists())
            assertEquals(1, web.codes().size)
            web.isOffline = true
            first.sync.deleteShared()
            first.settle()
            assertEquals(R.string.sync_offline_delete, first.sync.message)
            assertTrue(first.sync.isLinked)
            web.isOffline = false
            first.sync.deleteShared()
            first.settle()
            assertEquals(R.string.sync_deleted, first.sync.message)
            assertFalse(first.sync.isLinked)
            assertTrue(web.codes().isEmpty())
        }

    @Test
    fun `delete my choices forgets the code and says nothing about sharing never started`() =
        devices { device ->
            val (first, _) = pair(device)
            first.choices.deleteAll()
            assertFalse(first.sync.isLinked)
            assertFalse(first.phone.file.exists())
            assertFalse(device("first").sync.isLinked)
            val alone = device("alone")
            alone.sync.typed = "ABCD"
            alone.choices.deleteAll()
            assertNull(alone.sync.message)
            assertEquals("a half typed code goes too", "", alone.sync.typed)
        }

    @Test
    fun `delete my choices while a code is being made leaves no code`() =
        devices { device ->
            val phone = device("first")
            phone.sync.make()
            phone.choices.deleteAll()
            delay(300)
            assertFalse(phone.sync.isLinked)
            assertFalse(phone.sync.isBusy)
            assertFalse(phone.phone.file.exists())
        }

    @Test
    fun `a damaged file means not shared`() {
        val phone = Phone("damaged")
        listOf("", "junk", "$CODE\nmaybe\n---", "$CODE\ntrue\n-").forEach {
            phone.file.writeText(it)
            assertNull(it, phone.storage.read())
        }
    }

    @Test
    fun `a phone without a voice stays silent whatever the other chose`() {
        val choices = Choices()
        choices.turnOffUnavailableVoice()
        choices.applySync(SyncChoices(read = true, picture = true, clicks = true))
        assertFalse(choices.readAloud)
        choices.chooseReadAloud(true)
        choices.applySync(SyncChoices(read = true, picture = true, clicks = true))
        assertTrue(choices.readAloud)
    }

    private class Limited : SyncServer {
        var answer: SyncReply = SyncReply.Failure.OFFLINE
        var updates = 0
        private val first = SharedChoices(1, SyncChoices(read = false, picture = true, clicks = true))

        override suspend fun create(choices: SyncChoices) = SyncReply.State(first, SyncCode.read(CODE))

        override suspend fun read(code: SyncCode) = SyncReply.State(first)

        override suspend fun update(
            code: SyncCode,
            version: Long,
            choices: SyncChoices,
        ) = answer.also { updates++ }

        override suspend fun delete(code: SyncCode) = SyncReply.Deleted
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun retries(
        failure: SyncReply,
        wait: Long,
    ) = runTest {
        val server = Limited().apply { answer = failure }
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val choices = Choices()
        val sync = ChoiceSync(choices, Phone("retry$wait").storage, server, scope)
        sync.opened()
        sync.make()
        scope.runCurrent()
        choices.chooseClicks(false)
        scope.runCurrent()
        assertEquals(1, server.updates)
        choices.chooseClicks(true)
        advanceTimeBy(wait - 1)
        assertEquals("waits", 1, server.updates)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(2, server.updates)
        sync.closed()
        advanceTimeBy(wait * 3)
        assertEquals("nothing in the background", 2, server.updates)
        scope.cancel()
    }

    @Test
    fun `no network is tried again after a minute`() = retries(SyncReply.Failure.OFFLINE, 60_000)

    @Test
    fun `too many tries wait ten minutes`() = retries(SyncReply.Failure.LIMITED, 600_000)
}
