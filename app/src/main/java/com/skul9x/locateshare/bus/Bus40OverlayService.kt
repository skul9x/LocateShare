package com.skul9x.locateshare.bus

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.skul9x.locateshare.R
import com.skul9x.locateshare.network.AppLogger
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
    val updatedText: String = ""
)

/**
 * Foreground Service (`specialUse`) that hosts the persistent, draggable Bus 40 floating overlay
 * over navigation apps and drives UI updates from [BusOverlayController].
 */
class Bus40OverlayService : LifecycleService() {

    companion object {
        const val ACTION_START = "com.skul9x.locateshare.bus.ACTION_START"
        const val ACTION_STOP = "com.skul9x.locateshare.bus.ACTION_STOP"
        const val ACTION_REFRESH = "com.skul9x.locateshare.bus.ACTION_REFRESH"

        const val COLOR_AMBER: Int = 0xFFFFC107.toInt()
        const val COLOR_WHITE: Int = 0xFFFFFFFF.toInt()

        private const val NOTIFICATION_CHANNEL_ID = "bus40_overlay_channel"
        private const val NOTIFICATION_ID = 401816
        private const val OVERLAY_DEFAULT_WIDTH_DP = 260
        private const val OVERLAY_DEFAULT_MARGIN_DP = 16

        val isRunning = AtomicBoolean(false)

        fun createStartIntent(context: Context): Intent {
            return Intent(context, Bus40OverlayService::class.java).apply {
                action = ACTION_START
            }
        }

        fun createStopIntent(context: Context): Intent {
            return Intent(context, Bus40OverlayService::class.java).apply {
                action = ACTION_STOP
            }
        }

        fun createRefreshIntent(context: Context): Intent {
            return Intent(context, Bus40OverlayService::class.java).apply {
                action = ACTION_REFRESH
            }
        }

        /**
         * Maps a [BusUiState] into a pure-JVM [OverlayUiPresentation] for deterministic rendering and testing.
         */
        fun toPresentation(state: BusUiState): OverlayUiPresentation {
            return when (state) {
                is BusUiState.Loading -> OverlayUiPresentation(
                    isLoadingVisible = true,
                    isPrimaryVisible = false,
                    isNextVisible = false,
                    isStatusVisible = true,
                    statusText = "Đang tải dữ liệu Bus 40...",
                    isUpdatedVisible = false
                )

                is BusUiState.Success -> {
                    val primary = state.primary
                    val isNear = primary.distanceMeters < 1000.0
                    val primaryEta = TimBusParser.formatEta(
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
                        updatedText = "Cập nhật: ${state.updatedAtFormatted}"
                    )
                }

                is BusUiState.Empty -> OverlayUiPresentation(
                    isLoadingVisible = false,
                    isPrimaryVisible = false,
                    isNextVisible = false,
                    isStatusVisible = true,
                    statusText = "Hiện chưa có xe tuyến 40 đang tới trạm 1816",
                    isUpdatedVisible = true,
                    updatedText = "Cập nhật: ${state.updatedAtFormatted}"
                )

                is BusUiState.OffServiceHours -> OverlayUiPresentation(
                    isLoadingVisible = false,
                    isPrimaryVisible = false,
                    isNextVisible = false,
                    isStatusVisible = true,
                    statusText = "Ngoài giờ hoạt động (21:30 - 05:00)",
                    isUpdatedVisible = true,
                    updatedText = "Cập nhật: ${state.updatedAtFormatted}"
                )

                is BusUiState.Error -> OverlayUiPresentation(
                    isLoadingVisible = false,
                    isPrimaryVisible = false,
                    isNextVisible = false,
                    isStatusVisible = true,
                    statusText = state.message,
                    isUpdatedVisible = true,
                    updatedText = "Cập nhật: ${state.updatedAtFormatted}"
                )
            }
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var dragHelper: OverlayDragClampHelper
    private var controller: BusOverlayController? = null

    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var pbBusLoading: ProgressBar? = null
    private var llBusPrimary: LinearLayout? = null
    private var tvBusPrimarySummary: TextView? = null
    private var tvBusPrimaryMeta: TextView? = null
    private var tvBusNext: TextView? = null
    private var tvBusStatus: TextView? = null
    private var tvBusUpdated: TextView? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        dragHelper = OverlayDragClampHelper(ViewConfiguration.get(this).scaledTouchSlop)
        controller = BusOverlayController(
            scope = lifecycleScope,
            client = TimBusClient()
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

        promoteToForeground()

        if (!OverlayPermissionHelper.canDrawOverlays(this)) {
            AppLogger.log("Bus40OverlayService: Thiếu quyền hiển thị trên ứng dụng khác (SYSTEM_ALERT_WINDOW)")
            stopSelf()
            return START_NOT_STICKY
        }

        isRunning.set(true)
        attachOverlayIfNeeded()

        if (intent?.action == ACTION_REFRESH) {
            controller?.refreshNow()
        } else {
            controller?.startPolling()
        }

        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val view = overlayView ?: return
        val params = layoutParams ?: return
        val (screenWidth, screenHeight) = currentScreenBounds()
        val viewWidth = view.width.takeIf { it > 0 } ?: dpToPx(OVERLAY_DEFAULT_WIDTH_DP)
        val viewHeight = view.height.takeIf { it > 0 } ?: view.measuredHeight
        val (clampedX, clampedY) = OverlayDragClampHelper.clampPosition(
            x = params.x,
            y = params.y,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
        params.x = clampedX
        params.y = clampedY
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: IllegalArgumentException) {
            // View may already be detached during teardown.
        }
    }

    override fun onDestroy() {
        isRunning.set(false)
        controller?.stop()
        controller = null
        overlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: IllegalArgumentException) {
                // Ignore if already detached.
            }
        }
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

    private fun promoteToForeground() {
        val stopPendingIntent = PendingIntent.getService(
            this,
            0,
            createStopIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bus)
            .setContentTitle(getString(R.string.bus_overlay_notification_title))
            .setContentText(getString(R.string.bus_overlay_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                R.drawable.ic_close,
                getString(R.string.bus_overlay_notification_close),
                stopPendingIntent
            )
            .build()

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            OverlayPermissionHelper.resolveForegroundServiceType(Build.VERSION.SDK_INT)
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachOverlayIfNeeded() {
        if (overlayView != null) {
            return
        }

        val themedContext = ContextThemeWrapper(this, R.style.Theme_LocateShare)
        val rootView = LayoutInflater.from(themedContext).inflate(R.layout.view_floating_bus40, null)

        val (screenWidth, _) = currentScreenBounds()
        val (initialX, initialY) = OverlayDragClampHelper.defaultInitialPosition(
            screenWidth = screenWidth,
            overlayWidthPx = dpToPx(OVERLAY_DEFAULT_WIDTH_DP),
            marginPx = dpToPx(OVERLAY_DEFAULT_MARGIN_DP)
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            OverlayPermissionHelper.resolveOverlayWindowType(Build.VERSION.SDK_INT),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        pbBusLoading = rootView.findViewById(R.id.pbBusLoading)
        llBusPrimary = rootView.findViewById(R.id.llBusPrimary)
        tvBusPrimarySummary = rootView.findViewById(R.id.tvBusPrimarySummary)
        tvBusPrimaryMeta = rootView.findViewById(R.id.tvBusPrimaryMeta)
        tvBusNext = rootView.findViewById(R.id.tvBusNext)
        tvBusStatus = rootView.findViewById(R.id.tvBusStatus)
        tvBusUpdated = rootView.findViewById(R.id.tvBusUpdated)

        rootView.findViewById<ImageButton>(R.id.btnBusRefresh).setOnClickListener {
            controller?.refreshNow()
        }
        rootView.findViewById<ImageButton>(R.id.btnBusClose).setOnClickListener {
            stopSelf()
        }

        rootView.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragHelper.onDown(params.x, params.y, event.rawX, event.rawY)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val (boundsW, boundsH) = currentScreenBounds()
                    val viewW = view.width.takeIf { it > 0 } ?: dpToPx(OVERLAY_DEFAULT_WIDTH_DP)
                    val viewH = view.height.takeIf { it > 0 } ?: view.measuredHeight
                    val move = dragHelper.onMove(
                        rawTouchX = event.rawX,
                        rawTouchY = event.rawY,
                        viewWidth = viewW,
                        viewHeight = viewH,
                        screenWidth = boundsW,
                        screenHeight = boundsH
                    )
                    if (move.isDragging) {
                        params.x = move.x
                        params.y = move.y
                        try {
                            windowManager.updateViewLayout(view, params)
                        } catch (_: IllegalArgumentException) {
                            // Ignore if view was removed concurrently.
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragHelper.onUp()) {
                        view.performClick()
                    }
                    true
                }

                else -> false
            }
        }

        overlayView = rootView
        layoutParams = params
        windowManager.addView(rootView, params)
        controller?.uiState?.value?.let(::renderUiState)
    }

    private fun renderUiState(state: BusUiState) {
        if (overlayView == null) return
        val presentation = toPresentation(state)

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
    }

    private fun currentScreenBounds(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = resources.displayMetrics
            metrics.widthPixels to metrics.heightPixels
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).roundToInt()
    }

    private fun clearViewBindings() {
        pbBusLoading = null
        llBusPrimary = null
        tvBusPrimarySummary = null
        tvBusPrimaryMeta = null
        tvBusNext = null
        tvBusStatus = null
        tvBusUpdated = null
    }
}
