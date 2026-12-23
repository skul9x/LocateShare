package com.skul9x.locateshare.bus

import android.content.Context
import android.content.SharedPreferences

/**
 * Pure-JVM integer key-value backing store for [Bus40OverlayPreferences].
 */
interface Bus40KeyValueStore {
    fun getInt(key: String, defaultValue: Int): Int
    fun contains(key: String): Boolean
    fun putInt(key: String, value: Int)
    fun putInts(values: Map<String, Int>)
}

/**
 * Android [SharedPreferences]-backed implementation of [Bus40KeyValueStore].
 */
class SharedPreferencesBus40Store(
    private val prefs: SharedPreferences
) : Bus40KeyValueStore {

    override fun getInt(key: String, defaultValue: Int): Int = prefs.getInt(key, defaultValue)

    override fun contains(key: String): Boolean = prefs.contains(key)

    override fun putInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }

    override fun putInts(values: Map<String, Int>) {
        prefs.edit().apply {
            for ((key, value) in values) {
                putInt(key, value)
            }
        }.apply()
    }
}

/**
 * Persists the user's selected Bus 40 station and dragged overlay coordinates separately
 * for portrait and landscape orientations.
 */
class Bus40OverlayPreferences(
    private val store: Bus40KeyValueStore
) {

    companion object {
        const val PREFS_NAME: String = "Bus40OverlayPrefs"
        const val KEY_SELECTED_STATION_ID: String = "selected_station_id"
        const val KEY_PORTRAIT_X: String = "portrait_x"
        const val KEY_PORTRAIT_Y: String = "portrait_y"
        const val KEY_LANDSCAPE_X: String = "landscape_x"
        const val KEY_LANDSCAPE_Y: String = "landscape_y"

        fun from(context: Context): Bus40OverlayPreferences {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return Bus40OverlayPreferences(SharedPreferencesBus40Store(prefs))
        }
    }

    fun getSelectedStation(): BusStation {
        val savedId = store.getInt(KEY_SELECTED_STATION_ID, STATION_AEON_MALL)
        return BusStation.fromId(savedId)
    }

    fun saveSelectedStation(station: BusStation) {
        store.putInt(KEY_SELECTED_STATION_ID, station.stationId)
    }

    fun saveSelectedStationId(stationId: Int) {
        store.putInt(KEY_SELECTED_STATION_ID, BusStation.fromId(stationId).stationId)
    }

    fun getSavedPosition(isLandscape: Boolean): Pair<Int, Int>? {
        val (xKey, yKey) = positionKeys(isLandscape)
        if (!store.contains(xKey) || !store.contains(yKey)) {
            return null
        }
        return store.getInt(xKey, 0) to store.getInt(yKey, 0)
    }

    fun savePosition(isLandscape: Boolean, x: Int, y: Int) {
        val (xKey, yKey) = positionKeys(isLandscape)
        store.putInts(mapOf(xKey to x, yKey to y))
    }

    fun resolveInitialPosition(
        isLandscape: Boolean,
        viewWidth: Int,
        viewHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        edgeMarginPx: Int,
        safeInsets: OverlaySafeInsets = OverlaySafeInsets.ZERO
    ): Pair<Int, Int> {
        val saved = getSavedPosition(isLandscape)
        return if (saved != null) {
            OverlayDragClampHelper.clampPosition(
                x = saved.first,
                y = saved.second,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                safeInsets = safeInsets
            )
        } else {
            OverlayDragClampHelper.defaultInitialPosition(
                screenWidth = screenWidth,
                overlayWidthPx = viewWidth,
                marginPx = edgeMarginPx,
                safeInsets = safeInsets,
                screenHeight = screenHeight,
                overlayHeightPx = viewHeight
            )
        }
    }

    private fun positionKeys(isLandscape: Boolean): Pair<String, String> {
        return if (isLandscape) {
            KEY_LANDSCAPE_X to KEY_LANDSCAPE_Y
        } else {
            KEY_PORTRAIT_X to KEY_PORTRAIT_Y
        }
    }
}
