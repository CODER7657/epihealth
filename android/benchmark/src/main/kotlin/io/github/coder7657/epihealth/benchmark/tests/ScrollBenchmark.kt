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

@RunWith(AndroidJUnit4::class)
class ScrollBenchmark {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    @Test
    fun scrollMainList() {
        lateinit var list: UiObject2
        benchmark.measureRepeated(
            packageName = APP_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            iterations = 5,
            setupBlock = {
                startActivityAndWait()
                list =
                    checkNotNull(device.wait(Until.findObject(By.pkg(APP_PACKAGE).scrollable(true)), 5_000)) {
                        "The main list needs enough content to scroll."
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
