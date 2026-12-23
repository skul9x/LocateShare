package com.skul9x.locateshare

import android.Manifest
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.skul9x.locateshare.adapter.FavoriteCardAdapter
import com.skul9x.locateshare.bus.Bus40OverlayHost
import com.skul9x.locateshare.bus.Bus40OverlayLauncher
import com.skul9x.locateshare.bus.Bus40OverlayService
import com.skul9x.locateshare.bus.OverlayPermissionHelper
import com.skul9x.locateshare.network.ApiService
import com.skul9x.locateshare.network.AppLogger
import com.skul9x.locateshare.network.FavoriteLocation
import com.skul9x.locateshare.network.FavoritesCache
import com.skul9x.locateshare.network.RetrofitClient
import com.skul9x.locateshare.util.DoubleTapHandler
import com.skul9x.locateshare.util.INetworkConnectivityObserver
import com.skul9x.locateshare.util.NetworkConnectivityObserver
import com.skul9x.locateshare.util.NetworkUtils
import com.skul9x.locateshare.util.SupabaseConnectionGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

open class CarActivity : AppCompatActivity() {

    internal lateinit var tvLocation: TextView
    private lateinit var tvLocationName: TextView
    private lateinit var btnOpenMap: Button

    private var currentUrl: String = ""

    private var _api: ApiService? = null
    internal var favoritesCache: FavoritesCache = FavoritesCache.shared
    internal var api: ApiService
        get() = _api ?: RetrofitClient.getApiService().also { _api = it }
        set(value) {
            _api = value
            if (favoritesCache === FavoritesCache.shared) {
                favoritesCache = FavoritesCache()
            }
        }

    internal val connectionGuard = SupabaseConnectionGuard()
    private val fetchLock = Any()
    internal var currentLocationFetchJob: Job? = null
    internal var currentTimeProvider: () -> Long = { System.currentTimeMillis() }
    internal var networkObserver: INetworkConnectivityObserver = NetworkConnectivityObserver(this)
    internal var favoritesDoubleTapHandler: DoubleTapHandler? = null
    internal var currentFavoritesDialog: Dialog? = null
    internal var ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO
    internal var coroutineScope: kotlinx.coroutines.CoroutineScope? = null
    private val scope: kotlinx.coroutines.CoroutineScope
        get() = coroutineScope ?: lifecycleScope

    internal var overlayPermissionChecker: (Context) -> Boolean = {
        OverlayPermissionHelper.canDrawOverlays(it)
    }
    internal var notificationPermissionChecker: (Context) -> Boolean = { context ->
        if (OverlayPermissionHelper.needsNotificationPermission()) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    internal var isBus40OverlayRunning: () -> Boolean = {
        Bus40OverlayService.isRunning.get()
    }
    internal val bus40OverlayLauncher: Bus40OverlayLauncher by lazy {
        Bus40OverlayLauncher(createBus40OverlayHost())
    }
    internal var pendingBus40LaunchAfterPermission: Boolean
        get() = bus40OverlayLauncher.pendingLaunchAfterPermission
        set(value) {
            bus40OverlayLauncher.pendingLaunchAfterPermission = value
        }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        // ACTION_MANAGE_OVERLAY_PERMISSION may return RESULT_CANCELED even when granted;
        // always re-check Settings.canDrawOverlays via overlayPermissionChecker.
        handleOverlayPermissionResult(overlayPermissionChecker(this))
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Non-blocking: Bus 40 overlay starts regardless of notification permission outcome.
    }

    var hasAutoOpenedWifiOnFailure: Boolean
        get() = connectionGuard.hasAutoOpenedWifiOnFailure
        set(value) {
            connectionGuard.hasAutoOpenedWifiOnFailure = value
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_car)

        val rootLayout = findViewById<ConstraintLayout>(R.id.rootCarLayout)
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, insets ->
            val statusBarInsets = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                statusBarInsets.left,
                statusBarInsets.top,
                statusBarInsets.right,
                statusBarInsets.bottom
            )
            insets
        }

        tvLocation = findViewById(R.id.tvLocation)
        tvLocationName = findViewById(R.id.tvLocationName)
        btnOpenMap = findViewById(R.id.btnOpenMap)
        val btnBack = findViewById<Button>(R.id.btnBack)
        val btnReload = findViewById<Button>(R.id.btnReload)
        val btnFavorites = findViewById<Button>(R.id.btnFavorites)
        val btnSettings = findViewById<ImageButton>(R.id.btnSettings)
        val btnWifiSettings = findViewById<ImageButton>(R.id.btnWifiSettings)
        val btnBus40 = findViewById<ImageButton>(R.id.btnBus40)

        // Back
        btnBack.setOnClickListener { finish() }

        // Bus 40 Floating Tracker
        btnBus40?.setOnClickListener { onBus40ButtonClicked() }

        // Wi-Fi Settings
        btnWifiSettings.setOnClickListener { openWifiSettings() }

        // Settings
        btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        // Reload: Fetch current location from Supabase
        btnReload.setOnClickListener {
            fetchCurrentLocation(isManualReload = true)
        }

        // Open Map: Mở URL hiện tại trên bản đồ
        btnOpenMap.setOnClickListener {
            if (currentUrl.isNotEmpty()) {
                openMap(currentUrl)
            } else {
                Toast.makeText(this, "Chưa có địa điểm nào!", Toast.LENGTH_SHORT).show()
            }
        }

        // Favorites: Double-Tap Handler (Single tap -> Starred, Double tap -> Popup)
        val tapHandler = favoritesDoubleTapHandler ?: initFavoritesDoubleTapHandler()
        btnFavorites.setOnClickListener(tapHandler)

        // Auto-load current location khi vào
        fetchCurrentLocation(isManualReload = false)
    }

    internal fun initFavoritesDoubleTapHandler(
        scheduler: DoubleTapHandler.Scheduler = DoubleTapHandler.DefaultScheduler(),
        timeProvider: () -> Long = { System.currentTimeMillis() }
    ): DoubleTapHandler {
        val handler = DoubleTapHandler(
            timeoutMs = DoubleTapHandler.DEFAULT_TIMEOUT_MS,
            timeProvider = timeProvider,
            scheduler = scheduler,
            onSingleTap = { openStarredFavorite() },
            onDoubleTap = { showFavoritesPopup() }
        )
        favoritesDoubleTapHandler = handler
        return handler
    }

    override fun onResume() {
        super.onResume()
        handleResume()
    }

    internal fun handleResume() {
        val isFetchInFlight = synchronized(fetchLock) { currentLocationFetchJob?.isActive == true }
        if (isFetchInFlight) return

        // Refresh khi quay lại từ Settings (throttled to avoid redundant fetch after auto-dismiss)
        if (!connectionGuard.shouldThrottleFetch(currentTimeProvider())) {
            fetchCurrentLocation(isManualReload = false)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handleDestroy()
    }

    internal fun handleDestroy() {
        synchronized(fetchLock) {
            currentLocationFetchJob?.cancel()
            currentLocationFetchJob = null
        }
        networkObserver.stopListening()
        favoritesDoubleTapHandler?.cancelPending()
        currentFavoritesDialog?.dismiss()
        currentFavoritesDialog = null
    }

    internal fun onBus40ButtonClicked() {
        bus40OverlayLauncher.launchOrUpdate()
    }

    internal fun handleOverlayPermissionResult(granted: Boolean) {
        bus40OverlayLauncher.onOverlayPermissionResult(granted)
    }

    private fun createBus40OverlayHost(): Bus40OverlayHost = object : Bus40OverlayHost {
        override fun canDrawOverlays(): Boolean = overlayPermissionChecker(this@CarActivity)

        override fun isOverlayRunning(): Boolean = isBus40OverlayRunning()

        override fun hasNotificationPermission(): Boolean = notificationPermissionChecker(this@CarActivity)

        override fun requestNotificationPermission() {
            requestNotificationPermissionIfNeeded()
        }

        override fun openOverlayPermissionSettings() {
            launchOverlayPermissionSettings()
        }

        override fun startOverlayService(stationId: Int?) {
            if (stationId == null) {
                startBus40OverlayService()
            } else {
                ContextCompat.startForegroundService(
                    this@CarActivity,
                    Bus40OverlayService.createStartIntent(this@CarActivity, stationId)
                )
            }
        }

        override fun refreshOverlayService(stationId: Int?) {
            refreshRunningBus40Overlay()
        }

        override fun switchOverlayStation(stationId: Int) {
            switchRunningBus40Station(stationId)
        }

        override fun showToast(message: String, longDuration: Boolean) {
            showSafeToast(message, if (longDuration) Toast.LENGTH_LONG else Toast.LENGTH_SHORT)
        }

        override fun logError(message: String) {
            AppLogger.log(message)
        }
    }

    internal open fun requestNotificationPermissionIfNeeded() {
        if (OverlayPermissionHelper.needsNotificationPermission() && !notificationPermissionChecker(this)) {
            try {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: Exception) {
                // Non-blocking: notification permission prompt failure must not block overlay.
            }
        }
    }

    internal open fun launchOverlayPermissionSettings() {
        try {
            overlayPermissionLauncher.launch(
                OverlayPermissionHelper.createOverlayPermissionIntent(packageName)
            )
        } catch (e: Exception) {
            pendingBus40LaunchAfterPermission = false
            AppLogger.log("Overlay settings launch failed: ${e.message}")
            showSafeToast("Không thể mở cài đặt quyền cửa sổ nổi")
        }
    }

    internal open fun startBus40OverlayService() {
        try {
            ContextCompat.startForegroundService(this, Bus40OverlayService.createStartIntent(this))
        } catch (e: Exception) {
            AppLogger.log("Bus40Overlay start failed: ${e.message}")
            showSafeToast("Không thể mở cửa sổ nổi: ${e.message}")
        }
    }

    internal open fun refreshRunningBus40Overlay() {
        try {
            startService(Bus40OverlayService.createRefreshIntent(this))
        } catch (e: Exception) {
            AppLogger.log("Bus40Overlay refresh failed: ${e.message}")
        }
    }

    internal open fun switchRunningBus40Station(stationId: Int) {
        try {
            startService(Bus40OverlayService.createSwitchStationIntent(this, stationId))
        } catch (e: Exception) {
            AppLogger.log("Bus40Overlay switch failed: ${e.message}")
        }
    }

    private fun showSafeToast(message: String, duration: Int = Toast.LENGTH_SHORT) {
        try {
            Toast.makeText(this, message, duration)?.show()
        } catch (_: Throwable) {}
    }

    open fun fetchCurrentLocation(isManualReload: Boolean = false) {
        synchronized(fetchLock) {
            if (currentLocationFetchJob?.isActive == true) {
                return
            }
            currentLocationFetchJob = scope.launch {
                val thisJob = coroutineContext[Job]
                try {
                    val locations = api.getCurrentLocation()
                    connectionGuard.onFetchSuccess(currentTimeProvider())
                    if (locations.isNotEmpty()) {
                        val loc = locations[0]
                        if (loc.url.isNotEmpty()) {
                            currentUrl = loc.url
                            if (::tvLocation.isInitialized && ::tvLocationName.isInitialized) {
                                updateUI(loc.url, loc.name)
                            }
                        } else if (::tvLocation.isInitialized && ::tvLocationName.isInitialized) {
                            tvLocation.text = "Chưa có địa điểm nào"
                            tvLocationName.text = ""
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val action = connectionGuard.handleFetchError(e, isManualReload)
                    if (::tvLocation.isInitialized) {
                        action.locationMessage?.let { tvLocation.text = it }
                    }
                    showSafeToast(action.toastMessage)
                    if (action.shouldOpenWifi) {
                        openWifiSettings()
                    }
                } finally {
                    synchronized(fetchLock) {
                        if (currentLocationFetchJob === thisJob) {
                            currentLocationFetchJob = null
                        }
                    }
                }
            }
        }
    }

    private fun updateUI(url: String, name: String) {
        tvLocation.text = url
        val currentTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        tvLocationName.text = if (name.isNotEmpty()) {
            "📍 $name  •  🕒 $currentTime"
        } else {
            "🕒 Cập nhật: $currentTime"
        }
    }

    internal open fun openStarredFavorite() {
        scope.launch {
            try {
                val starred = favoritesCache.getStarredFavorite {
                    api.getStarredFavorite()
                }
                if (starred.isNotEmpty()) {
                    openMap(starred[0].url)
                } else {
                    showSafeToast(EMPTY_STARRED_TOAST, Toast.LENGTH_LONG)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showSafeToast("Lỗi: ${e.message}")
            }
        }
    }

    internal open fun showFavoritesPopup() {
        scope.launch {
            try {
                val favorites = favoritesCache.getFavorites {
                    api.getFavorites()
                }

                if (favorites.isEmpty()) {
                    showSafeToast("Chưa có địa điểm ưa thích!\nVào ⚙️ Settings để thêm", Toast.LENGTH_LONG)
                    return@launch
                }

                val dialog = createFavoritesDialog(favorites)
                currentFavoritesDialog = dialog
                dialog.show()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showSafeToast("Lỗi: ${e.message}")
            }
        }
    }

    internal fun configureDialogWindow(
        window: android.view.Window?,
        density: Float = resources?.displayMetrics?.density ?: 1f,
        widthPixels: Int = resources?.displayMetrics?.widthPixels ?: 800,
        sdkInt: Int = Build.VERSION.SDK_INT
    ) {
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(POPUP_DIM_AMOUNT)
            if (sdkInt >= Build.VERSION_CODES.S) {
                addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                attributes = attributes.apply { blurBehindRadius = POPUP_BLUR_BEHIND_RADIUS }
            }
            val calculatedWidth = calculatePopupWidth(widthPixels, density)
            setLayout(
                calculatedWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    internal open fun createFavoritesDialog(favorites: List<FavoriteLocation>): Dialog {
        val dialog = Dialog(this, R.style.Theme_LocateShare_FloatingDialog)
        dialog.setContentView(R.layout.dialog_favorites_card_popup)

        configureDialogWindow(dialog.window)

        val rvFavoritesPopup = dialog.findViewById<RecyclerView>(R.id.rvFavoritesPopup)
        val btnClosePopup = dialog.findViewById<ImageButton>(R.id.btnClosePopup)

        val adapter = FavoriteCardAdapter(
            items = favorites.toMutableList(),
            onItemClick = { fav ->
                dialog.dismiss()
                openMap(fav.url)
            },
            onOpenMapClick = { fav ->
                dialog.dismiss()
                openMap(fav.url)
            }
        )

        rvFavoritesPopup?.apply {
            layoutManager = LinearLayoutManager(this@CarActivity)
            this.adapter = adapter
        }

        btnClosePopup?.setOnClickListener {
            dialog.dismiss()
        }

        return dialog
    }

    internal open fun openMap(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            intent.setPackage("com.google.android.apps.maps")
            if (intent.resolveActivity(packageManager) != null) {
                startActivity(intent)
            } else {
                // Fallback to browser if Maps app not installed
                val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                startActivity(browserIntent)
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Không thể mở bản đồ", Toast.LENGTH_SHORT).show()
        }
    }

    internal fun openWifiSettings(): Boolean {
        val opened = NetworkUtils.openWifiSettings(this)
        if (opened) {
            networkObserver.startListening { onInternetRestored() }
        } else {
            try {
                Toast.makeText(this, "Không thể mở cài đặt Wi-Fi", Toast.LENGTH_SHORT)?.show()
            } catch (_: Throwable) {}
        }
        return opened
    }

    internal fun createBringToFrontIntent(): Intent {
        return Intent(this, CarActivity::class.java).apply {
            flags = BRING_TO_FRONT_FLAGS
        }
    }

    internal fun onInternetRestored() {
        fetchCurrentLocation(isManualReload = false)
        try {
            val bringToFrontIntent = createBringToFrontIntent()
            startActivity(bringToFrontIntent)
        } catch (e: Exception) {
            // Safe fallback for custom ROMs
        }
        try {
            Toast.makeText(this, "Đã kết nối Internet! Đang cập nhật vị trí...", Toast.LENGTH_SHORT)?.show()
        } catch (_: Throwable) {}
        networkObserver.stopListening()
    }

    companion object {
        const val BRING_TO_FRONT_FLAGS = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
        const val EMPTY_STARRED_TOAST = "Chưa có địa điểm mặc định ⭐\nChạm đúp để chọn từ danh sách"
        const val POPUP_DIM_AMOUNT = 0.85f
        const val POPUP_BLUR_BEHIND_RADIUS = 60
        const val POPUP_MAX_WIDTH_DP = 640

        fun calculatePopupWidth(widthPixels: Int, density: Float): Int {
            val maxWidthPx = (POPUP_MAX_WIDTH_DP * density).toInt()
            return (widthPixels * 0.85).toInt().coerceAtMost(maxWidthPx)
        }
    }
}
