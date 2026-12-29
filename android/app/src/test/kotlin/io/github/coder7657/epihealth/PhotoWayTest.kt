package io.github.coder7657.epihealth

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.LabelField
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.Per
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** A real photo file on its whole way through the activity. Only the letters are read by a stand-in. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoWayTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private var text = "Per 100 g\nTotal Sugars 24.6 g\nProtein 7.2 g\nNet quantity: 37.5 g"
    private lateinit var model: TodayModel

    private var reader = TextReader { text }

    private fun start(): ActivityController<MainActivity> {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        val factory = viewModelFactory { initializer { TodayModel(app, reader) {} } }
        model = ViewModelProvider(controller.get().viewModelStore, factory)[TodayModel::class.java]
        return controller.setup()
    }

    private fun photo(): File {
        val picture = Bitmap.createBitmap(900, 1200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture).apply { drawColor(Color.WHITE) }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 40f }
        for (y in 80 until 1200 step 60) canvas.drawText("Total sugar 24.6 g per 100 g", 40f, y.toFloat(), ink)
        return File(app.cacheDir, "chosen.jpg").also { file ->
            file.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        }
    }

    private fun choose(activity: MainActivity) {
        val actions = MainActivity::class.java.getDeclaredField("actions").apply { isAccessible = true }
        (actions.get(activity) as Actions).choosePhoto()
        val asked = shadowOf(activity).nextStartedActivityForResult
        val answer = Intent().setData(photo().toUri())
        activity.activityResultRegistry.dispatchResult(asked.requestCode, Activity.RESULT_OK, answer)
    }

    private fun wait(isDone: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!isDone() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("not done in time", isDone())
    }

    @Test
    fun `a photo on the compare page fills that page's boxes with the read numbers`() {
        val activity = start().get()
        assertEquals("the activity uses this model", model, ViewModelProvider(activity)[TodayModel::class.java])
        listOf(Page.DETAILS, Page.COMPARE).forEach(model.tools::open)
        choose(activity)
        wait { model.tools.comparing.photo is PhotoStep.Done }
        val comparing = model.tools.comparing
        assertEquals(Page.COMPARE, model.tools.page)
        assertEquals(mapOf(Nutrient.TOTAL_SUGAR to "24.6", Nutrient.PROTEIN to "7.2"), comparing.draft.entries)
        assertEquals(Per.HUNDRED_G, comparing.draft.per)
        assertEquals("the label page has nothing of it", PhotoStep.None, model.tools.drink.photo)
        assertTrue(
            model.tools.drink.read.values
                .isEmpty(),
        )
        comparing.confirm()
        assertEquals("one column alone is asked about", DraftProblem.NotChecked, comparing.problem)
        comparing.agree(Nutrient.TOTAL_SUGAR)
        comparing.confirm()
        text = "Per 100 g\nTotal Sugars 9.5 g"
        choose(activity)
        wait { comparing.photo is PhotoStep.Done }
        assertEquals("the second product", mapOf(Nutrient.TOTAL_SUGAR to "9.5"), comparing.draft.entries)
        assertEquals(
            "24.6",
            comparing.products.first.label!!
                .amounts[Nutrient.TOTAL_SUGAR]!!
                .value,
        )
    }

    @Test
    fun `a late photo is never taken for the next one`() {
        val first = CompletableDeferred<Unit>()
        var times = 0
        reader =
            TextReader {
                if (++times == 1) {
                    // It doesn't stop when it is cancelled.
                    withContext(NonCancellable) { first.await() }
                    "Per 100 g\nProtein 3.5 g\nSodium 100.5 mg\nServing size: 30 g"
                } else {
                    text
                }
            }
        val activity = start().get()
        val comparing = model.tools.comparing
        listOf(Page.DETAILS, Page.COMPARE).forEach(model.tools::open)
        choose(activity)
        wait { times == 1 }
        comparing.change(ProductDraft(entries = mapOf(Nutrient.PROTEIN to "9")))
        choose(activity)
        first.complete(Unit)
        wait { comparing.photo is PhotoStep.Done }
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals("24.6", comparing.draft.entries[Nutrient.TOTAL_SUGAR])
        assertEquals("7.2", comparing.draft.entries[Nutrient.PROTEIN])
    }

    @Test
    fun `a photo from the label page goes on to the comparison with all its numbers`() {
        val activity = start().get()
        listOf(Page.DETAILS, Page.LABEL).forEach(model.tools::open)
        choose(activity)
        val drink = model.tools.drink
        wait { drink.photo is PhotoStep.Done }
        assertEquals("24.6", drink.label.sugar)
        assertEquals("37.5", drink.label.pack)
        assertEquals(PhotoStep.None, model.tools.comparing.photo)
        assertTrue(model.tools.comparing.draft.isEmpty)
        assertTrue("one column alone is asked about", LabelField.SUGAR in drink.unsure)
        model.tools.comparing.start(draftOfLabel(drink))
        assertEquals(
            mapOf(Nutrient.TOTAL_SUGAR to "24.6", Nutrient.PROTEIN to "7.2"),
            model.tools.comparing.draft.entries,
        )
    }
}
