package com.skul9x.locateshare

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.skul9x.locateshare.bus.Bus40OverlayHost
import com.skul9x.locateshare.bus.Bus40OverlayLauncher
import com.skul9x.locateshare.bus.Bus40OverlayPreferences
import com.skul9x.locateshare.bus.Bus40OverlayService
import com.skul9x.locateshare.bus.BusStation
import com.skul9x.locateshare.network.ApiService
import com.skul9x.locateshare.network.AppLogger
import com.skul9x.locateshare.network.RetrofitClient
import com.skul9x.locateshare.network.UpdateCurrentLocation
import com.skul9x.locateshare.network.ensureSuccessful
import com.skul9x.locateshare.util.LocationParser
import com.skul9x.locateshare.util.MapsUrlHelper
import com.skul9x.locateshare.util.UrlValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

open class PhoneActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnBack: MaterialButton
    private lateinit var tilMapsUrl: TextInputLayout
    private lateinit var etMapsUrl: TextInputEditText
    private lateinit var etPlaceName: TextInputEditText
    private lateinit var btnSendToCar: MaterialButton
    private lateinit var btnBus40Phone: MaterialButton

    private var _api: ApiService? = null
    internal var api: ApiService
        get() = _api ?: RetrofitClient.getApiService().also { _api = it }
        set(value) {
            _api = value
        }

    internal var redirectResolver: suspend (String) -> String = {
        LocationParser.resolveRedirectUrlToName(it)
    }
    internal var coroutineScopeOverride: CoroutineScope? = null
    private val scope: CoroutineScope
        get() = coroutineScopeOverride ?: lifecycleScope

    internal val isSubmitting = AtomicBoolean(false)
    internal var lastValidationError: String? = null
    internal var lastSubmissionSucceeded: Boolean? = null

    internal var bus40OverlayHostOverride: Bus40OverlayHost? = null
    internal var bus40PreferencesOverride: Bus40OverlayPreferences? = null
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
        setContentView(R.layout.activity_phone)

        val rootPhoneScroll = findViewById<NestedScrollView>(R.id.rootPhoneScroll)
        applyEdgeToEdgeInsets(rootPhoneScroll)

        statusText = findViewById(R.id.statusText)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        progressBar = findViewById(R.id.progressBar)
        btnBack = findViewById(R.id.btnBack)
        tilMapsUrl = findViewById(R.id.tilMapsUrl)
        etMapsUrl = findViewById(R.id.etMapsUrl)
        etPlaceName = findViewById(R.id.etPlaceName)
        btnSendToCar = findViewById(R.id.btnSendToCar)
        btnBus40Phone = findViewById(R.id.btnBus40Phone)

        val btnOpenSettingsPhone = findViewById<ImageButton>(R.id.btnOpenSettingsPhone)
        val btnPasteClipboard = findViewById<MaterialButton>(R.id.btnPasteClipboard)

        btnBack.setOnClickListener { finish() }
        btnOpenSettingsPhone.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnPasteClipboard.setOnClickListener { pasteFromClipboard() }
        tilMapsUrl.setEndIconOnClickListener { pasteFromClipboard() }

        btnSendToCar.setOnClickListener {
            submitManualInput(
                rawUrlText = etMapsUrl.text?.toString(),
                rawPlaceName = etPlaceName.text?.toString()
            )
        }

        btnBus40Phone.setOnClickListener {
            onBus40ButtonClicked()
        }

        updateBus40ButtonLabel(Bus40OverlayService.runningState.value, Bus40OverlayService.activeStationState.value)
        observeBus40OverlayState()

        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    internal fun onBus40ButtonClicked() {
        if (isOverlayRunningProvider()) {
            bus40OverlayLauncher.launchOrUpdate(null)
        } else {
            val stationId = getBus40Preferences()?.getSelectedStation()?.stationId
                ?: BusStation.DEFAULT.stationId
            bus40OverlayLauncher.launchOrUpdate(stationId)
        }
    }

    internal fun handleOverlayPermissionResult(granted: Boolean) {
        bus40OverlayLauncher.onOverlayPermissionResult(granted)
    }

    internal fun submitManualInput(rawUrlText: String?, rawPlaceName: String?): Boolean {
        return when (val result = MapsUrlHelper.parseAndValidate(rawUrlText, rawPlaceName)) {
            is UrlValidationResult.Invalid -> {
                lastValidationError = result.errorMessage
                if (::tilMapsUrl.isInitialized) {
                    tilMapsUrl.error = result.errorMessage
                }
                showError(result.errorMessage)
                false
            }
            is UrlValidationResult.Valid -> {
                lastValidationError = null
                if (::tilMapsUrl.isInitialized) {
                    tilMapsUrl.error = null
                }
                submitLocation(result.url, result.suggestedName)
            }
        }
    }

    internal fun submitLocation(url: String, initialName: String): Boolean {
        if (!isSubmitting.compareAndSet(false, true)) {
            return false
        }

        setLoadingState(
            title = "Đang xử lý địa điểm...",
            detail = url
        )

        scope.launch {
            try {
                var resolvedName = initialName.trim()
                if (MapsUrlHelper.needsRedirectResolution(url, resolvedName)) {
                    setLoadingState(
                        title = "Đang giải mã URL...",
                        detail = "Đang lấy tên địa điểm từ link rút gọn"
                    )
                    try {
                        resolvedName = redirectResolver(url).trim()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLogger.log("Failed to resolve redirect: ${e.message}")
                    }
                    if (resolvedName.isNotEmpty() && ::etPlaceName.isInitialized &&
                        etPlaceName.text.isNullOrBlank()
                    ) {
                        etPlaceName.setText(resolvedName)
                    }
                }

                setLoadingState(
                    title = "Đang gửi địa điểm...",
                    detail = if (resolvedName.isNotEmpty()) resolvedName else url
                )

                api.updateCurrentLocation(
                    body = UpdateCurrentLocation(url = url, name = resolvedName)
                ).ensureSuccessful()

                AppLogger.log("Gửi thành công: $url")
                lastSubmissionSucceeded = true
                showSuccess(if (resolvedName.isNotEmpty()) resolvedName else url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = "Lỗi kết nối: ${e.message}"
                AppLogger.log(msg)
                lastSubmissionSucceeded = false
                showError(msg)
            } finally {
                isSubmitting.set(false)
                if (::progressBar.isInitialized) {
                    progressBar.visibility = View.GONE
                }
                if (::btnSendToCar.isInitialized) {
                    btnSendToCar.isEnabled = true
                }
            }
        }
        return true
    }

    private fun handleIntent(intent: Intent?) {
        if (intent != null && Intent.ACTION_SEND == intent.action && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (sharedText == null) {
                showError("Không tìm thấy nội dung chia sẻ")
                return
            }

            when (val result = MapsUrlHelper.parseAndValidate(sharedText)) {
                is UrlValidationResult.Invalid -> {
                    showError("Không tìm thấy link Google Maps hợp lệ")
                }
                is UrlValidationResult.Valid -> {
                    if (::etMapsUrl.isInitialized) {
                        etMapsUrl.setText(result.url)
                    }
                    if (::etPlaceName.isInitialized && result.suggestedName.isNotEmpty()) {
                        etPlaceName.setText(result.suggestedName)
                    }
                    if (::tilMapsUrl.isInitialized) {
                        tilMapsUrl.error = null
                    }
                    submitLocation(result.url, result.suggestedName)
                }
            }
        } else {
            showReadyState()
        }
    }

    private fun pasteFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val raw = clipboard?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(this)
            ?.toString()

        if (raw.isNullOrBlank()) {
            showToastSafe("Clipboard đang trống", Toast.LENGTH_SHORT)
            return
        }

        val parsed = MapsUrlHelper.normalizeClipboardText(raw)
        if (parsed != null) {
            if (::etMapsUrl.isInitialized) {
                etMapsUrl.setText(parsed.url)
            }
            if (::tilMapsUrl.isInitialized) {
                tilMapsUrl.error = null
            }
            if (::etPlaceName.isInitialized &&
                parsed.suggestedName.isNotEmpty() &&
                etPlaceName.text.isNullOrBlank()
            ) {
                etPlaceName.setText(parsed.suggestedName)
            }
            if (::statusText.isInitialized) {
                statusText.text = "Đã dán link sẵn sàng gửi"
                statusText.setTextColor(colorSafe(R.color.amoled_text_primary))
            }
            if (::tvStatusDetail.isInitialized) {
                tvStatusDetail.text = if (parsed.suggestedName.isNotEmpty()) {
                    parsed.suggestedName
                } else {
                    parsed.url
                }
            }
        } else {
            if (::etMapsUrl.isInitialized) {
                etMapsUrl.setText(raw.trim())
            }
            if (::tilMapsUrl.isInitialized) {
                tilMapsUrl.error = "Clipboard không chứa link http/https hợp lệ"
            }
        }
    }

    private fun observeBus40OverlayState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    Bus40OverlayService.runningState.collect { running ->
                        updateBus40ButtonLabel(running, Bus40OverlayService.activeStationState.value)
                    }
                }
                launch {
                    Bus40OverlayService.activeStationState.collect { station ->
                        updateBus40ButtonLabel(Bus40OverlayService.runningState.value, station)
                    }
                }
            }
        }
    }

    private fun updateBus40ButtonLabel(running: Boolean, station: BusStation) {
        if (!::btnBus40Phone.isInitialized) return
        btnBus40Phone.text = if (running) {
            "${getString(R.string.phone_bus40_refresh)} (${station.shortLabel})"
        } else {
            getString(R.string.phone_bus40_launch)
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

    private fun showReadyState() {
        if (::statusText.isInitialized) {
            statusText.text = getString(R.string.phone_status_ready)
            statusText.setTextColor(colorSafe(R.color.amoled_text_primary))
        }
        if (::tvStatusDetail.isInitialized) {
            tvStatusDetail.text = getString(R.string.phone_status_detail_ready)
        }
        if (::progressBar.isInitialized) {
            progressBar.visibility = View.GONE
        }
        if (::btnBack.isInitialized) {
            btnBack.visibility = View.VISIBLE
        }
        if (::btnSendToCar.isInitialized) {
            btnSendToCar.isEnabled = true
        }
    }

    private fun setLoadingState(title: String, detail: String) {
        if (::statusText.isInitialized) {
            statusText.text = title
            statusText.setTextColor(colorSafe(R.color.amoled_text_primary))
        }
        if (::tvStatusDetail.isInitialized) {
            tvStatusDetail.text = detail
        }
        if (::progressBar.isInitialized) {
            progressBar.visibility = View.VISIBLE
        }
        if (::btnSendToCar.isInitialized) {
            btnSendToCar.isEnabled = false
        }
    }

    private fun showSuccess(detail: String) {
        if (::statusText.isInitialized) {
            statusText.text = "Đã gửi thành công!"
            statusText.setTextColor(colorSafe(R.color.status_success))
        }
        if (::tvStatusDetail.isInitialized) {
            tvStatusDetail.text = detail
        }
        if (::progressBar.isInitialized) {
            progressBar.visibility = View.GONE
        }
        if (::btnBack.isInitialized) {
            btnBack.visibility = View.VISIBLE
        }
        showToastSafe("Đã gửi đến xe!", Toast.LENGTH_LONG)
    }

    private fun showError(message: String) {
        if (::statusText.isInitialized) {
            statusText.text = message
            statusText.setTextColor(colorSafe(R.color.status_error))
        }
        if (::tvStatusDetail.isInitialized) {
            tvStatusDetail.text = "Kiểm tra lại link hoặc kết nối mạng rồi thử lại"
        }
        if (::progressBar.isInitialized) {
            progressBar.visibility = View.GONE
        }
        if (::btnBack.isInitialized) {
            btnBack.visibility = View.VISIBLE
        }
    }

    private fun colorSafe(colorRes: Int): Int {
        return try {
            ContextCompat.getColor(this, colorRes)
        } catch (_: Throwable) {
            0
        }
    }

    private fun showToastSafe(message: String, duration: Int) {
        try {
            Toast.makeText(this, message, duration)?.show()
        } catch (_: Throwable) {
        }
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
