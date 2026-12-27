package io.github.coder7657.epihealth

import io.github.coder7657.epihealth.core.Area
import io.github.coder7657.epihealth.core.Place
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Locale
import java.util.concurrent.TimeUnit

class ApiTest {
    private val web = MockWebServer()
    private lateinit var api: Api

    @Before
    fun start() {
        web.start()
        api = Api(web.url("/").toString(), maxSeconds = 2)
    }

    @After
    fun stop() = web.close()

    private fun answer(
        code: Int = 200,
        body: String = Answers.ZONES,
    ) = web.enqueue(
        MockResponse
            .Builder()
            .code(code)
            .body(body)
            .build(),
    )

    @Test
    fun `reads all three answers`() =
        runBlocking {
            answer(body = Answers.CITY)
            answer(body = Answers.ZONES)
            answer(body = Answers.CONDITIONS)
            assertEquals("Ahmedabad", api.city()?.name)
            assertEquals(1, api.zones()?.zones?.size)
            assertEquals(1, api.conditions(Area(230, 726))?.warnings?.size)
            assertEquals(
                listOf("/api/city", "/api/zones", "/api/conditions?lat=23.0&lon=72.6"),
                List(3) {
                    web.takeRequest().target
                },
            )
        }

    @Test
    fun `sends only the rounded place, and nothing that names the phone`() =
        runBlocking {
            answer(body = Answers.CONDITIONS)
            api.conditions(Area.of(Place(23.0225123, 72.5714987, 7.0)))
            val sent = web.takeRequest()
            assertEquals("GET /api/conditions?lat=23.0&lon=72.6 HTTP/1.1", sent.requestLine)
            assertEquals(0, sent.bodySize)
            assertEquals(
                setOf("Accept", "Cache-Control", "User-Agent", "Host", "Connection", "Accept-Encoding"),
                sent.headers.names(),
            )
            assertEquals("EpiHealth-Android", sent.headers["User-Agent"])
        }

    @Test
    fun `uses a new connection each time, because an old one can be dead`() =
        runBlocking {
            repeat(2) {
                answer()
                assertNotNull(api.zones())
            }
            assertNotEquals(web.takeRequest().connectionIndex, web.takeRequest().connectionIndex)
        }

    /** Some languages write 23,1 or use other digits. The server must always get the same. */
    @Test
    fun `sends the same numbers in every phone language`() =
        runBlocking {
            val before = Locale.getDefault()
            try {
                listOf("ar-EG-u-nu-arab", "hi-IN-u-nu-deva", "gu-IN-u-nu-gujr", "de-DE", "fa-IR", "tr-TR").forEach {
                    Locale.setDefault(Locale.forLanguageTag(it))
                    if (it != "tr-TR") assertNotEquals("the test has no point", "1.5", String.format("%.1f", 1.5))
                    listOf(23.05 to 72.55, -23.05 to -0.05).forEach { (lat, lon) ->
                        answer(body = Answers.about(Area.of(Place(lat, lon))))
                        assertNotNull(it, api.conditions(Area.of(Place(lat, lon))))
                    }
                    assertEquals("/api/conditions?lat=23.1&lon=72.6", web.takeRequest().target)
                    assertEquals("/api/conditions?lat=-23.0&lon=0.0", web.takeRequest().target)
                }
            } finally {
                Locale.setDefault(before)
            }
        }

    @Test
    fun `any other status is no answer, whatever the body says`() =
        runBlocking {
            listOf(201, 204, 400, 404, 422, 429, 500, 502, 503).forEach {
                web.enqueue(
                    MockResponse
                        .Builder()
                        .code(it)
                        .apply { if (it != 204) body(Answers.ZONES) }
                        .build(),
                )
                assertNull("$it", api.zones())
            }
        }

    @Test
    fun `never follows a redirect`() =
        runBlocking {
            MockWebServer().use { other ->
                other.start()
                other.enqueue(MockResponse(body = Answers.CONDITIONS))
                web.enqueue(
                    MockResponse
                        .Builder()
                        .code(
                            302,
                        ).setHeader("Location", other.url("/api/conditions?lat=23.0").toString())
                        .build(),
                )
                assertNull(api.conditions(Area(230, 726)))
                assertNull(other.takeRequest(200, TimeUnit.MILLISECONDS))
            }
        }

    @Test
    fun `broken answers are no answer`() =
        runBlocking {
            listOf(
                "",
                "null",
                "{}",
                "<html>Sign in to the hotel's Wi-Fi</html>",
                Answers.ZONES.dropLast(1),
                "\u0000\uFFFF",
            ).forEach {
                answer(body = it)
                assertNull(it, api.zones())
            }
        }

    @Test
    fun `a lost connection is no answer`() =
        runBlocking {
            web.enqueue(
                MockResponse
                    .Builder()
                    .body(Answers.ZONES)
                    .onResponseBody(SocketEffect.CloseSocket())
                    .build(),
            )
            assertNull(api.zones())
            web.close()
            assertNull(api.zones())
        }

    @Test(timeout = 10_000)
    fun `gives up on a server that is too slow`() =
        runBlocking {
            web.enqueue(
                MockResponse
                    .Builder()
                    .body(Answers.ZONES)
                    .throttleBody(10, 1, TimeUnit.SECONDS)
                    .build(),
            )
            assertNull(api.zones())
        }

    @Test(timeout = 30_000)
    fun `stops reading an answer that is far too long`() =
        runBlocking {
            val patient = Api(web.url("/").toString(), maxSeconds = 20)
            val room = Api.MAX_BYTES.toInt() - Answers.ZONES.length
            answer(body = " ".repeat(room) + Answers.ZONES)
            assertNotNull("exactly the limit", patient.zones())
            answer(body = " ".repeat(room + 1) + Answers.ZONES)
            assertNull("one more", patient.zones())
        }

    @Test
    fun `an address without a slash works too`() =
        runBlocking {
            answer()
            assertNotNull(Api(web.url("/").toString().trimEnd('/')).zones())
            assertEquals("/api/zones", web.takeRequest().target)
        }
}
