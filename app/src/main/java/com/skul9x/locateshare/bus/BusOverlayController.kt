package com.skul9x.locateshare.bus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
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
    stationId: Int = STATION_AEON_MALL,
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

    private val _currentStation = MutableStateFlow(BusStation.fromId(stationId))
    val currentStation: StateFlow<BusStation> = _currentStation.asStateFlow()

    val activeStation: BusStation
        get() = _currentStation.value

    val activeStationId: Int
        get() = _currentStation.value.stationId

    private val _uiState = MutableStateFlow<BusUiState>(BusUiState.Loading(_currentStation.value))
    val uiState: StateFlow<BusUiState> = _uiState.asStateFlow()

    private val lock = Any()
    private var pollingJob: Job? = null
    private var requestGeneration: Long = 0L

    /**
     * Starts the polling loop if not already active.
     */
    fun startPolling() {
        synchronized(lock) {
            if (pollingJob?.isActive == true) {
                return
            }
            val generation = ++requestGeneration
            pollingJob = launchPollingLoop(_currentStation.value, generation)
        }
    }

    /**
     * Cancels any active polling/delay job and immediately starts a fresh polling loop
     * so the next automatic refresh fires [pollIntervalMs] after this manual refresh.
     */
    fun refreshNow() {
        synchronized(lock) {
            pollingJob?.cancel()
            val generation = ++requestGeneration
            pollingJob = launchPollingLoop(_currentStation.value, generation)
        }
    }

    /**
     * Dynamically switches the active station, canceling any prior in-flight request or delay,
     * emitting a station-tagged loading state, and restarting the polling interval immediately.
     */
    fun switchStation(station: BusStation) {
        synchronized(lock) {
            pollingJob?.cancel()
            val generation = ++requestGeneration
            _currentStation.value = station
            _uiState.value = BusUiState.Loading(station)
            pollingJob = launchPollingLoop(station, generation)
        }
    }

    /**
     * Dynamically switches the active station by ID, falling back to [BusStation.DEFAULT]
     * for unrecognized IDs.
     */
    fun switchStation(stationId: Int) {
        switchStation(BusStation.fromId(stationId))
    }

    /**
     * Stops polling immediately and prevents any further [ITimBusClient] requests.
     */
    fun stop() {
        synchronized(lock) {
            requestGeneration++
            pollingJob?.cancel()
            pollingJob = null
        }
    }

    private fun launchPollingLoop(targetStation: BusStation, generation: Long): Job {
        return scope.launch {
            while (currentCoroutineContext().isActive) {
                fetchOnce(targetStation, generation)
                delay(pollIntervalMs)
            }
        }
    }

    private suspend fun fetchOnce(targetStation: BusStation, generation: Long) {
        val timestamp = timeLabelProvider()
        val (hour, minute) = localTimeProvider()
        if (TimBusParser.isOffServiceHours(hour, minute)) {
            currentCoroutineContext().ensureActive()
            emitIfCurrent(
                generation = generation,
                targetStation = targetStation,
                state = BusUiState.OffServiceHours(timestamp, station = targetStation)
            )
            return
        }

        val result = withContext(ioDispatcher) {
            client.fetchStationVehicles(stationId = targetStation.stationId, routeFilter = routeFilter)
        }

        currentCoroutineContext().ensureActive()

        result.fold(
            onSuccess = { vehicles ->
                val state = if (vehicles.isEmpty()) {
                    BusUiState.Empty(timestamp, station = targetStation)
                } else {
                    BusUiState.Success(
                        primary = vehicles[0],
                        next = vehicles.getOrNull(1),
                        totalCount = vehicles.size,
                        updatedAtFormatted = timestamp,
                        station = targetStation
                    )
                }
                emitIfCurrent(generation, targetStation, state)
            },
            onFailure = { error ->
                if (error is CancellationException) {
                    throw error
                }
                emitIfCurrent(
                    generation = generation,
                    targetStation = targetStation,
                    state = BusUiState.Error(
                        message = CONNECTION_ERROR_MESSAGE,
                        updatedAtFormatted = timestamp,
                        station = targetStation
                    )
                )
            }
        )
    }

    private fun emitIfCurrent(generation: Long, targetStation: BusStation, state: BusUiState) {
        synchronized(lock) {
            if (generation == requestGeneration && _currentStation.value == targetStation) {
                _uiState.value = state
            }
        }
    }
}
