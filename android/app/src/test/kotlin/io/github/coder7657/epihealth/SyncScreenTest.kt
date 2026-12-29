package io.github.coder7657.epihealth

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Known
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private const val CODE = "ABCD-EFGH-JKMN-PQRS-TUVW-XY23"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35], qualifiers = "w360dp-h800dp")
class SyncScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val phone = Phone("screen")
    private val choices = Choices(phone.store)

    /** Answers at once. */
    private val server =
        object : SyncServer {
            var shared = SharedChoices(1, SyncChoices(read = false, picture = true, clicks = true))

            override suspend fun create(choices: SyncChoices) = SyncReply.State(shared, SyncCode.read(CODE))

            override suspend fun read(code: SyncCode) = SyncReply.State(shared)

            override suspend fun update(
                code: SyncCode,
                version: Long,
                choices: SyncChoices,
            ) = SyncReply.State(SharedChoices(version + 1, choices))

            override suspend fun delete(code: SyncCode) = SyncReply.Deleted
        }
    private val sync = ChoiceSync(choices, phone.storage, server, CoroutineScope(Dispatchers.Unconfined))
    private val tools = DayTools(choices = choices).also { it.sync = sync }

    private fun show() {
        tools.open(Page.SETTINGS)
        val state = ScreenState(Known().reportAt(0), null, Access.NONE, false)
        compose.setContent { EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) } }
    }

    private fun text(id: Int) = compose.onNodeWithText(app.getString(id))

    private fun tap(id: Int) = text(id).performScrollTo().performClick()

    @Test
    fun `make a code, hear it, copy it, delete everywhere after one question`() {
        show()
        tap(R.string.sync_title)
        tap(R.string.sync_make)
        text(R.string.sync_linked).assertExists()
        compose.onNodeWithText("ABCD").assertDoesNotExist()
        compose
            .onNodeWithContentDescription("Your code. A B C D, E F G H", substring = true)
            .assertExists()
        text(R.string.sync_warning).assertExists()
        tap(R.string.sync_copy)
        val clip = app.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals(CODE, clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras!!.getBoolean("android.content.extra.IS_SENSITIVE"))
        text(R.string.sync_copied).assertExists()
        tap(R.string.sync_delete)
        assertTrue("asks first", sync.isLinked)
        tap(R.string.keep)
        tap(R.string.sync_delete)
        tap(R.string.sync_delete_confirm)
        assertFalse(sync.isLinked)
        text(R.string.sync_deleted).assertExists()
    }

    @Test
    fun `type a code and stop`() {
        show()
        tap(R.string.sync_title)
        tap(R.string.sync_type)
        compose.onNodeWithText(app.getString(R.string.sync_type)).performTextInput("abcd")
        compose.onNodeWithText("The other device’s choices will replace the ones on this device.").assertExists()
        tap(R.string.sync_join)
        text(R.string.sync_bad_code).assertExists()
        compose.onNodeWithText("abcd").performTextInput(CODE.lowercase().replace('-', ' ') + " ")
        tap(R.string.sync_cancel_code)
        tap(R.string.sync_type)
        compose.onNodeWithText(app.getString(R.string.sync_type)).performTextInput(CODE.lowercase())
        tap(R.string.sync_join)
        text(R.string.sync_linked).assertExists()
        tap(R.string.sync_stop)
        text(R.string.sync_stopped).assertExists()
        assertFalse(sync.isLinked)
    }

    @Test
    fun `delete my choices says the shared copy stays and forgets the code`() {
        sync.make()
        show()
        tap(R.string.delete_choices)
        text(R.string.sync_delete_note).assertExists()
        compose
            .onAllNodesWithText(app.getString(R.string.delete))
            .onLast()
            .performScrollTo()
            .performClick()
        compose.waitForIdle()
        assertFalse(phone.file.exists())
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h480dp", fontScale = 2f)
    fun `large text keeps every part reachable`() {
        sync.make()
        show()
        tap(R.string.sync_title)
        listOf(R.string.sync_copy, R.string.sync_stop, R.string.sync_delete, R.string.sync_back).forEach {
            text(it).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(20.dp)
        }
    }

    @Test
    fun `a typed code is not put into the saved screen state`() {
        val registry = SaveableStateRegistry(null) { true }
        tools.open(Page.SYNC)
        val state = ScreenState(Known().reportAt(0), null, Access.NONE, false)
        compose.setContent {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                EpiHealthTheme { EpiHealthScreen(state, Actions(), tools) }
            }
        }
        tap(R.string.sync_type)
        compose.onNodeWithText(app.getString(R.string.sync_type)).performTextInput(CODE)
        compose.waitForIdle()
        val saved =
            registry
                .performSave()
                .values
                .flatten()
                .map { (it as? State<*>)?.value ?: it }
        assertTrue("the open field is remembered", true in saved)
        assertFalse(saved.toString(), saved.toString().contains(CODE))
    }

    @Test
    fun `one device alone is not told that two share`() {
        sync.make()
        show()
        tap(R.string.sync_title)
        compose.onNodeWithText("This device is sharing its choices").assertExists()
    }
}
