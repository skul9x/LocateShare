package com.skul9x.locateshare.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe, coroutine-friendly in-memory TTL cache for favorite locations.
 * Uses singleflight mutexes to coalesce concurrent refreshes and a generation counter
 * to prevent stale in-flight fetches from overwriting cache entries after invalidation.
 */
class FavoritesCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private data class CacheEntry<T>(
        val value: T,
        val cachedAtMs: Long
    )

    private val lock = Any()
    private val favoritesMutex = Mutex()
    private val starredMutex = Mutex()

    private var generation: Long = 0L
    private var favoritesEntry: CacheEntry<List<FavoriteLocation>>? = null
    private var starredEntry: CacheEntry<List<FavoriteLocation>>? = null

    private fun <T> isFresh(entry: CacheEntry<T>?, now: Long): Boolean {
        if (entry == null) return false
        val age = now - entry.cachedAtMs
        return age in 0 until ttlMs
    }

    fun getCachedFavoritesOrNull(): List<FavoriteLocation>? = synchronized(lock) {
        val now = clock()
        if (isFresh(favoritesEntry, now)) favoritesEntry?.value else null
    }

    fun getCachedStarredOrNull(): List<FavoriteLocation>? = synchronized(lock) {
        val now = clock()
        if (isFresh(favoritesEntry, now)) {
            favoritesEntry?.value?.filter { it.isStarred }?.take(1)
        } else if (isFresh(starredEntry, now)) {
            starredEntry?.value
        } else {
            null
        }
    }

    fun putFavorites(favorites: List<FavoriteLocation>) = synchronized(lock) {
        val now = clock()
        val snapshot = favorites.toList()
        favoritesEntry = CacheEntry(snapshot, now)
        starredEntry = CacheEntry(snapshot.filter { it.isStarred }.take(1), now)
    }

    fun invalidate() = synchronized(lock) {
        generation++
        favoritesEntry = null
        starredEntry = null
    }

    suspend fun getFavorites(
        forceRefresh: Boolean = false,
        fetcher: suspend () -> List<FavoriteLocation>
    ): List<FavoriteLocation> {
        if (!forceRefresh) {
            getCachedFavoritesOrNull()?.let { return it }
        }

        return favoritesMutex.withLock {
            if (!forceRefresh) {
                getCachedFavoritesOrNull()?.let { return@withLock it }
            }
            val startGen = synchronized(lock) { generation }
            val fetched = fetcher().toList()
            synchronized(lock) {
                if (generation == startGen) {
                    val now = clock()
                    favoritesEntry = CacheEntry(fetched, now)
                    starredEntry = CacheEntry(fetched.filter { it.isStarred }.take(1), now)
                }
            }
            fetched
        }
    }

    suspend fun getStarredFavorite(
        forceRefresh: Boolean = false,
        fetcher: suspend () -> List<FavoriteLocation>
    ): List<FavoriteLocation> {
        if (!forceRefresh) {
            getCachedStarredOrNull()?.let { return it }
        }

        return starredMutex.withLock {
            if (!forceRefresh) {
                getCachedStarredOrNull()?.let { return@withLock it }
            }
            val startGen = synchronized(lock) { generation }
            val fetched = fetcher().toList()
            synchronized(lock) {
                if (generation == startGen) {
                    starredEntry = CacheEntry(fetched, clock())
                }
            }
            fetched
        }
    }

    suspend fun addFavorite(api: ApiService, body: InsertFavorite) {
        try {
            api.addFavorite(body).ensureSuccessful()
        } finally {
            invalidate()
        }
    }

    suspend fun updateFavorite(api: ApiService, id: Long, body: UpdateFavorite) {
        try {
            api.updateFavorite(id = "eq.$id", body = body).ensureSuccessful()
        } finally {
            invalidate()
        }
    }

    suspend fun toggleStar(api: ApiService, item: FavoriteLocation) {
        try {
            if (!item.isStarred) {
                api.unstarAll(body = UpdateStarred(isStarred = false)).ensureSuccessful()
            }
            api.updateFavorite(
                id = "eq.${item.id}",
                body = UpdateFavorite(isStarred = !item.isStarred)
            ).ensureSuccessful()
        } finally {
            invalidate()
        }
    }

    suspend fun deleteFavorite(api: ApiService, id: Long) {
        try {
            api.deleteFavorite(id = "eq.$id").ensureSuccessful()
        } finally {
            invalidate()
        }
    }

    companion object {
        const val DEFAULT_TTL_MS = 60_000L
        val shared: FavoritesCache = FavoritesCache()
    }
}

/**
 * Prevents overlapping concurrent mutations triggered by rapid UI taps.
 */
internal class FavoritesMutationGuard {
    private val inFlight = AtomicBoolean(false)

    fun isMutating(): Boolean = inFlight.get()

    fun tryAcquire(): Boolean = inFlight.compareAndSet(false, true)

    fun release() {
        inFlight.set(false)
    }

    suspend fun <T> runExclusive(block: suspend () -> T): T? {
        if (!tryAcquire()) return null
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } finally {
            release()
        }
    }
}

/**
 * Pure deterministic local list synchronization helpers for SettingsActivity
 * to avoid redundant full-table reloads after confirmed server mutations.
 */
internal object FavoritesLocalSync {
    fun applyUpdate(
        current: List<FavoriteLocation>,
        id: Long,
        name: String,
        url: String
    ): List<FavoriteLocation> {
        return current.map { item ->
            if (item.id == id) item.copy(name = name, url = url) else item
        }
    }

    fun applyDelete(
        current: List<FavoriteLocation>,
        id: Long
    ): List<FavoriteLocation> {
        return current.filterNot { it.id == id }
    }

    fun applyToggleStar(
        current: List<FavoriteLocation>,
        targetId: Long,
        newIsStarred: Boolean
    ): List<FavoriteLocation> {
        val updated = current.map { item ->
            when {
                item.id == targetId -> item.copy(isStarred = newIsStarred)
                newIsStarred && item.isStarred -> item.copy(isStarred = false)
                else -> item
            }
        }
        return updated.sortedWith(
            compareByDescending<FavoriteLocation> { it.isStarred }
                .thenByDescending { it.createdAt ?: "" }
                .thenByDescending { it.id }
        )
    }
}
