package io.github.coder7657.epihealth

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Measure
import io.github.coder7657.epihealth.core.Nutrient
import io.github.coder7657.epihealth.core.Per
import io.github.coder7657.epihealth.core.ProductSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android may end the app while the camera is open. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26, 35])
class CompareRestoreTest {
    private fun tools(activity: MainActivity) = ViewModelProvider(activity)[TodayModel::class.java].tools

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `the first product, the typed numbers and the page of the photo come back`() {
        val first = Robolectric.buildActivity(MainActivity::class.java).setup()
        val before = tools(first.get())
        listOf(Page.DETAILS, Page.COMPARE).forEach(before::open)
        before.comparing.change(ProductDraft(Per.HUNDRED_G, entries = mapOf(Nutrient.TOTAL_SUGAR to "5")))
        before.comparing.confirm()
        before.comparing.rename(ProductSide.A, "Oats")
        before.comparing.change(
            ProductDraft(Per.SERVING, Measure.G, "30", mapOf(Nutrient.PROTEIN to "3"), setOf(null), setOf(null)),
        )
        val typed = before.comparing.draft
        val saved = Bundle()
        first
            .saveInstanceState(saved)
            .pause()
            .stop()
            .destroy()

        val second =
            Robolectric
                .buildActivity(MainActivity::class.java)
                .create(saved)
                .start()
                .resume()
        idle()
        val after = tools(second.get())
        assertEquals(Page.COMPARE, after.page)
        assertNotNull(after.comparing.products.first.label)
        assertEquals("Oats", after.comparing.products.first.name)
        assertEquals(typed, after.comparing.draft)
        assertNull(after.comparing.products.second.label)
    }

    @Test
    fun `a photo that was chosen before the app ended opens the compare page`() {
        val first = Robolectric.buildActivity(MainActivity::class.java).setup()
        val before = tools(first.get())
        listOf(Page.DETAILS, Page.COMPARE).forEach(before::open)
        // The page's button asks Android for a picture, as a person would.
        val choose = MainActivity::class.java.getDeclaredField("actions").apply { isAccessible = true }
        (choose.get(first.get()) as Actions).choosePhoto()
        val asked = shadowOf(first.get()).nextStartedActivityForResult
        val saved = Bundle()
        first
            .saveInstanceState(saved)
            .pause()
            .stop()
            .destroy()

        val second =
            Robolectric
                .buildActivity(MainActivity::class.java)
                .create(saved)
        val picture = Intent().setData(android.net.Uri.parse("content://nowhere/photo"))
        second.get().activityResultRegistry.dispatchResult(asked.requestCode, Activity.RESULT_OK, picture)
        second.start().resume()
        val after = tools(second.get())
        assertEquals(Page.COMPARE, after.page)
        // Reading, or already done with this empty picture: either way it is this page's photo.
        assertNotEquals(PhotoStep.None, after.comparing.photo)
        assertEquals(PhotoStep.None, after.drink.photo)
    }
}
