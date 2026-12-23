package com.skul9x.locateshare.network

import android.app.Dialog
import android.content.Context
import android.content.Intent
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import com.skul9x.locateshare.CarActivity
import com.skul9x.locateshare.util.INetworkConnectivityObserver
import com.skul9x.locateshare.util.LocationParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response as OkHttpResponse
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class SupabasePerformanceAndReliabilityTest {

    private val testDispatcher = StandardTestDispatcher()

    private class NoOpNetworkObserver : INetworkConnectivityObserver {
        override fun startListening(onInternetRestored: () -> Unit) {}
        override fun stopListening() {}
        override fun isListening(): Boolean = false
    }

    private class FakeDialog(context: Context) : Dialog(context) {
        var isShowingState = false
        override fun show() {
            isShowingState = true
        }
        override fun dismiss() {
            isShowingState = false
        }
        override fun isShowing(): Boolean = isShowingState
    }

    private class TestableCarActivity : CarActivity() {
        val openedUrls = mutableListOf<String>()
        val startedIntents = mutableListOf<Intent>()
        var createdDialog: FakeDialog? = null

        override fun openMap(url: String) {
            openedUrls.add(url)
        }

        override fun startActivity(intent: Intent?) {
            if (intent != null) startedIntents.add(intent)
        }

        override fun createFavoritesDialog(favorites: List<FavoriteLocation>): Dialog {
            return FakeDialog(this).also { createdDialog = it }
        }
    }

    private class TrackingResponseBody(
        private val content: String,
        private val mediaType: MediaType = "application/json; charset=utf-8".toMediaType()
    ) : ResponseBody() {
        private val bytes = content.toByteArray(Charsets.UTF_8)
        private val closedFlag = AtomicBoolean(false)

        val isClosed: Boolean
            get() = closedFlag.get()

        override fun contentType(): MediaType = mediaType

        override fun contentLength(): Long = bytes.size.toLong()

        override fun source(): BufferedSource = Buffer().write(bytes)

        override fun close() {
            closedFlag.set(true)
            super.close()
        }
    }

    private class RecordingApiService(
        private val getCurrentLocationHandler: suspend () -> List<CurrentLocation> = { emptyList() },
        private val getFavoritesHandler: suspend () -> List<FavoriteLocation> = { emptyList() },
        private val getStarredHandler: suspend () -> List<FavoriteLocation> = { emptyList() },
        private val addHandler: suspend (InsertFavorite) -> Response<Unit> = { Response.success(Unit) },
        private val updateHandler: suspend (String, UpdateFavorite) -> Response<Unit> = { _, _ -> Response.success(Unit) },
        private val unstarAllHandler: suspend (UpdateStarred) -> Response<Unit> = { Response.success(Unit) },
        private val deleteHandler: suspend (String) -> Response<Unit> = { Response.success(Unit) }
    ) : ApiService {
        val currentLocationCalls = AtomicInteger(0)
        val favoritesCalls = AtomicInteger(0)
        val starredCalls = AtomicInteger(0)
        val addCalls = AtomicInteger(0)
        val updateCalls = AtomicInteger(0)
        val unstarAllCalls = AtomicInteger(0)
        val deleteCalls = AtomicInteger(0)

        override suspend fun getCurrentLocation(select: String, id: String): List<CurrentLocation> {
            currentLocationCalls.incrementAndGet()
            return getCurrentLocationHandler()
        }

        override suspend fun updateCurrentLocation(id: String, body: UpdateCurrentLocation): Response<Unit> {
            return Response.success(Unit)
        }

        override suspend fun getFavorites(select: String, order: String): List<FavoriteLocation> {
            favoritesCalls.incrementAndGet()
            return getFavoritesHandler()
        }

        override suspend fun getStarredFavorite(select: String, isStarred: String, limit: Int): List<FavoriteLocation> {
            starredCalls.incrementAndGet()
            return getStarredHandler()
        }

        override suspend fun addFavorite(body: InsertFavorite): Response<Unit> {
            addCalls.incrementAndGet()
            return addHandler(body)
        }

        override suspend fun updateFavorite(id: String, body: UpdateFavorite): Response<Unit> {
            updateCalls.incrementAndGet()
            return updateHandler(id, body)
        }

        override suspend fun unstarAll(isStarred: String, body: UpdateStarred): Response<Unit> {
            unstarAllCalls.incrementAndGet()
            return unstarAllHandler(body)
        }

        override suspend fun deleteFavorite(id: String): Response<Unit> {
            deleteCalls.incrementAndGet()
            return deleteHandler(id)
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread(): Boolean = true
        })
        AppLogger.clear()
    }

    @After
    fun tearDown() {
        AppLogger.clear()
        Dispatchers.resetMain()
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    // ==================== 1. CarActivity Fetch Deduplication & Throttle ====================

    @Test
    fun carActivity_inFlightGuardPreventsDuplicateFetchAndPreservesThrottleAndRetry() = runTest(testDispatcher) {
        var now = 10_000L
        var gate = CompletableDeferred<List<CurrentLocation>>()
        var shouldFail = false

        val fakeApi = RecordingApiService(
            getCurrentLocationHandler = {
                if (shouldFail) throw UnknownHostException("offline")
                gate.await()
            }
        )

        val activity = TestableCarActivity().apply {
            coroutineScope = CoroutineScope(testDispatcher)
            networkObserver = NoOpNetworkObserver()
            currentTimeProvider = { now }
            api = fakeApi
        }

        // Back-to-back startup calls while first request is still in flight
        activity.fetchCurrentLocation(isManualReload = false)
        activity.handleResume()
        activity.fetchCurrentLocation(isManualReload = false)
        runCurrent()

        assertEquals("Only one in-flight getCurrentLocation call should execute", 1, fakeApi.currentLocationCalls.get())
        assertTrue("Job should remain active while suspended", activity.currentLocationFetchJob?.isActive == true)

        // Complete the first request successfully at t = 10_000
        gate.complete(listOf(CurrentLocation(id = 1, url = "https://maps.google.com/?q=1", name = "Home")))
        advanceUntilIdle()

        assertNull("In-flight job must be cleared after completion", activity.currentLocationFetchJob)
        assertEquals(10_000L, activity.connectionGuard.lastSuccessfulFetchTime)

        // Within 5s throttle window -> skipped
        now = 12_000L
        activity.handleResume()
        now = 14_999L
        activity.handleResume()
        advanceUntilIdle()
        assertEquals("Resume calls within 5s must be throttled", 1, fakeApi.currentLocationCalls.get())

        // At 5s boundary -> allowed again, simulate network failure
        now = 15_000L
        shouldFail = true
        activity.handleResume()
        advanceUntilIdle()

        assertEquals("Idle unthrottled handleResume must trigger fetch", 2, fakeApi.currentLocationCalls.get())
        assertNull("In-flight job must be cleared after error", activity.currentLocationFetchJob)
        assertTrue("First connection failure must set Wi-Fi auto-open guard", activity.connectionGuard.hasAutoOpenedWifiOnFailure)

        // Subsequent manual retry should be allowed immediately because in-flight job was cleared
        shouldFail = false
        gate = CompletableDeferred(listOf(CurrentLocation(id = 1, url = "https://maps.google.com/?q=2", name = "Work")))
        activity.fetchCurrentLocation(isManualReload = true)
        advanceUntilIdle()

        assertEquals("Retry after failure should execute normally", 3, fakeApi.currentLocationCalls.get())
        assertFalse("Success must reset Wi-Fi auto-open guard", activity.connectionGuard.hasAutoOpenedWifiOnFailure)
    }

    @Test
    fun carActivity_idleUnthrottledHandleResumeFetchesNormally() = runTest(testDispatcher) {
        val fakeApi = RecordingApiService(
            getCurrentLocationHandler = {
                listOf(CurrentLocation(id = 1, url = "https://maps.google.com/?q=9", name = "Station"))
            }
        )
        val activity = TestableCarActivity().apply {
            coroutineScope = CoroutineScope(testDispatcher)
            networkObserver = NoOpNetworkObserver()
            currentTimeProvider = { 50_000L }
            api = fakeApi
        }

        activity.handleResume()
        advanceUntilIdle()

        assertEquals(1, fakeApi.currentLocationCalls.get())
    }

    // ==================== 2. Singleton Client, Bounded Timeouts & Shared Pool ====================

    @Test
    fun retrofitClient_isThreadSafeSingletonWithBoundedTimeoutsAndSharedPoolWithLocationParser() {
        val threadCount = 16
        val pool = Executors.newFixedThreadPool(threadCount)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threadCount)
        val clients = CopyOnWriteArrayList<Retrofit>()
        val services = CopyOnWriteArrayList<ApiService>()

        try {
            repeat(threadCount) {
                pool.submit {
                    try {
                        startLatch.await()
                        clients.add(RetrofitClient.getClient())
                        services.add(RetrofitClient.getApiService())
                    } finally {
                        doneLatch.countDown()
                    }
                }
            }
            startLatch.countDown()
            assertTrue("All threads should complete promptly", doneLatch.await(5, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }

        assertEquals(threadCount, clients.size)
        assertEquals(threadCount, services.size)

        val expectedClient = clients.first()
        val expectedService = services.first()
        clients.forEach { assertSame("RetrofitClient.getClient() must return singleton", expectedClient, it) }
        services.forEach { assertSame("RetrofitClient.getApiService() must return singleton", expectedService, it) }

        val supabaseClient = RetrofitClient.supabaseOkHttpClient
        val parserClient = LocationParser.client

        assertTrue("Supabase connect timeout must be in 1..5000ms", supabaseClient.connectTimeoutMillis in 1..5_000)
        assertTrue("Supabase read timeout must be in 1..6000ms", supabaseClient.readTimeoutMillis in 1..6_000)
        assertTrue("Supabase call timeout must be in 1..10000ms", supabaseClient.callTimeoutMillis in 1..10_000)

        assertTrue("LocationParser connect timeout must be in 1..5000ms", parserClient.connectTimeoutMillis in 1..5_000)
        assertTrue("LocationParser read timeout must be in 1..6000ms", parserClient.readTimeoutMillis in 1..6_000)
        assertTrue("LocationParser call timeout must be in 1..10000ms", parserClient.callTimeoutMillis in 1..10_000)

        assertFalse("LocationParser must disable followRedirects", parserClient.followRedirects)
        assertFalse("LocationParser must disable followSslRedirects", parserClient.followSslRedirects)

        assertSame(
            "LocationParser and Supabase must share the exact same ConnectionPool",
            supabaseClient.connectionPool,
            parserClient.connectionPool
        )
        assertSame(
            "LocationParser and Supabase must share the exact same Dispatcher",
            supabaseClient.dispatcher,
            parserClient.dispatcher
        )
        assertTrue(
            "LocationParser must derive from auth-free baseOkHttpClient and carry no interceptors",
            parserClient.interceptors.isEmpty()
        )
        assertEquals(
            "Supabase client must attach only its auth interceptor",
            1,
            supabaseClient.interceptors.size
        )
    }

    // ==================== 3. PostgREST Projections, Prefer Header & Body Closure ====================

    @Test
    fun apiService_sendsExplicitSelectsAndMinimalMutationHeadersAndClosesAllBodies() = runTest {
        val capturedRequests = CopyOnWriteArrayList<Request>()
        val trackedBodies = CopyOnWriteArrayList<TrackingResponseBody>()
        var nextStatusCode = 200
        var nextJson = "[]"

        val fakeNetworkInterceptor = Interceptor { chain ->
            val request = chain.request()
            capturedRequests.add(request)
            val body = TrackingResponseBody(nextJson)
            trackedBodies.add(body)
            OkHttpResponse.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(nextStatusCode)
                .message(if (nextStatusCode == 204) "No Content" else "OK")
                .body(body)
                .build()
        }

        val interceptedClient = RetrofitClient.supabaseOkHttpClient.newBuilder()
            .addInterceptor(fakeNetworkInterceptor)
            .build()

        val fakeApi = RetrofitClient.buildRetrofit(interceptedClient).create(ApiService::class.java)

        // GET current_location
        nextStatusCode = 200
        nextJson = """[{"id":1,"url":"https://maps.google.com/?q=1","name":"Home","updated_at":"2026-01-01T00:00:00Z"}]"""
        val loc = fakeApi.getCurrentLocation()
        assertEquals(1, loc.single().id)

        // GET favorites
        nextJson = """[{"id":10,"name":"A","url":"https://maps.google.com/?q=a","is_starred":true,"created_at":"2026-01-01T00:00:00Z"}]"""
        val favs = fakeApi.getFavorites()
        assertEquals(10L, favs.single().id)

        // GET starred favorite
        nextJson = """[{"id":10,"url":"https://maps.google.com/?q=a","name":"A","is_starred":true}]"""
        val starred = fakeApi.getStarredFavorite()
        assertEquals(10L, starred.single().id)

        // Verify GET request projections and headers
        val getCurrentReq = capturedRequests[0]
        assertEquals(SupabaseSelect.CURRENT_LOCATION, getCurrentReq.url.queryParameter("select"))
        assertTrue(getCurrentReq.url.queryParameter("select")!!.split(",").contains("id"))
        assertFalse(getCurrentReq.url.queryParameter("select")!!.contains("*"))
        assertEquals(SupabaseConfig.ANON_KEY, getCurrentReq.header("apikey"))
        assertEquals("Bearer ${SupabaseConfig.ANON_KEY}", getCurrentReq.header("Authorization"))
        assertNull("GET must not send Prefer: return=representation", getCurrentReq.header("Prefer"))

        val getFavsReq = capturedRequests[1]
        assertEquals(SupabaseSelect.FAVORITES, getFavsReq.url.queryParameter("select"))
        assertFalse(getFavsReq.url.queryParameter("select")!!.contains("*"))
        assertNull(getFavsReq.header("Prefer"))

        val getStarredReq = capturedRequests[2]
        assertEquals(SupabaseSelect.STARRED_FAVORITE, getStarredReq.url.queryParameter("select"))
        assertTrue(getStarredReq.url.queryParameter("select")!!.split(",").contains("id"))
        assertFalse(getStarredReq.url.queryParameter("select")!!.contains("*"))
        assertNull(getStarredReq.header("Prefer"))

        // All 5 mutations returning 204 No Content
        nextStatusCode = 204
        nextJson = ""
        fakeApi.updateCurrentLocation(body = UpdateCurrentLocation("https://maps.google.com/?q=2", "Work")).ensureSuccessful()
        fakeApi.addFavorite(InsertFavorite("Gym", "https://maps.google.com/?q=3")).ensureSuccessful()
        fakeApi.updateFavorite("eq.10", UpdateFavorite(name = "Home 2")).ensureSuccessful()
        fakeApi.unstarAll(body = UpdateStarred(false)).ensureSuccessful()
        fakeApi.deleteFavorite("eq.10").ensureSuccessful()

        for (i in 3..7) {
            assertEquals("Mutation request $i must send Prefer: return=minimal", "return=minimal", capturedRequests[i].header("Prefer"))
            assertEquals(SupabaseConfig.ANON_KEY, capturedRequests[i].header("apikey"))
            assertEquals("Bearer ${SupabaseConfig.ANON_KEY}", capturedRequests[i].header("Authorization"))
        }

        // Mutation returning 200 OK with empty body
        nextStatusCode = 200
        nextJson = ""
        fakeApi.updateCurrentLocation(body = UpdateCurrentLocation("https://maps.google.com/?q=4", "Cafe")).ensureSuccessful()

        // Mutation returning 500 error must throw HttpException AND close errorBody
        nextStatusCode = 500
        nextJson = """{"message":"internal error"}"""
        var caughtHttpException: HttpException? = null
        try {
            fakeApi.deleteFavorite("eq.999").ensureSuccessful()
        } catch (e: HttpException) {
            caughtHttpException = e
        }
        assertNotNull("Non-2xx mutation must throw HttpException via ensureSuccessful()", caughtHttpException)
        assertEquals(500, caughtHttpException!!.code())

        // Every single ResponseBody created (GETs, 204 mutations, 200 mutation, 500 error) must be closed
        assertEquals(10, trackedBodies.size)
        trackedBodies.forEachIndexed { index, body ->
            assertTrue("TrackingResponseBody #$index must be closed to prevent OkHttp leaks", body.isClosed)
        }
    }

    // ==================== 4. Favorites Cache Lifecycle, Coalescing & Invalidation ====================

    @Test
    fun favoritesCache_handlesTtlExpiryInvalidationAndCarActivityReuse() = runTest(testDispatcher) {
        var now = 1_000L
        val cache = FavoritesCache(ttlMs = 10_000L, clock = { now })

        val favList = listOf(
            FavoriteLocation(id = 1L, name = "Home", url = "https://maps.google.com/?q=home", isStarred = true),
            FavoriteLocation(id = 2L, name = "Work", url = "https://maps.google.com/?q=work", isStarred = false)
        )
        val fakeApi = RecordingApiService(
            getFavoritesHandler = { favList },
            getStarredHandler = { favList.filter { it.isStarred } }
        )

        val activity = TestableCarActivity().apply {
            coroutineScope = CoroutineScope(testDispatcher)
            networkObserver = NoOpNetworkObserver()
            favoritesCache = cache
            api = fakeApi
        }

        // First popup load fetches once and caches both favorites + derived starred entry
        activity.showFavoritesPopup()
        advanceUntilIdle()
        assertEquals(1, fakeApi.favoritesCalls.get())
        assertEquals(0, fakeApi.starredCalls.get())

        // Second popup load within TTL hits cache
        now = 5_000L
        activity.showFavoritesPopup()
        advanceUntilIdle()
        assertEquals(1, fakeApi.favoritesCalls.get())

        // openStarredFavorite within TTL reuses derived starred entry with zero extra calls
        activity.openStarredFavorite()
        advanceUntilIdle()
        assertEquals(0, fakeApi.starredCalls.get())
        assertEquals(listOf("https://maps.google.com/?q=home"), activity.openedUrls)

        // Advance past TTL -> refreshes both endpoints
        now = 11_000L
        activity.showFavoritesPopup()
        advanceUntilIdle()
        assertEquals(2, fakeApi.favoritesCalls.get())

        // Mutations invalidate cache immediately
        cache.addFavorite(fakeApi, InsertFavorite("New", "https://maps.google.com/?q=new"))
        assertNull(cache.getCachedFavoritesOrNull())
        assertNull(cache.getCachedStarredOrNull())

        cache.putFavorites(favList)
        cache.updateFavorite(fakeApi, 1L, UpdateFavorite(name = "Home Updated"))
        assertNull(cache.getCachedFavoritesOrNull())

        cache.putFavorites(favList)
        cache.toggleStar(fakeApi, favList[1])
        assertEquals(1, fakeApi.unstarAllCalls.get())
        assertNull(cache.getCachedFavoritesOrNull())

        cache.putFavorites(favList)
        cache.deleteFavorite(fakeApi, 2L)
        assertNull(cache.getCachedFavoritesOrNull())

        // After invalidation, openStarredFavorite hits remote source again
        activity.openStarredFavorite()
        advanceUntilIdle()
        assertEquals(1, fakeApi.starredCalls.get())
    }

    @Test
    fun favoritesCache_coalescesConcurrentFetchesAndDiscardsStaleResultAfterInvalidate() = runTest {
        // Part A: Concurrent fetches without invalidation coalesce into a single remote call
        val coalesceGate = CompletableDeferred<List<FavoriteLocation>>()
        val coalesceCount = AtomicInteger(0)
        val cache = FavoritesCache(ttlMs = 60_000L, clock = { 100L })

        val d1 = async {
            cache.getFavorites {
                coalesceCount.incrementAndGet()
                coalesceGate.await()
            }
        }
        val d2 = async {
            cache.getFavorites {
                coalesceCount.incrementAndGet()
                coalesceGate.await()
            }
        }

        testScheduler.runCurrent()
        val freshList = listOf(FavoriteLocation(id = 1L, name = "Fresh", url = "https://maps.google.com/?q=fresh"))
        coalesceGate.complete(freshList)

        val coalescedResults = awaitAll(d1, d2)
        assertEquals("Concurrent fetches must coalesce to one remote call", 1, coalesceCount.get())
        assertEquals(freshList, coalescedResults[0])
        assertEquals(freshList, coalescedResults[1])
        assertEquals(freshList, cache.getCachedFavoritesOrNull())

        // Part B: Invalidate during an in-flight fetch discards the stale result from cache
        cache.invalidate()
        val staleGate = CompletableDeferred<List<FavoriteLocation>>()
        val staleFetch = async {
            cache.getFavorites {
                staleGate.await()
            }
        }

        testScheduler.runCurrent()
        cache.invalidate()
        val staleList = listOf(FavoriteLocation(id = 2L, name = "Stale", url = "https://maps.google.com/?q=stale"))
        staleGate.complete(staleList)

        assertEquals(staleList, staleFetch.await())
        assertNull("Result from invalidated generation must not be cached", cache.getCachedFavoritesOrNull())
    }

    // ==================== 5. Settings Mutation Guard & Local State Sync ====================

    @Test
    fun favoritesMutationGuardAndLocalSync_preventOverlapAndUpdateDeterministically() = runTest {
        val guard = FavoritesMutationGuard()
        val gate = CompletableDeferred<Unit>()
        val executed = AtomicInteger(0)

        val firstJob = launch {
            guard.runExclusive {
                executed.incrementAndGet()
                gate.await()
            }
        }
        testScheduler.runCurrent()
        assertTrue(guard.isMutating())

        val secondResult = guard.runExclusive {
            executed.incrementAndGet()
            "should-not-run"
        }
        assertNull("Overlapping mutation must be rejected", secondResult)
        assertEquals(1, executed.get())

        gate.complete(Unit)
        firstJob.join()
        assertFalse(guard.isMutating())

        // Exception must also release guard cleanly
        try {
            guard.runExclusive<Unit> {
                throw IllegalStateException("boom")
            }
        } catch (_: IllegalStateException) {
            // expected
        }
        assertFalse("Guard must release after exception", guard.isMutating())

        // Local state sync checks
        val initial = listOf(
            FavoriteLocation(id = 1L, name = "Home", url = "https://maps.google.com/?q=1", isStarred = true, createdAt = "2026-01-01"),
            FavoriteLocation(id = 2L, name = "Work", url = "https://maps.google.com/?q=2", isStarred = false, createdAt = "2026-01-02"),
            FavoriteLocation(id = 3L, name = "Cafe", url = "https://maps.google.com/?q=3", isStarred = false, createdAt = "2026-01-03")
        )

        val updated = FavoritesLocalSync.applyUpdate(initial, 2L, "Office", "https://maps.google.com/?q=22")
        assertEquals("Office", updated.first { it.id == 2L }.name)
        assertEquals("https://maps.google.com/?q=22", updated.first { it.id == 2L }.url)

        val toggled = FavoritesLocalSync.applyToggleStar(updated, targetId = 3L, newIsStarred = true)
        assertEquals("Newly starred item must move to top", 3L, toggled.first().id)
        assertTrue(toggled.first { it.id == 3L }.isStarred)
        assertFalse("Previously starred item must be unstarred", toggled.first { it.id == 1L }.isStarred)

        val deleted = FavoritesLocalSync.applyDelete(toggled, id = 1L)
        assertEquals(2, deleted.size)
        assertFalse(deleted.any { it.id == 1L })
    }

    // ==================== 6. Concurrent Bounded AppLogger ====================

    @Test
    fun appLogger_isThreadSafeBoundedAndRetainsNewestEntriesInOrder() {
        val writerCount = 10
        val writesPerThread = 50
        val executor = Executors.newFixedThreadPool(writerCount + 2)
        val latch = CountDownLatch(writerCount + 2)
        val failures = CopyOnWriteArrayList<Throwable>()

        try {
            repeat(writerCount) { threadIdx ->
                executor.submit {
                    try {
                        repeat(writesPerThread) { i ->
                            AppLogger.log("thread-$threadIdx-msg-$i")
                        }
                    } catch (t: Throwable) {
                        failures.add(t)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            repeat(2) {
                executor.submit {
                    try {
                        repeat(100) {
                            AppLogger.getLogs()
                        }
                    } catch (t: Throwable) {
                        failures.add(t)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }

        assertTrue("Concurrent logging must not throw: $failures", failures.isEmpty())
        assertEquals("AppLogger must stay bounded at MAX_ENTRIES", AppLogger.MAX_ENTRIES, AppLogger.entryCount())

        // Sequential ring-buffer order verification
        AppLogger.clear()
        assertEquals(0, AppLogger.entryCount())
        assertEquals("", AppLogger.getLogs())

        for (i in 1..250) {
            AppLogger.log("seq-#$i")
        }

        val snapshot = AppLogger.getEntriesSnapshot()
        assertEquals(AppLogger.MAX_ENTRIES, snapshot.size)
        assertTrue("Oldest retained entry must be #51, got: ${snapshot.first()}", snapshot.first().endsWith("] seq-#51"))
        assertTrue("Newest retained entry must be #250, got: ${snapshot.last()}", snapshot.last().endsWith("] seq-#250"))

        AppLogger.clear()
        assertEquals(0, AppLogger.entryCount())
        assertEquals("", AppLogger.getLogs())
    }
}
