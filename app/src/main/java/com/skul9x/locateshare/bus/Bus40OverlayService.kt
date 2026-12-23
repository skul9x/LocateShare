package com.skul9x.locateshare.bus

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.skul9x.locateshare.R
import com.skul9x.locateshare.network.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Pure-JVM presentation model derived from [BusUiState] for rendering [R.layout.view_floating_bus40].
 */
data class OverlayUiPresentation(
    val isLoadingVisible: Boolean,
    val isPrimaryVisible: Boolean,
    val primarySummary: String = "",
    val isPrimaryNear: Boolean = false,
    val primarySummaryColor: Int = Bus40OverlayService.COLOR_WHITE,
    val primaryMeta: String = "",
    val isNextVisible: Boolean = false,
    val nextText: String = "",
    val isStatusVisible: Boolean = false,
    val statusText: String = "",
    val isUpdatedVisible: Boolean = false,
    val updatedText: String = "",
    val station: BusStation = BusStation.DEFAULT,
    val titleText: String = BusStation.DEFAULT.overlayTitle,
    val notificationTitle: String = BusStation.DEFAULT.notificationTitle,
    val compactPillText: String = ""
)

/**
 * Foreground Service (`specialUse`) that hosts the persistent, draggable, collapsible
 * Bus 40 floating overlay optimized for OnePlus 13R (OxygenOS 15 / Android 15) and Car Mode.
 */
class Bus40OverlayService : LifecycleService() {

    private data class WindowBoundsInfo(
        val screenWidth: Int,
        val screenHeight: Int,
        val safeInsets: OverlaySafeInsets,
        val isLandscape: Boolean
    )

    companion object {
        const val ACTION_START = "com.skul9x.locateshare.bus.ACTION_START"
        const val ACTION_STOP = "com.skul9x.locateshare.bus.ACTION_STOP"
        const val ACTION_REFRESH = "com.skul9x.locateshare.bus.ACTION_REFRESH"
        const val ACTION_SWITCH_STATION = "com.skul9x.locateshare.bus.ACTION_SWITCH_STATION"
        const val EXTRA_STATION_ID = "com.skul9x.locateshare.bus.EXTRA_STATION_ID"
        const val NO_STATION_EXTRA = -1

        const val COLOR_AMBER: Int = 0xFFFFC107.toInt()
        const val COLOR_WHITE: Int = 0xFFFFFFFF.toInt()
        const val COLOR_CHIP_ACTIVE_TEXT: Int = 0xFF121212.toInt()
        const val COLOR_CHIP_INACTIVE_TEXT: Int = 0xFFCCCCCC.toInt()

        private const val NOTIFICATION_CHANNEL_ID = "bus40_overlay_channel"
        private const val NOTIFICATION_ID = 401816
        private const val OVERLAY_ESTIMATED_HEIGHT_DP = 172
        private const val SNAP_ANIMATION_DURATION_MS = 220L

        val isRunning = AtomicBoolean(false)

        private val _runningState = MutableStateFlow(false)
        val runningState: StateFlow<Boolean> = _runningState.asStateFlow()

        private val _activeStationState = MutableStateFlow(BusStation.DEFAULT)
        val activeStationState: StateFlow<BusStation> = _activeStationState.asStateFlow()

        val activeStation: BusStation
            get() = _activeStationState.value

        internal fun setRunningState(running: Boolean) {
            isRunning.set(running)
            _runningState.value = running
        }

        internal fun setActiveStationState(station: BusStation) {
            _activeStationState.value = station
        }

        fun createStartIntent(context: Context, stationId: Int? = null): Intent {
            return Intent(context, Bus40OverlayService::class.java).apply {
                action = ACTION_START
                if (stationId != null) {
                    putExtra(EXTRA_STATION_ID, BusStation.fromId(stationId).stationId)
                }
            }
        }

        fun createStopIntent(context: Context): Intent {
            return Intent(context, Bus40OverlayService::class.java).apply {
                action = ACTION_STOP
            }
        }

        fun createRefreshIntent(context: Context, stationId: Int? = null): Intent {
            return Intent(context, Bus40OverlayService::class.java).apply {
                action = ACTION_REFRESH
                if (stationId != null) {
                    putExtra(EXTRA_STATION_ID, BusStation.fromId(stationId).stationId)
                }
            }
        }

        fun createSwitchStationIntent(context: Context, stationId: Int): Intent {
            return Intent(context, Bus40OverlayService::class.java).apply {
                action = ACTION_SWITCH_STATION
                putExtra(EXTRA_STATION_ID, BusStation.fromId(stationId).stationId)
            }
        }

        fun extractStationIdExtra(intent: Intent?): Int? {
            if (intent == null || !intent.hasExtra(EXTRA_STATION_ID)) {
                return null
            }
            val value = intent.getIntExtra(EXTRA_STATION_ID, NO_STATION_EXTRA)
            return if (value == NO_STATION_EXTRA) null else value
        }

        /**
         * Pure-JVM station resolution helper honoring explicit extras with fallback to
         * the persisted station when omitted and to [BusStation.DEFAULT] when invalid.
         */
        fun resolveRequestedStation(
            rawStationId: Int?,
            persistedStation: BusStation
        ): BusStation {
            return if (rawStationId == null || rawStationId == NO_STATION_EXTRA) {
                persistedStation
            } else {
                BusStation.fromId(rawStationId)
            }
        }

        /**
         * Maps a [BusUiState] into a pure-JVM [OverlayUiPresentation] for deterministic rendering and testing.
         */
        fun toPresentation(state: BusUiState): OverlayUiPresentation {
            val station = state.station
            val titleText = station.overlayTitle
            val notificationTitle = station.notificationTitle

            return when (state) {
                is BusUiState.Loading -> OverlayUiPresentation(
                    isLoadingVisible = true,
                    isPrimaryVisible = false,
                    isNextVisible = false,
                    isStatusVisible = true,
                    statusText = if (station == BusStation.DEFAULT) {
                        "Đang tải dữ liệu Bus 40..."
                    } else {
                        "Đang tải dữ liệu Bus 40 • ${station.shortLabel}..."
                    },
                    isUpdatedVisible = false,
                    station = station,
                    titleText = titleText,
                    notificationTitle = notificationTitle,
                    compactPillText = "$ROUTE_40 • ..."
                )

                is BusUiState.Success -> {
                    val primary = state.primary
                    val isNear = primary.distanceMeters < 1000.0
                    val primaryEta = TimBusParser.formatEta(
                        etaSeconds = primary.etaSeconds,
                        distanceMeters = primary.distanceMeters,
                        speedKmh = primary.speedKmh
                    )
                    val compactEta = TimBusParser.formatCompactEta(
                        etaSeconds = primary.etaSeconds,
                        distanceMeters = primary.distanceMeters,
                        speedKmh = primary.speedKmh
                    )
                    val nextText = state.next?.let { next ->
                        val nextEta = TimBusParser.formatEta(
                            etaSeconds = next.etaSeconds,
                            distanceMeters = next.distanceMeters,
                            speedKmh = next.speedKmh
                        )
                        "Xe sau: ${TimBusParser.formatDistance(next.distanceMeters)} • $nextEta (${next.plate})"
                    }.orEmpty()

                    OverlayUiPresentation(
                        isLoadingVisible = false,
                        isPrimaryVisible = true,
                        primarySummary = "${TimBusParser.formatDistance(primary.distanceMeters)}  •  $primaryEta",
                        isPrimaryNear = isNear,
                        primarySummaryColor = if (isNear) COLOR_AMBER else COLOR_WHITE,
                        primaryMeta = "Biển số: ${primary.plate}  (${primary.route})",
                        isNextVisible = state.next != null,
                        nextText = nextText,
                        isStatusVisible = false,
                        isUpdatedVisible = true,
                        updatedText = "Cập nhật: ${state.updatedAtFormatted}",
                        station = station,
                        titleText = titleText,
                        notificationTitle = notificationTitle,
                        compactPillText = "$ROUTE_40 • $compactEta"
                    )
                }

                is BusUiState.Empty -> OverlayUiPresentation(
                    isLoadingVisible = false,
                    isPrimaryVisible = false,
                    isNextVisible = false,
                    isStatusVisible = true,
                    statusText = "Hiện chưa có xe tuyến 40 đang tới trạm ${station.stationId}",
                    isUpdatedVisible = true,
                    updatedText = "Cập nhật: ${state.updatedAtFormatted}",
                    station = station,
                    titleText = titleText,
                    notificationTitle = notificationTitle,
                    compactPillText = "$ROUTE_40 • Trống"
                )

                is BusUiState.OffServiceHours -> OverlayUiPresentation(
                    isLoadingVisible = false,
                    isPrimaryVisible = false,
                    isNextVisible = false,
                    isStatusVisible = true,
                    statusText = "Ngoài giờ hoạt động (21:30 - 05:00)",
                    isUpdatedVisible = true,
                    updatedText = "Cập nhật: ${state.updatedAtFormatted}",
                    station = station,
                    titleText = titleText,
                    notificationTitle = notificationTitle,
                    compactPillText = "$ROUTE_40 • Nghỉ"
                )

                is BusUiState.Error -> OverlayUiPresentation(
                    isLoadingVisible = false,
                    isPrimaryVisible = false,
                    isNextVisible = false,
                    isStatusVisible = true,
                    statusText = state.message,
                    isUpdatedVisible = true,
                    updatedText = "Cập nhật: ${state.updatedAtFormatted}",
                    station = station,
                    titleText = titleText,
                    notificationTitle = notificationTitle,
                    compactPillText = "$ROUTE_40 • Lỗi"
                )
            }
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var dragHelper: OverlayDragClampHelper
    private lateinit var preferences: Bus40OverlayPreferences
    private var controller: BusOverlayController? = null

    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var activeSnapAnimator: ValueAnimator? = null
    private var layoutChangeListener: View.OnLayoutChangeListener? = null
    private var isCollapsed: Boolean = false

    private val snapInterpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    private var llBusExpandedContainer: LinearLayout? = null
    private var tvBusTitle: TextView? = null
    private var pbBusLoading: ProgressBar? = null
    private var btnBusCollapse: ImageButton? = null
    private var llBusStationSwitcher: LinearLayout? = null
    private var btnStationBvK: TextView? = null
    private var btnStationAeon: TextView? = null
    private var llBusPrimary: LinearLayout? = null
    private var tvBusPrimarySummary: TextView? = null
    private var tvBusPrimaryMeta: TextView? = null
    private var tvBusNext: TextView? = null
    private var tvBusStatus: TextView? = null
    private var tvBusUpdated: TextView? = null
    private var llBusCompactPill: LinearLayout? = null
    private var ivBusPillIcon: ImageView? = null
    private var tvBusCompactPill: TextView? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        dragHelper = OverlayDragClampHelper(ViewConfiguration.get(this).scaledTouchSlop)
        preferences = Bus40OverlayPreferences.from(this)

        val initialStation = preferences.getSelectedStation()
        setActiveStationState(initialStation)

        controller = BusOverlayController(
            scope = lifecycleScope,
            client = TimBusClient(),
            stationId = initialStation.stationId
        )
        createNotificationChannel()

        lifecycleScope.launch {
            controller?.uiState?.collect { state ->
                renderUiState(state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val extraStationId = extractStationIdExtra(intent)
        val currentStation = controller?.activeStation ?: preferences.getSelectedStation()
        val targetStation = resolveRequestedStation(extraStationId, currentStation)
        if (extraStationId != null) {
            preferences.saveSelectedStation(targetStation)
            setActiveStationState(targetStation)
        }

        promoteToForeground(targetStation)

        if (!OverlayPermissionHelper.canDrawOverlays(this)) {
            AppLogger.log("Bus40OverlayService: Thiếu quyền hiển thị trên ứng dụng khác (SYSTEM_ALERT_WINDOW)")
            stopSelf()
            return START_NOT_STICKY
        }

        setRunningState(true)
        attachOverlayIfNeeded()

        when (intent?.action) {
            ACTION_SWITCH_STATION -> switchToStation(targetStation)
            ACTION_REFRESH -> {
                if (extraStationId != null && targetStation != controller?.activeStation) {
                    switchToStation(targetStation)
                } else {
                    controller?.refreshNow()
                }
            }
            else -> {
                if (extraStationId != null && targetStation != controller?.activeStation) {
                    switchToStation(targetStation)
                } else {
                    controller?.startPolling()
                }
            }
        }

        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val view = overlayView ?: return
        val params = layoutParams ?: return
        cancelSnapAnimation()

        val bounds = currentWindowBounds()
        if (!isCollapsed) {
            params.width = computeExpandedWidthPx(bounds)
        }

        val viewWidth = if (isCollapsed) {
            view.width.takeIf { it > 0 } ?: view.measuredWidth
        } else {
            params.width.takeIf { it > 0 } ?: computeExpandedWidthPx(bounds)
        }
        val viewHeight = view.height.takeIf { it > 0 }
            ?: view.measuredHeight.takeIf { it > 0 }
            ?: dpToPx(OVERLAY_ESTIMATED_HEIGHT_DP)

        val saved = preferences.getSavedPosition(bounds.isLandscape)
        val (targetX, targetY) = if (saved != null) {
            OverlayDragClampHelper.clampPosition(
                x = saved.first,
                y = saved.second,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                screenWidth = bounds.screenWidth,
                screenHeight = bounds.screenHeight,
                safeInsets = bounds.safeInsets
            )
        } else {
            OverlayDragClampHelper.clampPosition(
                x = params.x,
                y = params.y,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                screenWidth = bounds.screenWidth,
                screenHeight = bounds.screenHeight,
                safeInsets = bounds.safeInsets
            )
        }

        params.x = targetX
        params.y = targetY
        safeUpdateViewLayout(view, params)
        view.post {
            if (overlayView === view) {
                updateGestureExclusionRects(view)
            }
        }
    }

    override fun onDestroy() {
        cancelSnapAnimation()
        setRunningState(false)
        controller?.stop()
        controller = null
        overlayView?.let { view ->
            layoutChangeListener?.let { listener ->
                view.removeOnLayoutChangeListener(listener)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                view.systemGestureExclusionRects = emptyList()
            }
            try {
                windowManager.removeView(view)
            } catch (_: IllegalArgumentException) {
                // Ignore if already detached.
            }
        }
        layoutChangeListener = null
        overlayView = null
        layoutParams = null
        clearViewBindings()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                getString(R.string.bus_overlay_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(station: BusStation): Notification {
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            createStopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bus)
            .setContentTitle(station.notificationTitle)
            .setContentText(getString(R.string.bus_overlay_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                R.drawable.ic_close,
                getString(R.string.bus_overlay_notification_close),
                stopPendingIntent
            )
            .build()
    }

    private fun promoteToForeground(station: BusStation) {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(station),
            OverlayPermissionHelper.resolveForegroundServiceType(Build.VERSION.SDK_INT)
        )
    }

    private fun updateNotification(station: BusStation) {
        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
        notificationManager?.notify(NOTIFICATION_ID, buildNotification(station))
    }

    private fun switchToStation(station: BusStation) {
        preferences.saveSelectedStation(station)
        setActiveStationState(station)
        tvBusTitle?.text = station.overlayTitle
        updateStationSwitcherUi(station)
        updateNotification(station)
        controller?.switchStation(station)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlayIfNeeded() {
        if (overlayView != null) {
            return
        }

        val themedContext = ContextThemeWrapper(this, R.style.Theme_LocateShare)
        val rootView = LayoutInflater.from(themedContext).inflate(R.layout.view_floating_bus40, null)

        val bounds = currentWindowBounds()
        val expandedWidthPx = computeExpandedWidthPx(bounds)
        val estimatedHeightPx = dpToPx(OVERLAY_ESTIMATED_HEIGHT_DP)
        val edgeMarginPx = OverlayDragClampHelper.computeEdgeMarginPx(resources.displayMetrics.density)

        val (initialX, initialY) = preferences.resolveInitialPosition(
            isLandscape = bounds.isLandscape,
            viewWidth = expandedWidthPx,
            viewHeight = estimatedHeightPx,
            screenWidth = bounds.screenWidth,
            screenHeight = bounds.screenHeight,
            edgeMarginPx = edgeMarginPx,
            safeInsets = bounds.safeInsets
        )

        val params = WindowManager.LayoutParams(
            expandedWidthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            OverlayPermissionHelper.resolveOverlayWindowType(Build.VERSION.SDK_INT),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        llBusExpandedContainer = rootView.findViewById(R.id.llBusExpandedContainer)
        tvBusTitle = rootView.findViewById(R.id.tvBusTitle)
        pbBusLoading = rootView.findViewById(R.id.pbBusLoading)
        btnBusCollapse = rootView.findViewById(R.id.btnBusCollapse)
        llBusStationSwitcher = rootView.findViewById(R.id.llBusStationSwitcher)
        btnStationBvK = rootView.findViewById(R.id.btnStationBvK)
        btnStationAeon = rootView.findViewById(R.id.btnStationAeon)
        llBusPrimary = rootView.findViewById(R.id.llBusPrimary)
        tvBusPrimarySummary = rootView.findViewById(R.id.tvBusPrimarySummary)
        tvBusPrimaryMeta = rootView.findViewById(R.id.tvBusPrimaryMeta)
        tvBusNext = rootView.findViewById(R.id.tvBusNext)
        tvBusStatus = rootView.findViewById(R.id.tvBusStatus)
        tvBusUpdated = rootView.findViewById(R.id.tvBusUpdated)
        llBusCompactPill = rootView.findViewById(R.id.llBusCompactPill)
        ivBusPillIcon = rootView.findViewById(R.id.ivBusPillIcon)
        tvBusCompactPill = rootView.findViewById(R.id.tvBusCompactPill)

        btnBusCollapse?.setOnClickListener {
            setCollapsed(true)
        }
        llBusCompactPill?.setOnClickListener {
            setCollapsed(false)
        }
        btnStationBvK?.setOnClickListener {
            switchToStation(BusStation.BV_K)
        }
        btnStationAeon?.setOnClickListener {
            switchToStation(BusStation.AEON_MALL)
        }
        rootView.findViewById<ImageButton>(R.id.btnBusRefresh).setOnClickListener {
            controller?.refreshNow()
        }
        rootView.findViewById<ImageButton>(R.id.btnBusClose).setOnClickListener {
            stopSelf()
        }

        val dragTouchListener = createDragTouchListener(rootView, params)
        rootView.setOnTouchListener(dragTouchListener)
        llBusCompactPill?.setOnTouchListener(dragTouchListener)

        val listener = View.OnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            updateGestureExclusionRects(v)
        }
        layoutChangeListener = listener
        rootView.addOnLayoutChangeListener(listener)

        overlayView = rootView
        layoutParams = params
        windowManager.addView(rootView, params)
        controller?.uiState?.value?.let(::renderUiState)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createDragTouchListener(
        rootView: View,
        params: WindowManager.LayoutParams
    ): View.OnTouchListener {
        return View.OnTouchListener { touchedView, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelSnapAnimation()
                    dragHelper.onDown(params.x, params.y, event.rawX, event.rawY)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val bounds = currentWindowBounds()
                    val viewW = currentOverlayWidth(rootView, bounds)
                    val viewH = currentOverlayHeight(rootView)
                    val move = dragHelper.onMove(
                        rawTouchX = event.rawX,
                        rawTouchY = event.rawY,
                        viewWidth = viewW,
                        viewHeight = viewH,
                        screenWidth = bounds.screenWidth,
                        screenHeight = bounds.screenHeight,
                        safeInsets = bounds.safeInsets
                    )
                    if (move.isDragging) {
                        params.x = move.x
                        params.y = move.y
                        safeUpdateViewLayout(rootView, params)
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragHelper.onUp()) {
                        touchedView.performClick()
                    } else {
                        val bounds = currentWindowBounds()
                        val viewW = currentOverlayWidth(rootView, bounds)
                        val viewH = currentOverlayHeight(rootView)
                        val edgeMarginPx = OverlayDragClampHelper.computeEdgeMarginPx(
                            resources.displayMetrics.density
                        )
                        val (snapX, snapY) = OverlayDragClampHelper.snapToNearestEdge(
                            x = params.x,
                            y = params.y,
                            viewWidth = viewW,
                            viewHeight = viewH,
                            screenWidth = bounds.screenWidth,
                            screenHeight = bounds.screenHeight,
                            edgeMarginPx = edgeMarginPx,
                            safeInsets = bounds.safeInsets
                        )
                        preferences.savePosition(bounds.isLandscape, snapX, snapY)
                        animateSnapTo(rootView, params, snapX, snapY)
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun setCollapsed(collapsed: Boolean) {
        val view = overlayView ?: return
        val params = layoutParams ?: return
        cancelSnapAnimation()
        isCollapsed = collapsed

        val bounds = currentWindowBounds()
        llBusExpandedContainer?.visibility = if (collapsed) View.GONE else View.VISIBLE
        llBusCompactPill?.visibility = if (collapsed) View.VISIBLE else View.GONE
        view.setBackgroundResource(if (collapsed) 0 else R.drawable.bg_floating_bus_card)
        params.width = if (collapsed) {
            WindowManager.LayoutParams.WRAP_CONTENT
        } else {
            computeExpandedWidthPx(bounds)
        }

        safeUpdateViewLayout(view, params)
        view.post {
            if (overlayView === view) {
                reclampAndSnapAfterResize(view, params)
                updateGestureExclusionRects(view)
            }
        }
    }

    private fun reclampAndSnapAfterResize(view: View, params: WindowManager.LayoutParams) {
        val bounds = currentWindowBounds()
        val viewW = currentOverlayWidth(view, bounds)
        val viewH = currentOverlayHeight(view)
        val edgeMarginPx = OverlayDragClampHelper.computeEdgeMarginPx(resources.displayMetrics.density)
        val (snapX, snapY) = OverlayDragClampHelper.snapToNearestEdge(
            x = params.x,
            y = params.y,
            viewWidth = viewW,
            viewHeight = viewH,
            screenWidth = bounds.screenWidth,
            screenHeight = bounds.screenHeight,
            edgeMarginPx = edgeMarginPx,
            safeInsets = bounds.safeInsets
        )
        preferences.savePosition(bounds.isLandscape, snapX, snapY)
        params.x = snapX
        params.y = snapY
        safeUpdateViewLayout(view, params)
    }

    private fun animateSnapTo(
        view: View,
        params: WindowManager.LayoutParams,
        targetX: Int,
        targetY: Int
    ) {
        cancelSnapAnimation()
        val startX = params.x
        val startY = params.y
        if (startX == targetX && startY == targetY) {
            return
        }

        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SNAP_ANIMATION_DURATION_MS
            interpolator = snapInterpolator
            addUpdateListener { valueAnimator ->
                val fraction = valueAnimator.animatedValue as Float
                params.x = (startX + (targetX - startX) * fraction).roundToInt()
                params.y = (startY + (targetY - startY) * fraction).roundToInt()
                safeUpdateViewLayout(view, params)
            }
        }
        activeSnapAnimator = animator
        animator.start()
    }

    private fun cancelSnapAnimation() {
        activeSnapAnimator?.cancel()
        activeSnapAnimator = null
    }

    private fun updateGestureExclusionRects(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rect = OverlayDragClampHelper.computeGestureExclusionRect(
                viewWidth = view.width,
                viewHeight = view.height,
                density = resources.displayMetrics.density
            )
            view.systemGestureExclusionRects = rect?.let {
                listOf(Rect(it.left, it.top, it.right, it.bottom))
            } ?: emptyList()
        }
    }

    private fun updateStationSwitcherUi(activeStation: BusStation) {
        val isBvK = activeStation == BusStation.BV_K
        btnStationBvK?.apply {
            setBackgroundResource(
                if (isBvK) R.drawable.bg_station_chip_active else R.drawable.bg_station_chip_inactive
            )
            setTextColor(if (isBvK) COLOR_CHIP_ACTIVE_TEXT else COLOR_CHIP_INACTIVE_TEXT)
            isSelected = isBvK
        }
        btnStationAeon?.apply {
            setBackgroundResource(
                if (!isBvK) R.drawable.bg_station_chip_active else R.drawable.bg_station_chip_inactive
            )
            setTextColor(if (!isBvK) COLOR_CHIP_ACTIVE_TEXT else COLOR_CHIP_INACTIVE_TEXT)
            isSelected = !isBvK
        }
    }

    private fun renderUiState(state: BusUiState) {
        if (overlayView == null) return
        val presentation = toPresentation(state)

        tvBusTitle?.text = presentation.titleText
        updateStationSwitcherUi(presentation.station)

        pbBusLoading?.visibility = if (presentation.isLoadingVisible) View.VISIBLE else View.GONE
        llBusPrimary?.visibility = if (presentation.isPrimaryVisible) View.VISIBLE else View.GONE
        tvBusPrimarySummary?.text = presentation.primarySummary
        tvBusPrimarySummary?.setTextColor(presentation.primarySummaryColor)
        tvBusPrimaryMeta?.text = presentation.primaryMeta

        tvBusNext?.visibility = if (presentation.isNextVisible) View.VISIBLE else View.GONE
        tvBusNext?.text = presentation.nextText

        tvBusStatus?.visibility = if (presentation.isStatusVisible) View.VISIBLE else View.GONE
        tvBusStatus?.text = presentation.statusText

        tvBusUpdated?.visibility = if (presentation.isUpdatedVisible) View.VISIBLE else View.GONE
        tvBusUpdated?.text = presentation.updatedText

        tvBusCompactPill?.text = presentation.compactPillText
        tvBusCompactPill?.setTextColor(if (presentation.isPrimaryNear) COLOR_AMBER else COLOR_WHITE)
        llBusCompactPill?.setBackgroundResource(
            if (presentation.isPrimaryNear) {
                R.drawable.bg_floating_bus_pill_near
            } else {
                R.drawable.bg_floating_bus_pill
            }
        )
    }

    private fun currentWindowBounds(): WindowBoundsInfo {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bounds = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            WindowBoundsInfo(
                screenWidth = bounds.width(),
                screenHeight = bounds.height(),
                safeInsets = OverlaySafeInsets(
                    left = insets.left,
                    top = insets.top,
                    right = insets.right,
                    bottom = insets.bottom
                ),
                isLandscape = bounds.width() > bounds.height()
            )
        } else {
            val metrics = resources.displayMetrics
            val statusBarHeight = resources.getIdentifier("status_bar_height", "dimen", "android")
                .takeIf { it > 0 }
                ?.let { resources.getDimensionPixelSize(it) }
                ?: 0
            WindowBoundsInfo(
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
                safeInsets = OverlaySafeInsets(top = statusBarHeight),
                isLandscape = metrics.widthPixels > metrics.heightPixels
            )
        }
    }

    private fun computeExpandedWidthPx(bounds: WindowBoundsInfo): Int {
        return OverlayDragClampHelper.computeResponsiveWidthPx(
            screenWidthPx = bounds.screenWidth,
            screenHeightPx = bounds.screenHeight,
            density = resources.displayMetrics.density,
            safeInsets = bounds.safeInsets,
            isLandscape = bounds.isLandscape
        )
    }

    private fun currentOverlayWidth(view: View, bounds: WindowBoundsInfo): Int {
        return view.width.takeIf { it > 0 }
            ?: if (isCollapsed) view.measuredWidth else computeExpandedWidthPx(bounds)
    }

    private fun currentOverlayHeight(view: View): Int {
        return view.height.takeIf { it > 0 }
            ?: view.measuredHeight.takeIf { it > 0 }
            ?: if (isCollapsed) dpToPx(46) else dpToPx(OVERLAY_ESTIMATED_HEIGHT_DP)
    }

    private fun safeUpdateViewLayout(view: View, params: WindowManager.LayoutParams) {
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: IllegalArgumentException) {
            // View may already be detached during teardown.
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).roundToInt()
    }

    private fun clearViewBindings() {
        llBusExpandedContainer = null
        tvBusTitle = null
        pbBusLoading = null
        btnBusCollapse = null
        llBusStationSwitcher = null
        btnStationBvK = null
        btnStationAeon = null
        llBusPrimary = null
        tvBusPrimarySummary = null
        tvBusPrimaryMeta = null
        tvBusNext = null
        tvBusStatus = null
        tvBusUpdated = null
        llBusCompactPill = null
        ivBusPillIcon = null
        tvBusCompactPill = null
    }
}
