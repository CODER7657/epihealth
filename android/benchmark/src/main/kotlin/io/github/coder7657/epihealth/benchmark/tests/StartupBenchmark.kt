package io.github.coder7657.epihealth.benchmark.tests

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

internal const val APP_PACKAGE = "io.github.coder7657.epihealth.benchmark"

@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    @Test
    fun coldWithoutCompilation() = measureStartup(CompilationMode.None())

    @Test
    fun coldWithPartialCompilation() = measureStartup(CompilationMode.Partial())

    private fun measureStartup(compilationMode: CompilationMode) =
        benchmark.measureRepeated(
            packageName = APP_PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = compilationMode,
            startupMode = StartupMode.COLD,
            iterations = 10,
            setupBlock = { pressHome() },
        ) {
            startActivityAndWait()
            check(device.wait(Until.hasObject(By.pkg(APP_PACKAGE).text("EpiHealth")), 5_000) == true) {
                "EpiHealth text did not appear."
            }
        }
}
