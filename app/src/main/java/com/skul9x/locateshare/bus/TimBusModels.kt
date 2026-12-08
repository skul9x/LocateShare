package com.skul9x.locateshare.bus

const val STATION_AEON_MALL: Int = 1816
const val ROUTE_40: String = "40"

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
    data object Loading : BusUiState

    data class Success(
        val primary: BusVehicle,
        val next: BusVehicle?,
        val totalCount: Int,
        val updatedAtFormatted: String
    ) : BusUiState

    data class Empty(val updatedAtFormatted: String) : BusUiState

    data class OffServiceHours(val updatedAtFormatted: String) : BusUiState

    data class Error(val message: String, val updatedAtFormatted: String) : BusUiState
}
