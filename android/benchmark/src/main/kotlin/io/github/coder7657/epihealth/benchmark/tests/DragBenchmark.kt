package io.github.coder7657.epihealth.benchmark.tests

import android.graphics.Rect
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DragBenchmark {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    @Test
    fun turnDial() {
        var dial = Rect()
        benchmark.measureRepeated(
            packageName = APP_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            iterations = 5,
            setupBlock = {
                startActivityAndWait()
                val found = checkNotNull(device.wait(Until.findObject(By.res("dial")), 10_000)) { "No dial appeared." }
                dial = found.visibleBounds
                // The pictures around the present hour are loaded by then, as they are for a person.
                device.waitForIdle()
                Thread.sleep(1_500)
            },
        ) {
            // Slowly to later hours and back, and then fast, so that it runs on by itself.
            device.turn(dial, from = 0.85, to = 0.15, steps = 60)
            device.turn(dial, from = 0.15, to = 0.85, steps = 60)
            repeat(2) { device.turn(dial, from = 0.85, to = 0.15, steps = 12) }
            Thread.sleep(800)
            repeat(2) { device.turn(dial, from = 0.15, to = 0.85, steps = 12) }
            Thread.sleep(800)
        }
    }

    private fun UiDevice.turn(
        dial: Rect,
        from: Double,
        to: Double,
        steps: Int,
    ) {
        val y = dial.top + dial.height() * 85 / 100
        swipe(dial.xAt(from), y, dial.xAt(to), y, steps)
    }

    private fun Rect.xAt(share: Double) = left + (width() * share).toInt()
}
