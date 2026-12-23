# Phase 01: Supabase Performance & Reliability

**Status:** ✅ Completed  
**Dependencies:** None  
**Previous Phase:** —  
**Next Phase:** [phase-02-bus40-dual-station-and-geometry-engine.md](phase-02-bus40-dual-station-and-geometry-engine.md)

---

## Objective

Resolve concrete Supabase data-flow performance bottlenecks, redundant network requests, unclosed-response risks, and concurrency hazards across the networking layer, `LocationParser`, `CarActivity`, `PhoneActivity`, and `SettingsActivity` to establish a fast, bounded, thread-safe data layer.

---

## Scope

- **In scope:**
  - `com.skul9x.locateshare.network` (`ApiService`, `RetrofitClient`, `AppLogger`, and short-lived favorites caching abstraction).
  - `LocationParser` HTTP client configuration, timeouts, and shared connection pooling.
  - `CarActivity` current-location fetch deduplication and cached favorites consumption.
  - `PhoneActivity` and `SettingsActivity` Supabase call discipline (eliminating redundant dispatch wrappers, preventing duplicate concurrent mutations, and synchronizing list state locally after confirmed mutations).
- **Out of scope:**
  - Visual redesign of Activities (Phases 04–05).
  - Bus 40 dual-station domain, geometry math, or overlay service changes (Phases 02–03).
  - Server-side Postgres schema or RPC function migrations.

---

## Requirements

### Functional
1. **Eliminate `CarActivity` Startup Double-Fetch:** Ensure opening `CarActivity` runs at most one active `GET current_location` request when `onCreate()` and `onResume()` fire in immediate succession, while preserving the existing 5-second post-success throttle and allowing `handleResume()` to fetch normally when idle and unthrottled.
2. **Bounded Timeouts & Shared OkHttp Connection Pool:** Enforce explicit connect (≤ 5s), read (≤ 6s), and total call (≤ 10s) timeouts on the Supabase `OkHttpClient`. Share the underlying connection pool and dispatcher with `LocationParser` while keeping redirect auto-following disabled for redirect URL resolution.
3. **Minimal PostgREST Payloads & Safe Response Handling:** Replace wildcard `select=*` projections on `GET` endpoints with explicit column lists retaining every field consumed by the app and existing tests (`id,url,name,updated_at` for `current_location`; `id,name,url,is_starred,created_at` for `getFavorites`; `id,url,name,is_starred` or `id,url` as required by existing starred-favorite consumers and tests). Use `Prefer: return=minimal` for mutations that do not consume returned rows, ensuring every HTTP response body is safely closed/released with zero connection leaks.
4. **Short-Lived Favorites Cache with Mutation Invalidation:** Provide a thread-safe in-memory favorites cache with a bounded TTL and explicit invalidation on add, update, star/unstar, and delete mutations. Allow `CarActivity` favorites lookups (`showFavoritesPopup` and `openStarredFavorite`) to serve fresh cached results immediately without unnecessary round-trips, refreshing automatically after expiry or invalidation.
5. **Mutation Guard & Local State Sync in `SettingsActivity`:** Block overlapping duplicate submissions triggered by rapid taps during add, edit, delete, and toggle-star operations, and minimize redundant full-table reloads by synchronizing local list state deterministically once the server confirms a mutation.
6. **Thread-Safe Singleton Client & Bounded `AppLogger`:** Ensure `RetrofitClient` initializes its `Retrofit` and `ApiService` singletons safely across threads without creating new Retrofit proxies on every call. Convert `AppLogger` into a thread-safe bounded ring buffer (retaining approximately the newest 200 entries) so long-running sessions cannot grow memory unboundedly or fail under concurrent writes from Activities and background Services.
7. **Clean Coroutine Dispatching:** Remove unnecessary `withContext(Dispatchers.IO)` wrappers around Retrofit `suspend` calls where OkHttp already manages asynchronous network execution, while keeping any blocking I/O (such as synchronous `LocationParser` work) off the main thread.

### Non-Functional
- **Resource Discipline:** Zero leaked OkHttp connections or unclosed `ResponseBody` instances across success and error paths.
- **Deterministic Testability:** Caching, deduplication, client timeout/header configuration, and logger concurrency must be verifiable on pure JVM without live Supabase network calls.
- **Backward Resilience:** Preserve graceful offline/error handling and Wi-Fi auto-open guard behavior in `CarActivity`.

---

## Constraints

- **Preserve Existing Test Compatibility:** All existing unit tests must continue to pass cleanly, including `CarActivityAutoDismissWifiTest` (specifically ensuring `handleResume()` still triggers a fetch when idle and unthrottled), `CarActivitySupabaseConnectionFailureTest`, `CarActivityFavoritesInteractionTest`, `CarActivityFloatingCardPopupTest`, `CarActivityBus40IntegrationTest`, `LocationParserTest`, and `SupabaseIntegrationTest`.
  - Keep `id` present in `getCurrentLocation()` and `getStarredFavorite()` projections so `SupabaseIntegrationTest` assertions remain valid.
  - Keep existing `ApiService` mutation call sites compatible, or update `SupabaseIntegrationTest` consistently if mutation return types change to eliminate unused `ResponseBody` handling.
- **No Credential or Schema Changes:** Keep credentials sourced solely from `SupabaseConfig` and do not alter Supabase table names, columns, or endpoints.
- **Minimal Dependency Footprint:** Rely solely on existing Retrofit, OkHttp, Kotlin standard library, and Coroutines dependencies without introducing DI frameworks or third-party caching libraries.

---

## Dependencies

- Existing `com.squareup.retrofit2:retrofit:2.9.0`, `com.squareup.retrofit2:converter-gson:2.9.0`, and `com.squareup.okhttp3:okhttp:4.12.0`.
- Existing `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3` and `kotlinx-coroutines-test:1.7.3`.
- **No new Gradle dependencies required.**

---

## Acceptance Criteria

- [x] Back-to-back `onCreate()` and `onResume()` invocations in `CarActivity` execute only one in-flight `getCurrentLocation` request, while an idle and unthrottled `handleResume()` still fetches normally.
- [x] Supabase and `LocationParser` OkHttp clients enforce finite connect/read/call timeouts within spec and share connection pooling.
- [x] All PostgREST `GET` calls request explicit column projections (no `select=*`), and mutations avoid unnecessary `return=representation` payloads and unclosed response bodies.
- [x] Favorites cache serves hits within TTL, refreshes after TTL expiry, and invalidates immediately upon add, update, star/unstar, and delete mutations.
- [x] `SettingsActivity` prevents overlapping duplicate mutations and minimizes redundant full-list reloads.
- [x] `RetrofitClient` consistently returns a thread-safe singleton `ApiService`, and `AppLogger` safely handles concurrent multi-threaded logging within its bounded capacity.
- [x] Redundant `withContext(Dispatchers.IO)` wrappers around Retrofit `suspend` calls are removed without moving blocking work onto the main thread.
- [x] All existing unit tests pass with zero regressions.

---

## Comprehensive File-Based Test

**Test File (1 file only):** `app/src/test/java/com/skul9x/locateshare/network/SupabasePerformanceAndReliabilityTest.kt`

### Required Verification Scenarios
1. **`CarActivity` Fetch Deduplication & Throttle:** Verify that initiating a second `fetchCurrentLocation` while one is already in flight does not launch a duplicate request; verify the 5-second post-success throttle still applies; verify an idle, unthrottled `handleResume()` still triggers a fetch.
2. **Singleton Client, Timeouts & Shared Pool:** Verify `RetrofitClient` returns the same singleton `ApiService` instance under concurrent access, enforces bounded non-zero connect/read/call timeouts, and shares its connection pool with `LocationParser` while `LocationParser` keeps redirect following disabled and finite timeouts set.
3. **PostgREST Projections & Minimal Mutation Headers:** Using an intercepted/fake HTTP layer (zero live network calls), verify `GET` requests send explicit `select=` parameters (never `*`, retaining `id` for `current_location` and starred favorites) and mutation requests send minimal return preference headers with safe response consumption/closure.
4. **Favorites Cache Lifecycle:** Verify repeated reads within TTL return cached data without hitting the remote source, reads after TTL expiry trigger a fresh fetch, and add/update/star/delete mutations immediately invalidate cached entries.
5. **Concurrent Bounded `AppLogger`:** Verify concurrent writes from multiple threads never throw exceptions, never exceed the configured entry cap, and retain the newest log entries in order.
