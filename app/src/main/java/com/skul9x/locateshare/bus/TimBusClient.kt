package com.skul9x.locateshare.bus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Abstraction for fetching approaching bus arrivals for a TimBus station.
 */
interface ITimBusClient {
    suspend fun fetchStationVehicles(
        stationId: Int = STATION_AEON_MALL,
        routeFilter: String = ROUTE_40
    ): Result<List<BusVehicle>>
}

/**
 * Synchronous HTTP form POST transport abstraction for pure-JVM testability.
 */
fun interface TimBusHttpTransport {
    fun postForm(url: String, headers: Map<String, String>, formBody: String): String
}

/**
 * Default OkHttp-backed [TimBusHttpTransport] with strict timeouts and resource cleanup.
 */
class OkHttpTimBusTransport(
    private val okHttpClient: OkHttpClient = defaultOkHttpClient()
) : TimBusHttpTransport {

    companion object {
        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded; charset=UTF-8".toMediaType()

        fun defaultOkHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .build()
        }
    }

    override fun postForm(url: String, headers: Map<String, String>, formBody: String): String {
        val contentTypeHeader = headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value
        val mediaType = contentTypeHeader?.toMediaTypeOrNull() ?: FORM_MEDIA_TYPE
        val requestBody = formBody.toRequestBody(mediaType)

        val requestBuilder = Request.Builder()
            .url(url)
            .post(requestBody)

        for ((name, value) in headers) {
            requestBuilder.header(name, value)
        }

        okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("TimBus HTTP ${response.code}")
            }
            return response.body?.string().orEmpty()
        }
    }
}

/**
 * Resilient TimBus client supporting primary/fallback endpoint failover without swallowing coroutine cancellation.
 */
class TimBusClient(
    private val transport: TimBusHttpTransport = OkHttpTimBusTransport(),
    private val primaryUrl: String = PRIMARY_URL,
    private val fallbackUrl: String = FALLBACK_URL,
    private val logger: (String) -> Unit = {}
) : ITimBusClient {

    companion object {
        const val PRIMARY_URL = "http://timbus.vn/Engine/Business/Vehicle/action.ashx?act=partremained"
        const val FALLBACK_URL = "http://timbus.vn/Engine/Business/action.ashx?act=partremained"
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
        const val REFERER = "http://timbus.vn/"
        const val CONTENT_TYPE = "application/x-www-form-urlencoded; charset=UTF-8"

        val DEFAULT_HEADERS: Map<String, String> = mapOf(
            "User-Agent" to USER_AGENT,
            "Referer" to REFERER,
            "Content-Type" to CONTENT_TYPE
        )

        fun buildFormBody(stationId: Int): String {
            return "act=partremained&State=true&StationID=$stationId&FleetOver="
        }
    }

    override suspend fun fetchStationVehicles(
        stationId: Int,
        routeFilter: String
    ): Result<List<BusVehicle>> {
        val formBody = buildFormBody(stationId)
        val endpoints = listOf(primaryUrl, fallbackUrl)
            .filter { it.isNotBlank() }
            .distinct()

        var lastException: Throwable? = null
        for ((index, url) in endpoints.withIndex()) {
            currentCoroutineContext().ensureActive()
            try {
                val rawJson = transport.postForm(url, DEFAULT_HEADERS, formBody)
                val vehicles = TimBusParser.parseResponse(rawJson, routeFilter)
                return Result.success(vehicles)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastException = e
                if (index == 0 && endpoints.size > 1) {
                    logger("Primary TimBus URL failed (${e.message}), attempting fallback: $fallbackUrl")
                }
            }
        }

        return Result.failure(lastException ?: IOException("TimBus request failed"))
    }
}
