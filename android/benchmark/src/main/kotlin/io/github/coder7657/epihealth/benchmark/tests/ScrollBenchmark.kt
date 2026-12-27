package io.github.coder7657.epihealth.benchmark.tests

import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class ScrollBenchmark {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    @Test
    fun scrollDetails() {
        lateinit var list: UiObject2
        benchmark.measureRepeated(
            packageName = APP_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            iterations = 5,
            setupBlock = {
                startActivityAndWait()
                // Only the page behind the button is long. Its button has another name when there is no warning.
                val button = By.text(Pattern.compile("What to do|More"))
                checkNotNull(device.wait(Until.findObject(button), 5_000)) { "No button to the details." }.click()
                list =
                    checkNotNull(device.wait(Until.findObject(By.res("details")), 5_000)) {
                        "The details did not appear."
                    }
            },
        ) {
            scrollUpAndDown(list)
        }
    }

    private fun scrollUpAndDown(list: UiObject2) {
        list.setGestureMarginPercentage(0.1f)
        list.scroll(Direction.DOWN, 0.6f)
        list.scroll(Direction.UP, 0.6f)
    }
}
