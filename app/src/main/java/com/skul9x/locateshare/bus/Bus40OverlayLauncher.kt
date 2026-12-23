package com.skul9x.locateshare.bus

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.ContextCompat
import com.skul9x.locateshare.network.AppLogger

/**
 * Host abstraction enabling pure-JVM testing of [Bus40OverlayLauncher] across
 * `CarActivity`, `MainActivity`, and `PhoneActivity`.
 */
interface Bus40OverlayHost {
    fun canDrawOverlays(): Boolean
    fun isOverlayRunning(): Boolean
    fun needsNotificationPermission(): Boolean = OverlayPermissionHelper.needsNotificationPermission()
    fun hasNotificationPermission(): Boolean
    fun requestNotificationPermission()
    fun openOverlayPermissionSettings()
    fun startOverlayService(stationId: Int?)
    fun refreshOverlayService(stationId: Int?)
    fun switchOverlayStation(stationId: Int)
    fun showToast(message: String, longDuration: Boolean = false)
    fun logError(message: String)
}

/**
 * Shared coordinator for verifying `SYSTEM_ALERT_WINDOW`, requesting non-blocking
 * Android 13+ `POST_NOTIFICATIONS`, re-checking overlay permission on settings return
 * (Android 11+ safe), dispatching refresh/station-switch when already running, and
 * safely starting [Bus40OverlayService] with Android 15 exception protection.
 */
class Bus40OverlayLauncher(
    private val host: Bus40OverlayHost
) {
    var pendingLaunchAfterPermission: Boolean = false
    var pendingStationId: Int? = null

    fun launchOrUpdate(requestedStationId: Int? = null) {
        val normalizedStationId = requestedStationId?.let { BusStation.fromId(it).stationId }

        if (host.isOverlayRunning()) {
            if (normalizedStationId != null) {
                val station = BusStation.fromId(normalizedStationId)
                try {
                    host.switchOverlayStation(normalizedStationId)
                    host.showToast("Đã chuyển Bus 40 sang ${station.displayName}", false)
                } catch (e: Exception) {
                    host.logError("Bus40Overlay switch failed: ${e.message}")
                    host.showToast("Không thể chuyển trạm Bus 40: ${e.message}", false)
                }
            } else {
                try {
                    host.refreshOverlayService(null)
                    host.showToast("Cửa sổ Bus 40 đang mở — đã làm mới", false)
                } catch (e: Exception) {
                    host.logError("Bus40Overlay refresh failed: ${e.message}")
                }
            }
            return
        }

        if (host.canDrawOverlays()) {
            pendingLaunchAfterPermission = false
            pendingStationId = null
            requestNotificationsNonBlocking()
            startOverlaySafely(normalizedStationId)
        } else {
            pendingLaunchAfterPermission = true
            pendingStationId = normalizedStationId
            host.showToast(
                "Vui lòng bật quyền 'Hiển thị trên ứng dụng khác' cho LocateShare",
                true
            )
            try {
                host.openOverlayPermissionSettings()
            } catch (e: Exception) {
                pendingLaunchAfterPermission = false
                pendingStationId = null
                host.logError("Overlay settings launch failed: ${e.message}")
                host.showToast("Không thể mở cài đặt quyền cửa sổ nổi", false)
            }
        }
    }

    fun onOverlayPermissionResult(granted: Boolean) {
        if (!pendingLaunchAfterPermission) return
        val stationToStart = pendingStationId
        pendingLaunchAfterPermission = false
        pendingStationId = null

        if (granted) {
            requestNotificationsNonBlocking()
            startOverlaySafely(stationToStart)
        } else {
            host.showToast("Chưa cấp quyền hiển thị cửa sổ nổi", false)
        }
    }

    /**
     * Always re-checks [Bus40OverlayHost.canDrawOverlays] on settings return because
     * Android 11+ may report `RESULT_CANCELED` even after the user enables overlay access.
     */
    fun onOverlayPermissionSettingsReturned() {
        onOverlayPermissionResult(host.canDrawOverlays())
    }

    private fun requestNotificationsNonBlocking() {
        if (host.needsNotificationPermission() && !host.hasNotificationPermission()) {
            try {
                host.requestNotificationPermission()
            } catch (_: Exception) {
                // Non-blocking: notification permission prompt failure must not block overlay.
            }
        }
    }

    private fun startOverlaySafely(stationId: Int?) {
        try {
            host.startOverlayService(stationId)
        } catch (e: Exception) {
            host.logError("Bus40Overlay start failed: ${e.message}")
            host.showToast("Không thể mở cửa sổ nổi: ${e.message}", false)
        }
    }

    companion object {
        fun createActivityHost(
            activity: ComponentActivity,
            overlaySettingsLauncher: ActivityResultLauncher<Intent>,
            notificationPermissionLauncher: ActivityResultLauncher<String>
        ): Bus40OverlayHost = AndroidBus40OverlayHost(
            activity = activity,
            overlaySettingsLauncher = overlaySettingsLauncher,
            notificationPermissionLauncher = notificationPermissionLauncher
        )
    }
}

/**
 * Reusable Android [ComponentActivity] host for [Bus40OverlayLauncher], ready for
 * `MainActivity` and `PhoneActivity` adoption in Phase 04.
 */
class AndroidBus40OverlayHost(
    private val activity: ComponentActivity,
    private val overlaySettingsLauncher: ActivityResultLauncher<Intent>,
    private val notificationPermissionLauncher: ActivityResultLauncher<String>
) : Bus40OverlayHost {

    override fun canDrawOverlays(): Boolean = OverlayPermissionHelper.canDrawOverlays(activity)

    override fun isOverlayRunning(): Boolean = Bus40OverlayService.isRunning.get()

    override fun hasNotificationPermission(): Boolean {
        return if (OverlayPermissionHelper.needsNotificationPermission()) {
            ContextCompat.checkSelfPermission(
                activity,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    override fun requestNotificationPermission() {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun openOverlayPermissionSettings() {
        overlaySettingsLauncher.launch(
            OverlayPermissionHelper.createOverlayPermissionIntent(activity.packageName)
        )
    }

    override fun startOverlayService(stationId: Int?) {
        ContextCompat.startForegroundService(
            activity,
            Bus40OverlayService.createStartIntent(activity, stationId)
        )
    }

    override fun refreshOverlayService(stationId: Int?) {
        activity.startService(Bus40OverlayService.createRefreshIntent(activity, stationId))
    }

    override fun switchOverlayStation(stationId: Int) {
        activity.startService(Bus40OverlayService.createSwitchStationIntent(activity, stationId))
    }

    override fun showToast(message: String, longDuration: Boolean) {
        try {
            val duration = if (longDuration) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            Toast.makeText(activity, message, duration)?.show()
        } catch (_: Throwable) {
        }
    }

    override fun logError(message: String) {
        AppLogger.log(message)
    }
}
