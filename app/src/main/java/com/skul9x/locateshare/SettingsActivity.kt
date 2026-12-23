package com.skul9x.locateshare

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.skul9x.locateshare.adapter.FavoriteAdapter
import com.skul9x.locateshare.network.ApiService
import com.skul9x.locateshare.network.FavoriteLocation
import com.skul9x.locateshare.network.FavoritesCache
import com.skul9x.locateshare.network.FavoritesLocalSync
import com.skul9x.locateshare.network.FavoritesMutationGuard
import com.skul9x.locateshare.network.InsertFavorite
import com.skul9x.locateshare.network.RetrofitClient
import com.skul9x.locateshare.network.UpdateFavorite
import com.skul9x.locateshare.util.BatteryOptimizationHelper
import com.skul9x.locateshare.util.BatterySettingsLaunchResult
import com.skul9x.locateshare.util.FavoriteFormValidationResult
import com.skul9x.locateshare.util.FavoriteFormValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

open class SettingsActivity : AppCompatActivity() {

    private lateinit var tilFavName: TextInputLayout
    private lateinit var etFavName: TextInputEditText
    private lateinit var tilFavUrl: TextInputLayout
    private lateinit var etFavUrl: TextInputEditText
    private lateinit var btnPasteFavUrl: MaterialButton
    private lateinit var btnAddFavorite: MaterialButton
    private lateinit var pbFavoritesLoading: LinearProgressIndicator
    private lateinit var llEmptyFavorites: LinearLayout
    private lateinit var tvFavoritesCount: TextView
    private lateinit var rvFavorites: RecyclerView
    private lateinit var tvBatteryOptimizationStatus: TextView
    private lateinit var btnBatteryOptimization: MaterialButton
    private lateinit var adapter: FavoriteAdapter

    private var _api: ApiService? = null
    internal var api: ApiService
        get() = _api ?: RetrofitClient.getApiService().also { _api = it }
        set(value) {
            _api = value
        }

    internal var favoritesCache: FavoritesCache = FavoritesCache.shared
    internal val mutationGuard = FavoritesMutationGuard()
    internal var coroutineScopeOverride: CoroutineScope? = null
    private val scope: CoroutineScope
        get() = coroutineScopeOverride ?: lifecycleScope

    private var localFavorites: List<FavoriteLocation> = emptyList()
    private var isInitialLoading = false
    private var isMutatingUi = false

    internal var lastNameError: String? = null
    internal var lastUrlError: String? = null
    internal val currentFavoritesSnapshot: List<FavoriteLocation>
        get() = localFavorites

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setContentView(R.layout.activity_settings)

        val rootView = findViewById<View?>(R.id.rootSettingsPortrait)
            ?: findViewById<View?>(R.id.rootSettingsLandscape)
        if (rootView != null) {
            applyEdgeToEdgeInsets(rootView)
        }

        tilFavName = findViewById(R.id.tilFavName)
        etFavName = findViewById(R.id.etFavName)
        tilFavUrl = findViewById(R.id.tilFavUrl)
        etFavUrl = findViewById(R.id.etFavUrl)
        btnPasteFavUrl = findViewById(R.id.btnPasteFavUrl)
        btnAddFavorite = findViewById(R.id.btnAddFavorite)
        pbFavoritesLoading = findViewById(R.id.pbFavoritesLoading)
        llEmptyFavorites = findViewById(R.id.llEmptyFavorites)
        tvFavoritesCount = findViewById(R.id.tvFavoritesCount)
        rvFavorites = findViewById(R.id.rvFavorites)
        tvBatteryOptimizationStatus = findViewById(R.id.tvBatteryOptimizationStatus)
        btnBatteryOptimization = findViewById(R.id.btnBatteryOptimization)

        val btnBack = findViewById<MaterialButton>(R.id.btnBackSettings)
        btnBack.setOnClickListener { finish() }

        etFavName.doAfterTextChanged {
            if (tilFavName.error != null) tilFavName.error = null
        }
        etFavUrl.doAfterTextChanged {
            if (tilFavUrl.error != null) tilFavUrl.error = null
        }

        btnPasteFavUrl.setOnClickListener { pasteUrlFromClipboard() }
        tilFavUrl.setEndIconOnClickListener { pasteUrlFromClipboard() }

        btnBatteryOptimization.setOnClickListener { openBatterySettings() }

        // Setup RecyclerView
        adapter = FavoriteAdapter(
            onStarClick = { item -> toggleStar(item) },
            onEditClick = { item -> showEditDialog(item) },
            onDeleteClick = { item -> confirmDelete(item) }
        )
        rvFavorites.layoutManager = LinearLayoutManager(this)
        rvFavorites.isNestedScrollingEnabled = false
        rvFavorites.adapter = adapter

        // Add button
        btnAddFavorite.setOnClickListener {
            addFavorite(
                rawName = etFavName.text?.toString(),
                rawUrl = etFavUrl.text?.toString()
            )
        }

        updateBatteryStatusHint()
        updateUiState()

        // Load favorites
        loadFavorites()
    }

    override fun onResume() {
        super.onResume()
        updateBatteryStatusHint()
    }

    private fun applyEdgeToEdgeInsets(rootView: View) {
        val initialLeft = rootView.paddingLeft
        val initialTop = rootView.paddingTop
        val initialRight = rootView.paddingRight
        val initialBottom = rootView.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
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
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(rootView)
    }

    private fun updateUiState() {
        val busy = isInitialLoading || isMutatingUi
        if (::pbFavoritesLoading.isInitialized) {
            pbFavoritesLoading.visibility = if (busy) View.VISIBLE else View.GONE
        }
        val showEmpty = !isInitialLoading && localFavorites.isEmpty()
        if (::llEmptyFavorites.isInitialized) {
            llEmptyFavorites.visibility = if (showEmpty) View.VISIBLE else View.GONE
        }
        if (::rvFavorites.isInitialized) {
            rvFavorites.visibility = if (localFavorites.isEmpty()) View.GONE else View.VISIBLE
        }
        if (::tvFavoritesCount.isInitialized) {
            tvFavoritesCount.text = "${localFavorites.size}"
        }
        if (::btnAddFavorite.isInitialized) {
            btnAddFavorite.isEnabled = !isMutatingUi
        }
        if (::btnPasteFavUrl.isInitialized) {
            btnPasteFavUrl.isEnabled = !isMutatingUi
        }
        if (::adapter.isInitialized) {
            adapter.setActionsEnabled(!isMutatingUi)
        }
    }

    private fun applyLocalFavorites(updated: List<FavoriteLocation>) {
        localFavorites = updated
        if (::adapter.isInitialized) {
            adapter.updateList(updated)
        }
        updateUiState()
    }

    private fun updateBatteryStatusHint() {
        if (!::tvBatteryOptimizationStatus.isInitialized) return
        val isUnrestricted = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(this)
        tvBatteryOptimizationStatus.setText(
            if (isUnrestricted == true) {
                R.string.settings_battery_status_unrestricted
            } else {
                R.string.settings_battery_desc
            }
        )
    }

    private fun openBatterySettings() {
        val result = BatteryOptimizationHelper.openBatteryOptimizationSettings(this)
        if (result is BatterySettingsLaunchResult.Unavailable) {
            showToastSafe(getString(R.string.settings_battery_open_error), Toast.LENGTH_SHORT)
        }
    }

    private fun pasteUrlFromClipboard() {
        val raw = try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(this)
                ?.toString()
        } catch (_: Throwable) {
            null
        }

        if (raw.isNullOrBlank()) {
            showToastSafe("Clipboard đang trống", Toast.LENGTH_SHORT)
            return
        }

        val currentName = if (::etFavName.isInitialized) etFavName.text?.toString() else null
        val parsed = FavoriteFormValidator.normalizeClipboardForFavorite(raw, currentName)
        if (parsed != null) {
            if (::etFavUrl.isInitialized) {
                etFavUrl.setText(parsed.url)
                etFavUrl.setSelection(parsed.url.length)
            }
            if (::tilFavUrl.isInitialized) {
                tilFavUrl.error = null
            }
            lastUrlError = null
            if (::etFavName.isInitialized &&
                etFavName.text.isNullOrBlank() &&
                parsed.suggestedName.isNotBlank()
            ) {
                etFavName.setText(parsed.suggestedName)
                if (::tilFavName.isInitialized) {
                    tilFavName.error = null
                }
                lastNameError = null
            }
        } else {
            if (::etFavUrl.isInitialized) {
                etFavUrl.setText(raw.trim())
            }
            if (::tilFavUrl.isInitialized) {
                tilFavUrl.error = FavoriteFormValidator.ERROR_INVALID_URL
            }
            lastUrlError = FavoriteFormValidator.ERROR_INVALID_URL
        }
    }

    internal fun loadFavorites() {
        isInitialLoading = true
        updateUiState()

        scope.launch {
            try {
                val favorites = api.getFavorites()
                favoritesCache.putFavorites(favorites)
                applyLocalFavorites(favorites)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToastSafe("Lỗi tải danh sách: ${e.message}", Toast.LENGTH_SHORT)
            } finally {
                isInitialLoading = false
                updateUiState()
            }
        }
    }

    internal fun addFavorite(rawName: String?, rawUrl: String?): Boolean {
        val validation = FavoriteFormValidator.validate(rawName, rawUrl)
        if (validation is FavoriteFormValidationResult.Invalid) {
            lastNameError = validation.nameError
            lastUrlError = validation.urlError
            if (::tilFavName.isInitialized) {
                tilFavName.error = validation.nameError
            }
            if (::tilFavUrl.isInitialized) {
                tilFavUrl.error = validation.urlError
            }
            return false
        }

        val valid = validation as FavoriteFormValidationResult.Valid
        lastNameError = null
        lastUrlError = null
        if (::tilFavName.isInitialized) tilFavName.error = null
        if (::tilFavUrl.isInitialized) tilFavUrl.error = null

        if (!mutationGuard.tryAcquire()) return false

        isMutatingUi = true
        updateUiState()
        scope.launch {
            try {
                favoritesCache.addFavorite(api, InsertFavorite(name = valid.name, url = valid.url))
                if (::etFavName.isInitialized) etFavName.text?.clear()
                if (::etFavUrl.isInitialized) etFavUrl.text?.clear()
                showToastSafe("Đã thêm: ${valid.name}", Toast.LENGTH_SHORT)
                // Reload once so the new row receives its authoritative server-assigned id and created_at
                val favorites = api.getFavorites()
                favoritesCache.putFavorites(favorites)
                applyLocalFavorites(favorites)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToastSafe("Lỗi thêm: ${e.message}", Toast.LENGTH_SHORT)
            } finally {
                mutationGuard.release()
                isMutatingUi = false
                updateUiState()
            }
        }
        return true
    }

    internal fun toggleStar(item: FavoriteLocation): Boolean {
        if (!mutationGuard.tryAcquire()) return false

        val newStarState = !item.isStarred
        isMutatingUi = true
        updateUiState()
        scope.launch {
            try {
                favoritesCache.toggleStar(api, item)
                val updated = FavoritesLocalSync.applyToggleStar(localFavorites, item.id, newStarState)
                favoritesCache.putFavorites(updated)
                applyLocalFavorites(updated)
                val msg = if (newStarState) "⭐ ${item.name} là mặc định!" else "Đã bỏ sao"
                showToastSafe(msg, Toast.LENGTH_SHORT)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToastSafe("Lỗi: ${e.message}", Toast.LENGTH_SHORT)
            } finally {
                mutationGuard.release()
                isMutatingUi = false
                updateUiState()
            }
        }
        return true
    }

    private fun showEditDialog(item: FavoriteLocation) {
        if (mutationGuard.isMutating()) return

        val dialogView = layoutInflater.inflate(R.layout.dialog_edit_favorite, null)
        val tilEditName = dialogView.findViewById<TextInputLayout>(R.id.tilEditName)
        val etEditName = dialogView.findViewById<TextInputEditText>(R.id.etEditName)
        val tilEditUrl = dialogView.findViewById<TextInputLayout>(R.id.tilEditUrl)
        val etEditUrl = dialogView.findViewById<TextInputEditText>(R.id.etEditUrl)

        etEditName.setText(item.name)
        etEditUrl.setText(item.url)
        etEditName.doAfterTextChanged { if (tilEditName.error != null) tilEditName.error = null }
        etEditUrl.doAfterTextChanged { if (tilEditUrl.error != null) tilEditUrl.error = null }

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogView)
            .setPositiveButton("Lưu", null)
            .setNegativeButton("Hủy", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val validation = FavoriteFormValidator.validate(
                    etEditName.text?.toString(),
                    etEditUrl.text?.toString()
                )
                when (validation) {
                    is FavoriteFormValidationResult.Invalid -> {
                        tilEditName.error = validation.nameError
                        tilEditUrl.error = validation.urlError
                    }
                    is FavoriteFormValidationResult.Valid -> {
                        dialog.dismiss()
                        updateFavorite(item.id, validation.name, validation.url)
                    }
                }
            }
        }

        dialog.show()
    }

    internal fun updateFavorite(id: Long, rawName: String?, rawUrl: String?): Boolean {
        val validation = FavoriteFormValidator.validate(rawName, rawUrl)
        if (validation is FavoriteFormValidationResult.Invalid) {
            lastNameError = validation.nameError
            lastUrlError = validation.urlError
            return false
        }

        val valid = validation as FavoriteFormValidationResult.Valid
        lastNameError = null
        lastUrlError = null

        if (!mutationGuard.tryAcquire()) return false

        isMutatingUi = true
        updateUiState()
        scope.launch {
            try {
                favoritesCache.updateFavorite(
                    api,
                    id,
                    UpdateFavorite(name = valid.name, url = valid.url)
                )
                val updated = FavoritesLocalSync.applyUpdate(localFavorites, id, valid.name, valid.url)
                favoritesCache.putFavorites(updated)
                applyLocalFavorites(updated)
                showToastSafe("Đã cập nhật!", Toast.LENGTH_SHORT)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToastSafe("Lỗi: ${e.message}", Toast.LENGTH_SHORT)
            } finally {
                mutationGuard.release()
                isMutatingUi = false
                updateUiState()
            }
        }
        return true
    }

    private fun confirmDelete(item: FavoriteLocation) {
        if (mutationGuard.isMutating()) return

        MaterialAlertDialogBuilder(this)
            .setTitle("Xóa địa điểm")
            .setMessage("Bạn có chắc muốn xóa \"${item.name}\"?")
            .setPositiveButton("Xóa") { _, _ -> deleteFavorite(item) }
            .setNegativeButton("Hủy", null)
            .show()
    }

    internal fun deleteFavorite(item: FavoriteLocation): Boolean {
        if (!mutationGuard.tryAcquire()) return false

        isMutatingUi = true
        updateUiState()
        scope.launch {
            try {
                favoritesCache.deleteFavorite(api, item.id)
                val updated = FavoritesLocalSync.applyDelete(localFavorites, item.id)
                favoritesCache.putFavorites(updated)
                applyLocalFavorites(updated)
                showToastSafe("Đã xóa: ${item.name}", Toast.LENGTH_SHORT)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToastSafe("Lỗi: ${e.message}", Toast.LENGTH_SHORT)
            } finally {
                mutationGuard.release()
                isMutatingUi = false
                updateUiState()
            }
        }
        return true
    }

    private fun showToastSafe(message: String, duration: Int) {
        try {
            Toast.makeText(this, message, duration)?.show()
        } catch (_: Throwable) {
        }
    }
}
