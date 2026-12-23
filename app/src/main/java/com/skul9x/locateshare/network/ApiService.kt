package com.skul9x.locateshare.network

import com.google.gson.annotations.SerializedName
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

// ============ PostgREST Projections ============

object SupabaseSelect {
    const val CURRENT_LOCATION = "id,url,name,updated_at"
    const val FAVORITES = "id,name,url,is_starred,created_at"
    const val STARRED_FAVORITE = "id,url,name,is_starred"
}

// ============ Response Safety Helpers ============

/**
 * Ensures a Retrofit [Response] representing a minimal-return mutation succeeded.
 * Always closes any attached `errorBody` across both success and failure paths to avoid OkHttp leaks,
 * and throws [HttpException] for non-2xx responses (since Retrofit does not throw automatically for `Response<Unit>`).
 */
fun Response<Unit>.ensureSuccessful(): Response<Unit> {
    if (isSuccessful) {
        errorBody()?.close()
        return this
    }
    // Consume/close errorBody cleanly to prevent any connection/resource leak,
    // then throw Retrofit HttpException preserving HTTP status code.
    errorBody()?.use { /* safely closed */ }
    throw HttpException(this)
}

// ============ Data Classes ============

data class CurrentLocation(
    @SerializedName("id") val id: Int = 1,
    @SerializedName("url") val url: String = "",
    @SerializedName("name") val name: String = "",
    @SerializedName("updated_at") val updatedAt: String? = null
)

data class FavoriteLocation(
    @SerializedName("id") val id: Long = 0,
    @SerializedName("name") val name: String = "",
    @SerializedName("url") val url: String = "",
    @SerializedName("is_starred") val isStarred: Boolean = false,
    @SerializedName("created_at") val createdAt: String? = null
)

data class UpdateCurrentLocation(
    @SerializedName("url") val url: String,
    @SerializedName("name") val name: String
)

data class InsertFavorite(
    @SerializedName("name") val name: String,
    @SerializedName("url") val url: String,
    @SerializedName("is_starred") val isStarred: Boolean = false
)

data class UpdateFavorite(
    @SerializedName("name") val name: String? = null,
    @SerializedName("url") val url: String? = null,
    @SerializedName("is_starred") val isStarred: Boolean? = null
)

data class UpdateStarred(
    @SerializedName("is_starred") val isStarred: Boolean
)

// ============ API Interface ============

interface ApiService {

    // --- Current Location ---

    @GET("current_location")
    suspend fun getCurrentLocation(
        @Query("select") select: String = SupabaseSelect.CURRENT_LOCATION,
        @Query("id") id: String = "eq.1"
    ): List<CurrentLocation>

    @Headers("Prefer: return=minimal")
    @PATCH("current_location")
    suspend fun updateCurrentLocation(
        @Query("id") id: String = "eq.1",
        @Body body: UpdateCurrentLocation
    ): Response<Unit>

    // --- Favorite Locations ---

    @GET("favorite_locations")
    suspend fun getFavorites(
        @Query("select") select: String = SupabaseSelect.FAVORITES,
        @Query("order") order: String = "is_starred.desc,created_at.desc"
    ): List<FavoriteLocation>

    @GET("favorite_locations")
    suspend fun getStarredFavorite(
        @Query("select") select: String = SupabaseSelect.STARRED_FAVORITE,
        @Query("is_starred") isStarred: String = "eq.true",
        @Query("limit") limit: Int = 1
    ): List<FavoriteLocation>

    @Headers("Prefer: return=minimal")
    @POST("favorite_locations")
    suspend fun addFavorite(
        @Body body: InsertFavorite
    ): Response<Unit>

    @Headers("Prefer: return=minimal")
    @PATCH("favorite_locations")
    suspend fun updateFavorite(
        @Query("id") id: String,
        @Body body: UpdateFavorite
    ): Response<Unit>

    @Headers("Prefer: return=minimal")
    @PATCH("favorite_locations")
    suspend fun unstarAll(
        @Query("is_starred") isStarred: String = "eq.true",
        @Body body: UpdateStarred
    ): Response<Unit>

    @Headers("Prefer: return=minimal")
    @DELETE("favorite_locations")
    suspend fun deleteFavorite(
        @Query("id") id: String
    ): Response<Unit>
}

// ============ Retrofit Client ============

object RetrofitClient {

    const val CONNECT_TIMEOUT_SECONDS = 5L
    const val READ_TIMEOUT_SECONDS = 6L
    const val WRITE_TIMEOUT_SECONDS = 6L
    const val CALL_TIMEOUT_SECONDS = 10L

    private val gson = com.google.gson.GsonBuilder()
        .setLenient()
        .create()

    /**
     * Shared base OkHttpClient with bounded timeouts and no auth headers.
     * Derived clients (Supabase, LocationParser) share its ConnectionPool and Dispatcher
     * without leaking Supabase credentials to external hosts.
     */
    internal val baseOkHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }

    internal fun supabaseAuthInterceptor(): Interceptor = Interceptor { chain ->
        val original = chain.request()
        val builder = original.newBuilder()
            .header("apikey", SupabaseConfig.ANON_KEY)
            .header("Authorization", "Bearer ${SupabaseConfig.ANON_KEY}")
            .header("Accept", "application/json")
        if (original.body != null && original.header("Content-Type") == null) {
            builder.header("Content-Type", "application/json")
        }
        chain.proceed(builder.build())
    }

    internal val supabaseOkHttpClient: OkHttpClient by lazy {
        baseOkHttpClient.newBuilder()
            .addInterceptor(supabaseAuthInterceptor())
            .build()
    }

    internal fun buildRetrofit(
        client: OkHttpClient,
        baseUrl: String = SupabaseConfig.BASE_URL
    ): Retrofit {
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
    }

    private val retrofitInstance: Retrofit by lazy {
        buildRetrofit(supabaseOkHttpClient)
    }

    private val apiServiceInstance: ApiService by lazy {
        retrofitInstance.create(ApiService::class.java)
    }

    fun getClient(): Retrofit = retrofitInstance

    fun getApiService(): ApiService = apiServiceInstance
}

// ============ Logger ============

object AppLogger {
    const val MAX_ENTRIES = 200

    private val lock = Any()
    private val entries = ArrayDeque<String>(MAX_ENTRIES)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    fun log(message: String) {
        synchronized(lock) {
            val timestamp = timeFormat.format(Date())
            if (entries.size >= MAX_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast("[$timestamp] $message")
        }
    }

    fun getLogs(): String {
        synchronized(lock) {
            return if (entries.isEmpty()) {
                ""
            } else {
                entries.joinToString(separator = "\n\n", postfix = "\n\n")
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }

    internal fun entryCount(): Int = synchronized(lock) { entries.size }

    internal fun getEntriesSnapshot(): List<String> = synchronized(lock) { entries.toList() }
}
