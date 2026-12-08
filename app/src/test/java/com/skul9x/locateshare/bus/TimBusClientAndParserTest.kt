package com.skul9x.locateshare.bus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class TimBusClientAndParserTest {

    @Test
    fun parseResponse_liveTimBusEnvelope_filtersRoute40AndSortsByDistance() {
        val sampleJson = """
            {
              "success": true,
              "st": true,
              "dt": [
                {
                  "BienKiemSoat": "29B52001",
                  "Fleet": "52",
                  "FleetCode": "52 (Công viên Thống Nhất)",
                  "PartRemained": 120,
                  "TimeRemained": 30,
                  "Speed": 22
                },
                {
                  "BienKiemSoat": "29B98001",
                  "Fleet": "98",
                  "FleetCode": "98 (Aeon Mall Long Biên)",
                  "PartRemained": 310,
                  "TimeRemained": 65,
                  "Speed": 18
                },
                {
                  "BienKiemSoat": "29E95762",
                  "Fleet": "40",
                  "FleetCode": "40 (Về Công viên Thống Nhất)",
                  "PartRemained": 2800,
                  "TimeRemained": 403,
                  "Speed": 0
                },
                {
                  "BienKiemSoat": "29B47001",
                  "Fleet": "47B",
                  "FleetCode": "47B (Long Biên)",
                  "PartRemained": 400,
                  "TimeRemained": 80,
                  "Speed": 25
                },
                {
                  "BienKiemSoat": "29B10001",
                  "Fleet": "100",
                  "FleetCode": "100 (Long Biên)",
                  "PartRemained": 600,
                  "TimeRemained": 110,
                  "Speed": 24
                },
                {
                  "BienKiemSoat": "29B55001",
                  "Fleet": "55",
                  "FleetCode": "55 (Aeon Mall)",
                  "PartRemained": 700,
                  "TimeRemained": 120,
                  "Speed": 26
                },
                {
                  "BienKiemSoat": "29B69001",
                  "Fleet": "69",
                  "FleetCode": "69 (Bác Cổ)",
                  "PartRemained": 900,
                  "TimeRemained": 140,
                  "Speed": 28
                },
                {
                  "BienKiemSoat": "29E11223",
                  "Fleet": "40CT",
                  "FleetCode": "40CT (Đi Như Quỳnh)",
                  "PartRemained": 1200,
                  "TimeRemained": 180,
                  "Speed": 30
                },
                {
                  "BienKiemSoat": "29E40099",
                  "Fleet": "400",
                  "FleetCode": "400 (Không khớp)",
                  "PartRemained": 100,
                  "TimeRemained": 20,
                  "Speed": 35
                },
                {
                  "BienKiemSoat": "29E88877",
                  "Fleet": "40",
                  "FleetCode": "40 (Về Công viên Thống Nhất)",
                  "PartRemained": 505,
                  "TimeRemained": 90,
                  "Speed": 21
                },
                {
                  "BienKiemSoat": "   ",
                  "Fleet": "40",
                  "FleetCode": "40 (Thiếu biển số)",
                  "PartRemained": 50,
                  "TimeRemained": 10,
                  "Speed": 20
                }
              ]
            }
        """.trimIndent()

        val result = TimBusParser.parseResponse(sampleJson, ROUTE_40)

        assertEquals(3, result.size)

        assertEquals("29E-888.77", result[0].plate)
        assertEquals("40", result[0].route)
        assertEquals(505.0, result[0].distanceMeters, 0.001)
        assertEquals(90L, result[0].etaSeconds)
        assertEquals(0, result[0].direction)

        assertEquals("29E-112.23", result[1].plate)
        assertEquals("40CT", result[1].route)
        assertEquals(1200.0, result[1].distanceMeters, 0.001)
        assertEquals(1, result[1].direction)

        assertEquals("29E-957.62", result[2].plate)
        assertEquals("40", result[2].route)
        assertEquals(2800.0, result[2].distanceMeters, 0.001)
        assertEquals(403L, result[2].etaSeconds)
        assertEquals(0.0, result[2].speedKmh, 0.001)
        assertEquals(0, result[2].direction)
    }

    @Test
    fun parseResponse_rawArrayAndPolymorphicTypes_parsesGracefully() {
        val rawArrayJson = """
            [
              {
                "BienKiemSoat": "29B99999",
                "Fleet": 40,
                "FleetCode": "Xe về bến",
                "PartRemained": "150.5",
                "TimeRemained": "45",
                "Speed": "35.2"
              },
              {
                "plate": "29E-777.88",
                "route": "40A",
                "next_station": "Đi Aeon Mall",
                "distance_m": 420,
                "eta_seconds": 75.8,
                "speed": null,
                "direction": 1
              }
            ]
        """.trimIndent()

        val result = TimBusParser.parseResponse(rawArrayJson, ROUTE_40)

        assertEquals(2, result.size)

        val first = result[0]
        assertEquals("29B-999.99", first.plate)
        assertEquals("40", first.route)
        assertEquals("Xe về bến", first.fleetCode)
        assertEquals(150.5, first.distanceMeters, 0.001)
        assertEquals(45L, first.etaSeconds)
        assertEquals(35.2, first.speedKmh, 0.001)
        assertEquals(0, first.direction)

        val second = result[1]
        assertEquals("29E-777.88", second.plate)
        assertEquals("40A", second.route)
        assertEquals(420.0, second.distanceMeters, 0.001)
        assertEquals(75L, second.etaSeconds)
        assertEquals(0.0, second.speedKmh, 0.001)
        assertEquals(1, second.direction)
    }

    @Test
    fun parseResponse_emptyDtNullAndEmptyObject_returnsEmptyList() {
        assertTrue(TimBusParser.parseResponse("""{"dt": null}""").isEmpty())
        assertTrue(TimBusParser.parseResponse("""{}""").isEmpty())
        assertTrue(TimBusParser.parseResponse("""{"success": true, "dt": []}""").isEmpty())
        assertTrue(TimBusParser.parseResponse("""[]""").isEmpty())
    }

    @Test
    fun parseResponse_objectMissingDt_throwsDescriptiveError() {
        try {
            TimBusParser.parseResponse("""{"error":"Unauthorized"}""")
            fail("Expected IllegalArgumentException when 'dt' key is missing")
        } catch (e: IllegalArgumentException) {
            assertTrue(
                "Expected error message to mention Missing 'dt' array, was: ${e.message}",
                e.message.orEmpty().contains("Missing 'dt' array")
            )
        }

        try {
            TimBusParser.parseResponse("   ")
            fail("Expected IllegalArgumentException for blank payload")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("Empty"))
        }

        try {
            TimBusParser.parseResponse("{not-valid-json")
            fail("Expected IllegalArgumentException for malformed JSON")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("Invalid TimBus JSON"))
        }
    }

    @Test
    fun isMatchingRoute_positiveAndNegativeMatrix() {
        val positiveCases = listOf("40", " 40 ", "40CT", "40-CT", "40_ct", "40A", "40B", "40 CT")
        for (route in positiveCases) {
            assertTrue("Expected route '$route' to match '40'", TimBusParser.isMatchingRoute(route, "40"))
        }

        val negativeCases = listOf("400", "140", "04", "40-1", "52CT", "", "   ")
        for (route in negativeCases) {
            assertFalse("Expected route '$route' to NOT match '40'", TimBusParser.isMatchingRoute(route, "40"))
        }

        assertTrue(TimBusParser.isMatchingRoute("52CT", "40, 52CT"))
        assertTrue(TimBusParser.isMatchingRoute("40CT", "40, 52CT"))
        assertFalse(TimBusParser.isMatchingRoute("69", "40, 52CT"))
    }

    @Test
    fun formatters_plateDistanceEtaAndOffServiceHours() {
        assertEquals("29E-957.62", TimBusParser.formatPlate("29E95762"))
        assertEquals("29E-957.62", TimBusParser.formatPlate("  29E95762  "))
        assertEquals("29E-957.62", TimBusParser.formatPlate("29E-957.62"))
        assertEquals("30A123", TimBusParser.formatPlate(" 30A123 "))

        assertEquals("505 m", TimBusParser.formatDistance(505.0))
        assertEquals("999 m", TimBusParser.formatDistance(999.4))
        assertEquals("1.0 km", TimBusParser.formatDistance(1000.0))
        assertEquals("2.8 km", TimBusParser.formatDistance(2800.0))

        assertEquals("< 1 phút", TimBusParser.formatEta(25L, 200.0, 20.0))
        assertEquals("< 1 phút", TimBusParser.formatEta(30L, 200.0, 20.0))
        assertEquals("~1 phút", TimBusParser.formatEta(31L, 200.0, 20.0))
        assertEquals("~7 phút", TimBusParser.formatEta(403L, 2800.0, 0.0))
        assertEquals("~6 phút", TimBusParser.formatEta(null, 2500.0, 0.0))
        assertEquals("~3 phút", TimBusParser.formatEta(0L, 1500.0, 30.0))

        assertTrue(TimBusParser.isOffServiceHours(0, 0))
        assertTrue(TimBusParser.isOffServiceHours(4, 59))
        assertFalse(TimBusParser.isOffServiceHours(5, 0))
        assertFalse(TimBusParser.isOffServiceHours(12, 0))
        assertFalse(TimBusParser.isOffServiceHours(21, 29))
        assertTrue(TimBusParser.isOffServiceHours(21, 30))
        assertTrue(TimBusParser.isOffServiceHours(22, 0))
        assertTrue(TimBusParser.isOffServiceHours(23, 59))
    }

    @Test
    fun timBusClient_primarySuccess_sendsExpectedHeadersAndFormBody() = runTest {
        data class RecordedCall(
            val url: String,
            val headers: Map<String, String>,
            val formBody: String
        )

        val calls = mutableListOf<RecordedCall>()
        val client = TimBusClient(
            transport = { url, headers, formBody ->
                calls.add(RecordedCall(url, headers, formBody))
                """
                {
                  "success": true,
                  "dt": [
                    {
                      "BienKiemSoat": "29E95762",
                      "Fleet": "40",
                      "FleetCode": "40 (Về Công viên Thống Nhất)",
                      "PartRemained": 2800,
                      "TimeRemained": 403,
                      "Speed": 0
                    }
                  ]
                }
                """.trimIndent()
            }
        )

        val result = client.fetchStationVehicles(STATION_AEON_MALL, ROUTE_40)

        assertTrue(result.isSuccess)
        assertEquals(1, calls.size)
        val call = calls.single()
        assertEquals(TimBusClient.PRIMARY_URL, call.url)
        assertEquals("Mozilla/5.0 (Windows NT 10.0; Win64; x64)", call.headers["User-Agent"])
        assertEquals("http://timbus.vn/", call.headers["Referer"])
        assertEquals("application/x-www-form-urlencoded; charset=UTF-8", call.headers["Content-Type"])
        assertEquals("act=partremained&State=true&StationID=1816&FleetOver=", call.formBody)

        val vehicles = result.getOrThrow()
        assertEquals(1, vehicles.size)
        assertEquals("29E-957.62", vehicles[0].plate)
        assertEquals(2800.0, vehicles[0].distanceMeters, 0.001)
    }

    @Test
    fun timBusClient_primaryFails_fallsBackToSecondaryUrlAndSucceeds() = runTest {
        val attemptedUrls = mutableListOf<String>()
        val loggedMessages = mutableListOf<String>()

        val client = TimBusClient(
            transport = { url, _, _ ->
                attemptedUrls.add(url)
                if (url == TimBusClient.PRIMARY_URL) {
                    throw IOException("Primary endpoint timeout")
                }
                """
                [
                  {
                    "BienKiemSoat": "29E12345",
                    "Fleet": "40",
                    "FleetCode": "40 (Về Công viên Thống Nhất)",
                    "PartRemained": 650,
                    "TimeRemained": 120,
                    "Speed": 24
                  }
                ]
                """.trimIndent()
            },
            logger = { loggedMessages.add(it) }
        )

        val result = client.fetchStationVehicles()

        assertTrue(result.isSuccess)
        assertEquals(listOf(TimBusClient.PRIMARY_URL, TimBusClient.FALLBACK_URL), attemptedUrls)
        assertEquals(1, loggedMessages.size)
        assertTrue(loggedMessages[0].contains("fallback"))

        val vehicles = result.getOrThrow()
        assertEquals(1, vehicles.size)
        assertEquals("29E-123.45", vehicles[0].plate)
        assertEquals(650.0, vehicles[0].distanceMeters, 0.001)
    }

    @Test
    fun timBusClient_bothEndpointsFail_returnsFailureResult() = runTest {
        val attemptedUrls = mutableListOf<String>()

        val client = TimBusClient(
            transport = { url, _, _ ->
                attemptedUrls.add(url)
                if (url == TimBusClient.PRIMARY_URL) {
                    throw IOException("Primary 502")
                } else {
                    throw IOException("Fallback 503")
                }
            }
        )

        val result = client.fetchStationVehicles()

        assertTrue(result.isFailure)
        assertEquals(listOf(TimBusClient.PRIMARY_URL, TimBusClient.FALLBACK_URL), attemptedUrls)
        val exception = result.exceptionOrNull()
        assertTrue(exception is IOException)
        assertEquals("Fallback 503", exception?.message)
    }

    @Test
    fun timBusClient_cancellationException_isRethrownWithoutFallback() = runTest {
        val attemptedUrls = mutableListOf<String>()
        val client = TimBusClient(
            transport = { url, _, _ ->
                attemptedUrls.add(url)
                throw CancellationException("Caller cancelled")
            }
        )

        try {
            client.fetchStationVehicles()
            fail("Expected CancellationException to be rethrown")
        } catch (_: CancellationException) {
            assertEquals(listOf(TimBusClient.PRIMARY_URL), attemptedUrls)
        }
    }

    @Test
    fun okHttpTransport_defaultTimeoutsAndInMemoryInterceptor_withoutNetwork() {
        val defaultClient = OkHttpTimBusTransport.defaultOkHttpClient()
        assertEquals(5_000, defaultClient.connectTimeoutMillis)
        assertEquals(5_000, defaultClient.readTimeoutMillis)
        assertEquals(8_000, defaultClient.callTimeoutMillis)

        var capturedMethod: String? = null
        var capturedUrl: String? = null
        var capturedUserAgent: String? = null
        var capturedReferer: String? = null
        var capturedContentType: String? = null
        var capturedBody: String? = null
        var statusToReturn = 200

        val interceptorClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                capturedMethod = request.method
                capturedUrl = request.url.toString()
                capturedUserAgent = request.header("User-Agent")
                capturedReferer = request.header("Referer")
                capturedContentType = request.body?.contentType()?.toString()

                val buffer = Buffer()
                request.body?.writeTo(buffer)
                capturedBody = buffer.readUtf8()

                val responseJson = """{"dt": []}"""
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(statusToReturn)
                    .message(if (statusToReturn == 200) "OK" else "Service Unavailable")
                    .body(responseJson.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()

        val transport = OkHttpTimBusTransport(interceptorClient)
        val bodyText = transport.postForm(
            url = TimBusClient.PRIMARY_URL,
            headers = TimBusClient.DEFAULT_HEADERS,
            formBody = TimBusClient.buildFormBody(STATION_AEON_MALL)
        )

        assertEquals("""{"dt": []}""", bodyText)
        assertEquals("POST", capturedMethod)
        assertEquals(TimBusClient.PRIMARY_URL, capturedUrl)
        assertEquals(TimBusClient.USER_AGENT, capturedUserAgent)
        assertEquals(TimBusClient.REFERER, capturedReferer)
        assertTrue(capturedContentType.orEmpty().startsWith("application/x-www-form-urlencoded"))
        assertEquals("act=partremained&State=true&StationID=1816&FleetOver=", capturedBody)

        statusToReturn = 503
        try {
            transport.postForm(
                url = TimBusClient.PRIMARY_URL,
                headers = TimBusClient.DEFAULT_HEADERS,
                formBody = TimBusClient.buildFormBody(STATION_AEON_MALL)
            )
            fail("Expected IOException for HTTP 503")
        } catch (e: IOException) {
            assertEquals("TimBus HTTP 503", e.message)
        }
    }
}
