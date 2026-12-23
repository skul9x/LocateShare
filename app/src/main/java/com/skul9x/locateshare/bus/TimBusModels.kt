package com.skul9x.locateshare.bus

const val STATION_BV_K: Int = 176
const val STATION_AEON_MALL: Int = 1816
const val ROUTE_40: String = "40"

/**
 * Supported Route 40 bus stations for the floating tracker.
 */
enum class BusStation(
    val stationId: Int,
    val displayName: String,
    val shortLabel: String,
    val overlayTitle: String
) {
    BV_K(
        stationId = STATION_BV_K,
        displayName = "BV K Hà Nội",
        shortLabel = "BV K",
        overlayTitle = "Bus 40 • BV K Hà Nội"
    ),
    AEON_MALL(
        stationId = STATION_AEON_MALL,
        displayName = "Aeon Mall Long Biên",
        shortLabel = "Aeon",
        overlayTitle = "Bus 40 • Aeon Mall"
    );

    val notificationTitle: String
        get() = "$overlayTitle ($stationId)"

    companion object {
        val DEFAULT: BusStation = AEON_MALL

        fun fromId(stationId: Int?): BusStation {
            return entries.firstOrNull { it.stationId == stationId } ?: DEFAULT
        }
    }
}

/**
 * Normalized bus arrival record parsed from the TimBus API response.
 */
data class BusVehicle(
    val plate: String,
    val route: String,
    val distanceMeters: Double,
    val etaSeconds: Long?,
    val speedKmh: Double,
    val fleetCode: String?,
    val direction: Int
)

/**
 * UI state emitted by the Bus 40 polling engine and consumed by the overlay renderer.
 */
sealed interface BusUiState {
    val station: BusStation
    val stationId: Int
        get() = station.stationId

    sealed class Loading(
        override val station: BusStation = BusStation.DEFAULT
    ) : BusUiState {
        private class ForStation(station: BusStation) : Loading(station)

        companion object : Loading(BusStation.DEFAULT) {
            operator fun invoke(station: BusStation = BusStation.DEFAULT): Loading =
                if (station == BusStation.DEFAULT) this else ForStation(station)

            operator fun invoke(stationId: Int): Loading = invoke(BusStation.fromId(stationId))
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Loading) return false
            return station == other.station
        }

        override fun hashCode(): Int = station.hashCode()

        override fun toString(): String = "Loading(station=$station)"
    }

    data class Success(
        val primary: BusVehicle,
        val next: BusVehicle?,
        val totalCount: Int,
        val updatedAtFormatted: String,
        override val station: BusStation = BusStation.DEFAULT
    ) : BusUiState

    data class Empty(
        val updatedAtFormatted: String,
        override val station: BusStation = BusStation.DEFAULT
    ) : BusUiState

    data class OffServiceHours(
        val updatedAtFormatted: String,
        override val station: BusStation = BusStation.DEFAULT
    ) : BusUiState

    data class Error(
        val message: String,
        val updatedAtFormatted: String,
        override val station: BusStation = BusStation.DEFAULT
    ) : BusUiState
}
