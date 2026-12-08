package com.skul9x.locateshare.bus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Coroutine-based polling engine that periodically fetches Bus 40 arrival data
 * and exposes the latest [BusUiState] via [uiState].
 */
class BusOverlayController(
    private val scope: CoroutineScope,
    private val client: ITimBusClient,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pollIntervalMs: Long = POLL_INTERVAL_MS,
    private val stationId: Int = STATION_AEON_MALL,
    private val routeFilter: String = ROUTE_40,
    private val localTimeProvider: () -> Pair<Int, Int> = ::defaultVietnamHourMinute,
    private val timeLabelProvider: () -> String = ::defaultVietnamTimeLabel
) {

    companion object {
        const val POLL_INTERVAL_MS: Long = 20_000L
        const val CONNECTION_ERROR_MESSAGE: String = "Lỗi kết nối — tự thử lại sau 20s"
        private const val VIETNAM_TIMEZONE_ID: String = "Asia/Ho_Chi_Minh"

        fun defaultVietnamHourMinute(): Pair<Int, Int> {
            val calendar = Calendar.getInstance(TimeZone.getTimeZone(VIETNAM_TIMEZONE_ID))
            return calendar.get(Calendar.HOUR_OF_DAY) to calendar.get(Calendar.MINUTE)
        }

        fun defaultVietnamTimeLabel(): String {
            val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).apply {
                timeZone = TimeZone.getTimeZone(VIETNAM_TIMEZONE_ID)
            }
            return formatter.format(Date())
        }
    }

    private val _uiState = MutableStateFlow<BusUiState>(BusUiState.Loading)
    val uiState: StateFlow<BusUiState> = _uiState.asStateFlow()

    private val lock = Any()
    private var pollingJob: Job? = null

    /**
     * Starts the polling loop if not already active.
     */
    fun startPolling() {
        synchronized(lock) {
            if (pollingJob?.isActive == true) {
                return
            }
            pollingJob = launchPollingLoop()
        }
    }

    /**
     * Cancels any active polling/delay job and immediately starts a fresh polling loop
     * so the next automatic refresh fires [pollIntervalMs] after this manual refresh.
     */
    fun refreshNow() {
        synchronized(lock) {
            pollingJob?.cancel()
            pollingJob = launchPollingLoop()
        }
    }

    /**
     * Stops polling immediately and prevents any further [ITimBusClient] requests.
     */
    fun stop() {
        synchronized(lock) {
            pollingJob?.cancel()
            pollingJob = null
        }
    }

    private fun launchPollingLoop(): Job {
        return scope.launch {
            while (currentCoroutineContext().isActive) {
                fetchOnce()
                delay(pollIntervalMs)
            }
        }
    }

    private suspend fun fetchOnce() {
        val timestamp = timeLabelProvider()
        val (hour, minute) = localTimeProvider()
        if (TimBusParser.isOffServiceHours(hour, minute)) {
            _uiState.value = BusUiState.OffServiceHours(timestamp)
            return
        }

        val result = withContext(ioDispatcher) {
            client.fetchStationVehicles(stationId = stationId, routeFilter = routeFilter)
        }

        result.fold(
            onSuccess = { vehicles ->
                _uiState.value = if (vehicles.isEmpty()) {
                    BusUiState.Empty(timestamp)
                } else {
                    BusUiState.Success(
                        primary = vehicles[0],
                        next = vehicles.getOrNull(1),
                        totalCount = vehicles.size,
                        updatedAtFormatted = timestamp
                    )
                }
            },
            onFailure = { error ->
                if (error is CancellationException) {
                    throw error
                }
                _uiState.value = BusUiState.Error(
                    message = CONNECTION_ERROR_MESSAGE,
                    updatedAtFormatted = timestamp
                )
            }
        )
    }
}
