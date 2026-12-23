package com.skul9x.locateshare

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.ChipGroup
import com.skul9x.locateshare.bus.Bus40OverlayHost
import com.skul9x.locateshare.bus.Bus40OverlayLauncher
import com.skul9x.locateshare.bus.Bus40OverlayPreferences
import com.skul9x.locateshare.bus.Bus40OverlayService
import com.skul9x.locateshare.bus.BusStation
import com.skul9x.locateshare.network.AppLogger
import kotlinx.coroutines.launch

open class MainActivity : AppCompatActivity() {

    enum class AutoLaunchMode(val prefValue: String) {
        NONE(MODE_NONE),
        PHONE(MODE_PHONE),
        CAR(MODE_CAR)
    }

    companion object {
        const val PREFS_NAME = "LocateSharePrefs"
        const val KEY_DEFAULT_MODE = "default_mode"
        const val MODE_NONE = "none"
        const val MODE_PHONE = "phone"
        const val MODE_CAR = "car"

        fun resolveAutoLaunchMode(raw: String?): AutoLaunchMode {
            return when (raw) {
                MODE_PHONE -> AutoLaunchMode.PHONE
                MODE_CAR -> AutoLaunchMode.CAR
                else -> AutoLaunchMode.NONE
            }
        }

        fun resolveLaunchStationArgument(
            selectedStation: BusStation,
            isOverlayRunning: Boolean,
            activeRunningStation: BusStation
        ): Int? {
            return when {
                !isOverlayRunning -> selectedStation.stationId
                selectedStation != activeRunningStation -> selectedStation.stationId
                else -> null
            }
        }
    }

    private lateinit var viewBus40StatusDot: View
    private lateinit var tvBus40StatusBadge: TextView
    private lateinit var tvBus40SelectedStation: TextView
    private lateinit var chipGroupBus40Station: ChipGroup
    private lateinit var btnLaunchBus40: MaterialButton

    private var isUpdatingStationChips = false

    internal var bus40OverlayHostOverride: Bus40OverlayHost? = null
    internal var bus40PreferencesOverride: Bus40OverlayPreferences? = null
    internal var selectedBusStation: BusStation = BusStation.DEFAULT
    internal var activeOverlayStationProvider: () -> BusStation = {
        Bus40OverlayService.activeStation
    }
    internal var isOverlayRunningProvider: () -> Boolean = {
        Bus40OverlayService.isRunning.get()
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        bus40OverlayLauncher.onOverlayPermissionSettingsReturned()
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Non-blocking: Bus 40 overlay starts regardless of notification permission outcome.
    }

    internal val bus40OverlayLauncher: Bus40OverlayLauncher by lazy {
        Bus40OverlayLauncher(
            bus40OverlayHostOverride ?: Bus40OverlayLauncher.createActivityHost(
                activity = this,
                overlaySettingsLauncher = overlayPermissionLauncher,
                notificationPermissionLauncher = notificationPermissionLauncher
            )
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val rootMainScroll = findViewById<NestedScrollView>(R.id.rootMainScroll)
        applyEdgeToEdgeInsets(rootMainScroll)

        viewBus40StatusDot = findViewById(R.id.viewBus40StatusDot)
        tvBus40StatusBadge = findViewById(R.id.tvBus40StatusBadge)
        tvBus40SelectedStation = findViewById(R.id.tvBus40SelectedStation)
        chipGroupBus40Station = findViewById(R.id.chipGroupBus40Station)
        btnLaunchBus40 = findViewById(R.id.btnLaunchBus40)

        val btnPhoneMode = findViewById<MaterialButton>(R.id.btnPhoneMode)
        val btnCarMode = findViewById<MaterialButton>(R.id.btnCarMode)
        val btnOpenSettings = findViewById<MaterialButton>(R.id.btnOpenSettings)
        val btnViewLogs = findViewById<MaterialButton>(R.id.btnViewLogs)
        val toggleDefaultMode = findViewById<MaterialButtonToggleGroup>(R.id.toggleDefaultMode)

        // Restore selected Bus 40 station and wire quick station chips
        selectedBusStation = resolveInitialStation()
        renderBus40Status(
            running = isOverlayRunningProvider(),
            activeStation = activeOverlayStationProvider()
        )

        chipGroupBus40Station.setOnCheckedStateChangeListener { _, checkedIds ->
            if (isUpdatingStationChips) return@setOnCheckedStateChangeListener
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val station = when (checkedId) {
                R.id.chipStationBvK -> BusStation.BV_K
                R.id.chipStationAeon -> BusStation.AEON_MALL
                else -> return@setOnCheckedStateChangeListener
            }
            onBus40StationSelected(station)
        }

        btnLaunchBus40.setOnClickListener {
            onBus40LaunchClicked()
        }

        // Preserve exact LocateSharePrefs / default_mode auto-launch contract
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val autoLaunchMode = resolveAutoLaunchMode(prefs.getString(KEY_DEFAULT_MODE, MODE_NONE))
        val checkedModeId = when (autoLaunchMode) {
            AutoLaunchMode.PHONE -> R.id.btnModePhone
            AutoLaunchMode.CAR -> R.id.btnModeCar
            AutoLaunchMode.NONE -> R.id.btnModeNone
        }
        toggleDefaultMode.check(checkedModeId)

        if (savedInstanceState == null) {
            when (autoLaunchMode) {
                AutoLaunchMode.PHONE -> startActivity(Intent(this, PhoneActivity::class.java))
                AutoLaunchMode.CAR -> startActivity(Intent(this, CarActivity::class.java))
                AutoLaunchMode.NONE -> Unit
            }
        }

        toggleDefaultMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.btnModePhone -> MODE_PHONE
                R.id.btnModeCar -> MODE_CAR
                else -> MODE_NONE
            }
            prefs.edit().putString(KEY_DEFAULT_MODE, mode).apply()
        }

        btnPhoneMode.setOnClickListener {
            startActivity(Intent(this, PhoneActivity::class.java))
        }

        btnCarMode.setOnClickListener {
            startActivity(Intent(this, CarActivity::class.java))
        }

        btnOpenSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnViewLogs.setOnClickListener {
            showLogsDialog()
        }

        observeBus40OverlayState()
    }

    override fun onResume() {
        super.onResume()
        selectedBusStation = resolveInitialStation()
        renderBus40Status(
            running = isOverlayRunningProvider(),
            activeStation = activeOverlayStationProvider()
        )
    }

    internal fun onBus40StationSelected(station: BusStation) {
        selectedBusStation = station
        getBus40Preferences()?.saveSelectedStation(station)
        val running = isOverlayRunningProvider()
        renderBus40Status(
            running = running,
            activeStation = if (running) station else activeOverlayStationProvider()
        )
        if (running) {
            bus40OverlayLauncher.launchOrUpdate(station.stationId)
        }
    }

    internal fun onBus40LaunchClicked() {
        val stationArg = resolveLaunchStationArgument(
            selectedStation = selectedBusStation,
            isOverlayRunning = isOverlayRunningProvider(),
            activeRunningStation = activeOverlayStationProvider()
        )
        bus40OverlayLauncher.launchOrUpdate(stationArg)
    }

    internal fun handleOverlayPermissionResult(granted: Boolean) {
        bus40OverlayLauncher.onOverlayPermissionResult(granted)
    }

    private fun resolveInitialStation(): BusStation {
        return if (isOverlayRunningProvider()) {
            activeOverlayStationProvider()
        } else {
            getBus40Preferences()?.getSelectedStation() ?: BusStation.DEFAULT
        }
    }

    private fun getBus40Preferences(): Bus40OverlayPreferences? {
        bus40PreferencesOverride?.let { return it }
        return try {
            Bus40OverlayPreferences.from(this)
        } catch (_: Throwable) {
            null
        }
    }

    private fun observeBus40OverlayState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    Bus40OverlayService.runningState.collect { running ->
                        renderBus40Status(
                            running = running,
                            activeStation = Bus40OverlayService.activeStationState.value
                        )
                    }
                }
                launch {
                    Bus40OverlayService.activeStationState.collect { activeStation ->
                        if (Bus40OverlayService.runningState.value) {
                            selectedBusStation = activeStation
                        }
                        renderBus40Status(
                            running = Bus40OverlayService.runningState.value,
                            activeStation = activeStation
                        )
                    }
                }
            }
        }
    }

    private fun renderBus40Status(running: Boolean, activeStation: BusStation) {
        if (!::tvBus40StatusBadge.isInitialized) return

        val displayedStation = if (running) activeStation else selectedBusStation
        tvBus40SelectedStation.text = "${displayedStation.displayName} — ${displayedStation.stationId}"

        if (running) {
            tvBus40StatusBadge.text = getString(R.string.main_bus40_status_running)
            tvBus40StatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_success))
            viewBus40StatusDot.setBackgroundResource(R.drawable.bg_status_dot_active)
            btnLaunchBus40.text = if (selectedBusStation != activeStation) {
                getString(R.string.main_bus40_switch_text)
            } else {
                getString(R.string.main_bus40_refresh_text)
            }
        } else {
            tvBus40StatusBadge.text = getString(R.string.main_bus40_status_off)
            tvBus40StatusBadge.setTextColor(ContextCompat.getColor(this, R.color.amoled_text_secondary))
            viewBus40StatusDot.setBackgroundResource(R.drawable.bg_status_dot_inactive)
            btnLaunchBus40.text = getString(R.string.main_bus40_launch_text)
        }

        val targetChipId = when (selectedBusStation) {
            BusStation.BV_K -> R.id.chipStationBvK
            BusStation.AEON_MALL -> R.id.chipStationAeon
        }
        if (chipGroupBus40Station.checkedChipId != targetChipId) {
            isUpdatingStationChips = true
            chipGroupBus40Station.check(targetChipId)
            isUpdatingStationChips = false
        }
    }

    private fun showLogsDialog() {
        val logs = AppLogger.getLogs()
        AlertDialog.Builder(this)
            .setTitle("Logs")
            .setMessage(if (logs.isNotEmpty()) logs else "Chưa có log nào.")
            .setPositiveButton("Copy") { _, _ ->
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("LocateShare Logs", logs)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this, "Đã copy log!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Đóng", null)
            .show()
    }

    private fun applyEdgeToEdgeInsets(scrollView: View) {
        val initialLeft = scrollView.paddingLeft
        val initialTop = scrollView.paddingTop
        val initialRight = scrollView.paddingRight
        val initialBottom = scrollView.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { view, insets ->
            val systemAndCutout = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(
                initialLeft + systemAndCutout.left,
                initialTop + systemAndCutout.top,
                initialRight + systemAndCutout.right,
                initialBottom + maxOf(systemAndCutout.bottom, ime.bottom)
            )
            insets
        }
        ViewCompat.requestApplyInsets(scrollView)
    }
}
