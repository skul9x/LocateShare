package com.skul9x.locateshare.bus

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Pure-JVM parser, route matcher, display formatter, and service-hours checker for TimBus API data.
 */
object TimBusParser {

    /**
     * Parses a TimBus JSON payload (`{"dt": [...]}` envelope or direct JSON array) into
     * filtered, normalized [BusVehicle] items sorted nearest-first by [BusVehicle.distanceMeters].
     */
    fun parseResponse(json: String, targetRoute: String? = ROUTE_40): List<BusVehicle> {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Empty TimBus JSON payload")
        }

        val root = try {
            // Gson 2.8.5 (bundled with converter-gson:2.9.0) does not provide static JsonParser.parseString().
            JsonParser().parse(trimmed)
        } catch (e: JsonParseException) {
            throw IllegalArgumentException("Invalid TimBus JSON: ${e.message}", e)
        }

        val itemsArray: JsonArray = when {
            root.isJsonArray -> root.asJsonArray
            root.isJsonObject -> {
                val obj = root.asJsonObject
                if (obj.has("dt")) {
                    val dt = obj.get("dt")
                    if (dt == null || dt.isJsonNull) {
                        return emptyList()
                    }
                    if (!dt.isJsonArray) {
                        throw IllegalArgumentException("Invalid 'dt' field in TimBus response: expected array or null")
                    }
                    dt.asJsonArray
                } else if (obj.size() == 0) {
                    return emptyList()
                } else {
                    throw IllegalArgumentException("Missing 'dt' array in TimBus response")
                }
            }
            else -> throw IllegalArgumentException("Invalid TimBus JSON root: expected object or array")
        }

        val vehicles = ArrayList<BusVehicle>(itemsArray.size())
        for (element in itemsArray) {
            if (!element.isJsonObject) continue
            val item = element.asJsonObject

            val route = item.optTrimmedString("Fleet", "route").orEmpty()
            if (targetRoute != null && !isMatchingRoute(route, targetRoute)) {
                continue
            }

            val rawPlate = item.optTrimmedString("BienKiemSoat", "plate", "bien_kiem_soat")
            if (rawPlate.isNullOrBlank()) {
                continue
            }

            val fleetCode = item.optTrimmedString("FleetCode", "next_station")
            val distanceMeters = item.optDouble("PartRemained", "distance", "distance_m") ?: 0.0
            val etaSeconds = item.optLong("TimeRemained", "eta_seconds")
            val speedKmh = item.optDouble("Speed", "speed") ?: 0.0
            val direction = item.optLong("direction")?.toInt() ?: inferDirection(fleetCode)

            vehicles.add(
                BusVehicle(
                    plate = formatPlate(rawPlate),
                    route = route,
                    distanceMeters = distanceMeters,
                    etaSeconds = etaSeconds,
                    speedKmh = speedKmh,
                    fleetCode = fleetCode,
                    direction = direction
                )
            )
        }

        return vehicles.sortedBy { it.distanceMeters }
    }

    /**
     * Checks whether [fleetStr] matches any comma-separated target in [targetFilter],
     * accepting exact matches and alphabetic/separator suffix variants (e.g. "40CT", "40-CT", "40A")
     * while rejecting numeric extensions (e.g. "400", "140", "04", "40-1").
     */
    fun isMatchingRoute(fleetStr: String, targetFilter: String = ROUTE_40): Boolean {
        val fleet = fleetStr.trim()
        if (fleet.isEmpty()) return false

        for (rawTarget in targetFilter.split(',')) {
            val target = rawTarget.trim()
            if (target.isEmpty()) continue

            if (fleet.equals(target, ignoreCase = true)) {
                return true
            }

            if (fleet.length > target.length) {
                val prefix = fleet.substring(0, target.length)
                if (prefix.equals(target, ignoreCase = true)) {
                    val suffix = fleet.substring(target.length)
                    val validSuffix = suffix.isNotEmpty() &&
                        suffix.all { it.isLetter() || it == '-' || it == '_' || it == ' ' }
                    if (validSuffix) {
                        return true
                    }
                }
            }
        }
        return false
    }

    /**
     * Formats an 8-character alphanumeric plate (e.g. `"29E95762"`) as `"29E-957.62"`.
     */
    fun formatPlate(raw: String): String {
        val trimmed = raw.trim()
        return if (
            trimmed.length == 8 &&
            !trimmed.contains('-') &&
            !trimmed.contains('.') &&
            trimmed.all { it.isLetterOrDigit() }
        ) {
            "${trimmed.substring(0, 3)}-${trimmed.substring(3, 6)}.${trimmed.substring(6)}"
        } else {
            trimmed
        }
    }

    /**
     * Formats distance in meters (`"505 m"`) or kilometers (`"2.8 km"`).
     */
    fun formatDistance(meters: Double): String {
        val safeMeters = if (meters.isFinite()) meters.coerceAtLeast(0.0) else 0.0
        return if (safeMeters < 1000.0) {
            "${safeMeters.roundToInt()} m"
        } else {
            String.format(Locale.US, "%.1f km", safeMeters / 1000.0)
        }
    }

    /**
     * Computes ETA in minutes from direct [etaSeconds] when positive, or estimates from
     * [distanceMeters] and [speedKmh] (falling back to 25 km/h when speed <= 5 km/h).
     */
    fun computeEtaMinutes(etaSeconds: Long?, distanceMeters: Double, speedKmh: Double): Int {
        if (etaSeconds != null && etaSeconds > 0L) {
            return ceil(etaSeconds / 60.0).toInt().coerceAtLeast(1)
        }
        val safeDistance = if (distanceMeters.isFinite()) distanceMeters.coerceAtLeast(0.0) else 0.0
        val effectiveSpeed = if (speedKmh.isFinite() && speedKmh > 5.0) speedKmh else 25.0
        val metersPerMinute = effectiveSpeed * 1000.0 / 60.0
        return (safeDistance / metersPerMinute).roundToInt().coerceAtLeast(1)
    }

    /**
     * Formats ETA for Vietnamese overlay display (`"< 1 phút"` or `"~N phút"`).
     */
    fun formatEta(etaSeconds: Long?, distanceMeters: Double, speedKmh: Double): String {
        if (etaSeconds != null && etaSeconds in 1L..30L) {
            return "< 1 phút"
        }
        return "~${computeEtaMinutes(etaSeconds, distanceMeters, speedKmh)} phút"
    }

    /**
     * Formats ETA concisely for the Compact Pill overlay (`"<1p"` or `"~Np"`).
     */
    fun formatCompactEta(etaSeconds: Long?, distanceMeters: Double, speedKmh: Double): String {
        if (etaSeconds != null && etaSeconds in 1L..30L) {
            return "<1p"
        }
        return "~${computeEtaMinutes(etaSeconds, distanceMeters, speedKmh)}p"
    }

    /**
     * Returns true during Route 40 off-service hours (`21:30 – 05:00`, local time).
     */
    fun isOffServiceHours(hour: Int, minute: Int): Boolean {
        return hour < 5 || hour > 21 || (hour == 21 && minute >= 30)
    }

    private fun inferDirection(fleetCode: String?): Int {
        if (fleetCode == null) return 1
        val lower = fleetCode.lowercase(Locale.ROOT)
        return if (lower.contains("về") || lower.contains("ve")) 0 else 1
    }

    private fun JsonObject.optTrimmedString(vararg keys: String): String? {
        for (key in keys) {
            val primitive = optPrimitive(key) ?: continue
            if (!primitive.isString && !primitive.isNumber) continue
            val value = primitive.asString.trim()
            if (value.isNotEmpty()) {
                return value
            }
        }
        return null
    }

    private fun JsonObject.optDouble(vararg keys: String): Double? {
        for (key in keys) {
            val primitive = optPrimitive(key) ?: continue
            val parsed = try {
                when {
                    primitive.isNumber -> primitive.asDouble.takeIf { it.isFinite() }
                    primitive.isString -> primitive.asString.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
                    else -> null
                }
            } catch (_: NumberFormatException) {
                null
            }
            if (parsed != null) return parsed
        }
        return null
    }

    private fun JsonObject.optLong(vararg keys: String): Long? {
        for (key in keys) {
            val primitive = optPrimitive(key) ?: continue
            val parsed = try {
                when {
                    // Gson stores JSON numbers as LazilyParsedNumber; avoid direct asLong on decimals.
                    primitive.isNumber -> {
                        primitive.asString.trim().toLongOrNull()
                            ?: primitive.asDouble.takeIf { it.isFinite() }?.toLong()
                    }
                    primitive.isString -> {
                        val s = primitive.asString.trim()
                        s.toLongOrNull() ?: s.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()
                    }
                    else -> null
                }
            } catch (_: NumberFormatException) {
                null
            }
            if (parsed != null) return parsed
        }
        return null
    }

    private fun JsonObject.optPrimitive(key: String): JsonPrimitive? {
        if (!has(key)) return null
        val element = get(key) ?: return null
        return if (element.isJsonPrimitive) element.asJsonPrimitive else null
    }
}
