# Phase 01: TimBus Domain & HTTP Client

**Status:** ✅ Completed  
**Dependencies:** None  
**Previous Phase:** —  
**Next Phase:** [phase-02-overlay-controller-and-polling-engine.md](phase-02-overlay-controller-and-polling-engine.md)

---

## Objective

Implement the pure-Kotlin TimBus data models, polymorphic JSON response parser, strict Route 40 filter, Vietnamese display formatters, and resilient OkHttp client (with primary/fallback URL failover) under `com.skul9x.locateshare.bus`, matching the verified protocol from `osin_bot_tele-main/src/timbus/client.rs`.

---

## Scope

- Pure-Kotlin/JVM domain, parsing, formatting, and HTTP networking layer for Station `1816` (Aeon Mall Long Biên) and Route `40`.
- Excludes coroutine polling orchestration, `WindowManager` drag math, XML layouts, and Android `Service` / `Activity` integration (covered in Phases 02–04).

---

## Requirements

### Functional
1. **TimBus API Contract:**
   - Primary URL: `POST http://timbus.vn/Engine/Business/Vehicle/action.ashx?act=partremained`
   - Fallback URL: `POST http://timbus.vn/Engine/Business/action.ashx?act=partremained`
   - Required Headers:
     - `User-Agent`: `Mozilla/5.0 (Windows NT 10.0; Win64; x64)`
     - `Referer`: `http://timbus.vn/`
     - `Content-Type`: `application/x-www-form-urlencoded; charset=UTF-8`
   - Form Body: `act=partremained&State=true&StationID=1816&FleetOver=`
2. **Polymorphic JSON Deserialization:**
   - Accept both object envelope `{"success":true,"st":true,"dt":[...]}` and direct JSON array `[...]`.
   - Treat `{"dt": null}` and `{}` as empty vehicle list (`emptyList()`).
   - Throw/return parse failure with message containing `"Missing 'dt' array"` when given a non-empty JSON object without `"dt"`.
   - Handle polymorphic field types safely:
     - `BienKiemSoat` (or aliases `plate`, `bien_kiem_soat`): skip items whose plate is null or blank.
     - `Fleet` (or `route`): string or integer (e.g., `"40"`, `40`, `"40CT"`).
     - `FleetCode` (or `next_station`): string (e.g., `"40 (Về Công viên Thống Nhất)"`).
     - `PartRemained` (or `distance`, `distance_m`): number or numeric string in meters (default `0.0`).
     - `TimeRemained` (or `eta_seconds`): integer, float, numeric string, or `null` (seconds).
     - `Speed` (or `speed`): number, numeric string, or `null` (km/h, default `0.0`).
     - `direction`: optional integer; if absent, infer `0` when `FleetCode` contains `"về"` or `"ve"` (case-insensitive), else `1`.
3. **Strict Route Matching (`isMatchingRoute`):**
   - Support comma-delimited target filters (default `"40"`).
   - Match exact case-insensitive route (`"40"`).
   - Match prefix `"40"` followed solely by alphabetic or separator (`-`, `_`, space) characters (e.g., `"40CT"`, `"40-CT"`, `"40_ct"`, `"40 CT"`, `"40A"`, `"40B"`).
   - Strictly reject numeric extensions (`"400"`, `"140"`, `"04"`, `"40-1"`, `"52CT"`).
4. **Sorting & Filtering:**
   - Sort matched `BusVehicle` items ascending by `distanceMeters` (`PartRemained`).
5. **Formatting & Service Hours Helpers:**
   - **Plate (`formatPlate`):** 8-char alphanumeric string without `-` or `.` (e.g., `"29E95762"`) formats to `"29E-957.62"`; otherwise trimmed input.
   - **Distance (`formatDistance`):** `< 1000.0` m → `"${meters.roundToInt()} m"` (e.g., `505 m`); `>= 1000.0` m → `String.format(Locale.US, "%.1f km", meters / 1000.0)` (e.g., `2.8 km`).
   - **ETA (`computeEtaMinutes` & `formatEta`):**
     - If `etaSeconds != null && etaSeconds > 0`: if `etaSeconds <= 30`, format as `"< 1 phút"`; otherwise `ceil(etaSeconds / 60.0).toInt().coerceAtLeast(1)` → `"~${mins} phút"` (e.g., `403s` → `"~7 phút"`).
     - If `etaSeconds == null || etaSeconds <= 0`: estimate from `distanceMeters` and speed `if (speedKmh > 5.0) speedKmh else 25.0` km/h (`(distanceMeters / (effectiveSpeed * 1000.0 / 60.0)).roundToInt().coerceAtLeast(1)`).
   - **Operating Hours (`isOffServiceHours(hour, minute)`):** Off-service when `hour < 5` or `hour > 21` or `(hour == 21 && minute >= 30)` (Route 40 off-hours: `21:30 – 05:00`, UTC+7).

### Non-Functional
- **Timeouts:** OkHttp `connectTimeout = 5s`, `readTimeout = 5s`, `callTimeout = 8s`.
- **Resource Safety:** Always close `okhttp3.Response` via `.use { ... }`.
- **Pure JVM Testability:** Zero `android.*` imports in `TimBusModels.kt`, `TimBusParser.kt`, and `TimBusClient.kt` (except default logger delegation if passed as a lambda `(String) -> Unit`).

---

## How to Implement

1. **Create `TimBusModels.kt`:**
   - Constants: `STATION_AEON_MALL = 1816`, `ROUTE_40 = "40"`.
   - `data class BusVehicle(val plate: String, val route: String, val distanceMeters: Double, val etaSeconds: Long?, val speedKmh: Double, val fleetCode: String?, val direction: Int)`.
   - `sealed interface BusUiState`:
     - `data object Loading : BusUiState`
     - `data class Success(val primary: BusVehicle, val next: BusVehicle?, val totalCount: Int, val updatedAtFormatted: String) : BusUiState`
     - `data class Empty(val updatedAtFormatted: String) : BusUiState`
     - `data class OffServiceHours(val updatedAtFormatted: String) : BusUiState`
     - `data class Error(val message: String, val updatedAtFormatted: String) : BusUiState`

2. **Create `TimBusParser.kt`:**
   - Implement `object TimBusParser` using `com.google.gson.JsonParser.parseString(json)` to traverse `JsonElement` nodes without throwing on polymorphic primitive types (`"40"` vs `40`, `"150.5"` vs `150.5`).
   - Add private extraction helpers: `JsonObject.optTrimmedString(vararg keys: String)`, `JsonObject.optDouble(vararg keys: String)`, `JsonObject.optLong(vararg keys: String)`.
   - Implement `parseResponse(json: String, targetRoute: String? = ROUTE_40): List<BusVehicle>`:
     - Trim input; throw `IllegalArgumentException("Empty TimBus JSON payload")` if blank.
     - Handle `JsonArray` directly or `JsonObject` (`dt` array, `dt == null` -> `emptyList()`, empty object `size() == 0` -> `emptyList()`, non-empty object without `dt` -> throw `IllegalArgumentException("Missing 'dt' array in TimBus response")`).
     - Filter via `isMatchingRoute(route, targetRoute)`, skip blank plates, format plate via `formatPlate`, and sort by `distanceMeters` ascending.
   - Implement `isMatchingRoute`, `formatPlate`, `formatDistance`, `computeEtaMinutes`, `formatEta`, and `isOffServiceHours`.

3. **Create `TimBusClient.kt`:**
   - Define `interface ITimBusClient { suspend fun fetchStationVehicles(stationId: Int = STATION_AEON_MALL, routeFilter: String = ROUTE_40): Result<List<BusVehicle>> }`.
   - Define `fun interface TimBusHttpTransport { fun postForm(url: String, headers: Map<String, String>, formBody: String): String }`.
   - Implement `class OkHttpTimBusTransport(private val okHttpClient: OkHttpClient = defaultOkHttpClient()) : TimBusHttpTransport` using `RequestBody.create` / `toRequestBody("application/x-www-form-urlencoded; charset=UTF-8".toMediaType())`, checking `response.isSuccessful`, throwing `IOException("TimBus HTTP ${response.code}")` on non-2xx.
   - Implement `class TimBusClient(...) : ITimBusClient`:
     - Attempt `PRIMARY_URL`; on any exception (except `CancellationException`, which must be rethrown), log fallback notice and attempt `FALLBACK_URL`.
     - Parse JSON using `TimBusParser.parseResponse(rawJson, routeFilter)`.
     - Return `Result.success(vehicles)` or `Result.failure(lastException)`.

---

## Files to Create / Modify

| Action | Path | Purpose |
| :--- | :--- | :--- |
| **Create** | `app/src/main/java/com/skul9x/locateshare/bus/TimBusModels.kt` | `BusVehicle`, `BusUiState`, and Station/Route constants |
| **Create** | `app/src/main/java/com/skul9x/locateshare/bus/TimBusParser.kt` | Polymorphic Gson `JsonParser`, route matching, formatters, off-hours check |
| **Create** | `app/src/main/java/com/skul9x/locateshare/bus/TimBusClient.kt` | `ITimBusClient`, `TimBusHttpTransport`, `OkHttpTimBusTransport`, primary/fallback failover |
| **Create** | `app/src/test/java/com/skul9x/locateshare/bus/TimBusClientAndParserTest.kt` | Single comprehensive JVM unit test file for Phase 01 |

---

## Dependencies

- Existing `com.squareup.okhttp3:okhttp:4.12.0` (declared in `app/build.gradle.kts`).
- Existing `com.google.code.gson` (bundled via `com.squareup.retrofit2:converter-gson:2.9.0`).
- Existing `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3` & `kotlinx-coroutines-test:1.7.3`.
- **No Gradle dependency changes required in Phase 01.**

---

## Constraints

- **No Android Imports:** Keep `TimBusModels.kt`, `TimBusParser.kt`, and `TimBusClient.kt` free of `android.*` classes so tests run purely on JVM without Robolectric.
- **No Modifications to Existing Supabase Networking:** Do not alter `ApiService.kt`, `RetrofitClient`, or `SupabaseConfig.kt`.
- **Exception Discipline:** Never swallow `CancellationException`; never crash on unexpected JSON shapes or null fields.

---

## Acceptance Criteria

- [x] `TimBusParser.parseResponse` accurately parses real TimBus JSON responses (`dt` envelope and raw arrays) with polymorphic types.
- [x] `isMatchingRoute` accepts `"40"`, `"40CT"`, `"40-CT"`, `"40_ct"`, `"40A"`, `"40B"` and rejects `"400"`, `"140"`, `"04"`, `"40-1"`, `"52CT"`.
- [x] Approaching vehicles are sorted closest-first by `distanceMeters`.
- [x] `formatPlate`, `formatDistance`, `formatEta` (both direct and speed-fallback), and `isOffServiceHours` match specification across all boundary values.
- [x] `TimBusClient` sends exact required headers/body to `PRIMARY_URL`, automatically fails over to `FALLBACK_URL` when primary fails, and returns `Result.failure` when both fail.
- [x] All tests in `TimBusClientAndParserTest.kt` are self-contained on JVM with zero network calls.

---

## Comprehensive File-Based Test

**Test File (1 file only):** `app/src/test/java/com/skul9x/locateshare/bus/TimBusClientAndParserTest.kt`

### Required Test Cases
1. `parseResponse_liveTimBusEnvelope_filtersRoute40AndSortsByDistance`: Feed the captured Station `1816` JSON (containing routes `52`, `98`, `40`, `47B`, `100`, `55`, `69` plus an extra `40CT` and `400`), assert only `40` and `40CT` remain, plates are formatted (`29E-957.62`), and items are ordered nearest-first.
2. `parseResponse_rawArrayAndPolymorphicTypes_parsesGracefully`: Verify raw `[...]` payload where `Fleet` is integer `40`, `PartRemained` is `"150.5"`, `TimeRemained` is `"45"`, `Speed` is `"35.2"`, and `FleetCode` contains `"về"` (direction `0`).
3. `parseResponse_emptyDtNullAndEmptyObject_returnsEmptyList`: Verify `{"dt": null}` and `{}` return empty lists.
4. `parseResponse_objectMissingDt_throwsDescriptiveError`: Verify `{"error":"Unauthorized"}` throws exception containing `"Missing 'dt' array"`.
5. `isMatchingRoute_positiveAndNegativeMatrix`: Test `"40"`, `" 40 "`, `"40CT"`, `"40-CT"`, `"40_ct"`, `"40A"`, `"40B"`, `"40 CT"` (`true`) vs `"400"`, `"140"`, `"04"`, `"40-1"`, `"52CT"`, `""` (`false`).
6. `formatters_plateDistanceEtaAndOffServiceHours`: Verify `formatPlate("29E95762")` -> `"29E-957.62"`, `formatDistance(505.0)` -> `"505 m"`, `formatDistance(2800.0)` -> `"2.8 km"`, `formatEta(25, ...)` -> `"< 1 phút"`, `formatEta(403, ...)` -> `"~7 phút"`, `formatEta(null, 2500.0, 0.0)` uses 25 km/h fallback (`~6 phút`), and `isOffServiceHours` boundaries (`04:59` true, `05:00` false, `21:29` false, `21:30` true).
7. `timBusClient_primarySuccess_sendsExpectedHeadersAndFormBody`: Use fake `TimBusHttpTransport` to verify URL, `User-Agent`, `Referer`, `Content-Type`, and `StationID=1816` body.
8. `timBusClient_primaryFails_fallsBackToSecondaryUrlAndSucceeds`: Fake transport throws `IOException` on `PRIMARY_URL` and returns valid JSON on `FALLBACK_URL`; assert `Result.isSuccess` and parsed vehicles returned.
9. `timBusClient_bothEndpointsFail_returnsFailureResult`: Fake transport throws on both URLs; assert `Result.isFailure`.
