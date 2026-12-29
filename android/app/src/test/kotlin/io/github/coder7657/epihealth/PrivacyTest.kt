package io.github.coder7657.epihealth

import android.app.Application
import android.content.pm.PackageManager
import android.os.Looper
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Fix
import io.github.coder7657.epihealth.core.Heading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog
import java.util.concurrent.CopyOnWriteArrayList

/** The real network code and the real state code together, with only the phone's place made up. */
@RunWith(AndroidJUnit4::class)
class PrivacyTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test(timeout = 30_000)
    fun `the exact place is in no request, no log and no file`() {
        val requests = CopyOnWriteArrayList<String>()
        val web = MockWebServer()
        web.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests += "${request.requestLine}\n${request.headers}\n${request.body?.utf8()}"
                    val path = request.target.substringBefore('?')
                    return MockResponse(
                        body =
                            when (path) {
                                "/api/city" -> {
                                    Answers.CITY
                                }

                                "/api/zones" -> {
                                    Answers.ZONES
                                }

                                else -> {
                                    Answers.about(
                                        Area(
                                            if ("lat=23.1" in
                                                request.target
                                            ) {
                                                231
                                            } else {
                                                230
                                            },
                                            726,
                                        ),
                                        Answers.CONDITIONS,
                                    )
                                }
                            },
                    )
                }
            }
        web.start()
        val phone = FakePhone()
        val model = AppModel(Api(web.url("/").toString()), phone, SystemClock::elapsedRealtime)
        val scope = CoroutineScope(Dispatchers.Main)
        scope.launch { model.watch() }
        phone.fix.value = Fix.of(23.0517392, 72.5638174, 6.25, SystemClock.elapsedRealtime())
        while (requests.none { "lat=23.1&lon=72.6" in it } || model.stateNow().report.heading != Heading.DANGER) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        scope.cancel()
        web.close()

        val sent = requests.joinToString("\n")
        assertEquals(listOf("Hot market"), model.stateNow().report.titles())
        val logs = ShadowLog.getLogs().joinToString("\n") { "${it.tag} ${it.msg} ${it.throwable}" }
        val files =
            app.dataDir
                .walk()
                .filter { it.isFile }
                .joinToString("\n") { it.name + it.readText() }
        listOf("23.05", "72.56", "05173", "56381", "6.25", "12.5").forEach {
            assertFalse("$it was sent:\n$sent", it in sent)
            assertFalse("$it is in the log:\n$logs", it in logs)
            assertFalse("$it is in a file:\n$files", it in files)
        }
        val targets = requests.map { it.substringAfter("GET ").substringBefore(" HTTP") }.toSet()
        assertTrue(
            "$targets",
            targets -
                setOf(
                    "/api/city",
                    "/api/zones",
                    "/api/conditions?lat=23.0&lon=72.6",
                    "/api/conditions?lat=23.1&lon=72.6",
                ) ==
                emptySet<String>(),
        )
    }

    @Test
    fun `asks Android only for what version 1 needs`() {
        val wanted =
            app.packageManager
                .getPackageInfo(
                    app.packageName,
                    PackageManager.GET_PERMISSIONS,
                ).requestedPermissions
                .orEmpty()
                .toSet()
        val own = "${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" // added by a library, for this app only
        assertEquals(
            setOf(
                "android.permission.INTERNET",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.RECEIVE_BOOT_COMPLETED",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.ACCESS_COARSE_LOCATION",
                "android.permission.ACCESS_FINE_LOCATION",
            ),
            wanted - own,
        )
    }
}
