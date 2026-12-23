package com.skul9x.locateshare

import android.content.ActivityNotFoundException
import android.provider.Settings
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import com.skul9x.locateshare.network.ApiService
import com.skul9x.locateshare.network.CurrentLocation
import com.skul9x.locateshare.network.FavoriteLocation
import com.skul9x.locateshare.network.FavoritesCache
import com.skul9x.locateshare.network.InsertFavorite
import com.skul9x.locateshare.network.UpdateCurrentLocation
import com.skul9x.locateshare.network.UpdateFavorite
import com.skul9x.locateshare.network.UpdateStarred
import com.skul9x.locateshare.util.BatteryOptimizationHelper
import com.skul9x.locateshare.util.BatterySettingsLaunchResult
import com.skul9x.locateshare.util.BatterySettingsTarget
import com.skul9x.locateshare.util.BatterySettingsTargetKind
import com.skul9x.locateshare.util.FavoriteFormValidationResult
import com.skul9x.locateshare.util.FavoriteFormValidator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import retrofit2.Response
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsUxAndInsetsTest {

    @Before
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread(): Boolean = true
        })
    }

    @After
    fun tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    private class FakeApiService(
        private val onGetFavorites: suspend () -> List<FavoriteLocation> = { emptyList() },
        private val onAddFavorite: suspend (InsertFavorite) -> Response<Unit> = { Response.success(Unit) },
        private val onUpdateFavorite: suspend (String, UpdateFavorite) -> Response<Unit> = { _, _ -> Response.success(Unit) },
        private val onUnstarAll: suspend (UpdateStarred) -> Response<Unit> = { Response.success(Unit) },
        private val onDeleteFavorite: suspend (String) -> Response<Unit> = { Response.success(Unit) }
    ) : ApiService {
        val getFavoritesCalls = AtomicInteger(0)
        val addCalls = AtomicInteger(0)
        val updateCalls = AtomicInteger(0)
        val unstarAllCalls = AtomicInteger(0)
        val deleteCalls = AtomicInteger(0)
        val lastAdded = mutableListOf<InsertFavorite>()
        val lastUpdated = mutableListOf<Pair<String, UpdateFavorite>>()

        override suspend fun getCurrentLocation(select: String, id: String): List<CurrentLocation> =
            emptyList()

        override suspend fun updateCurrentLocation(
            id: String,
            body: UpdateCurrentLocation
        ): Response<Unit> = Response.success(Unit)

        override suspend fun getFavorites(select: String, order: String): List<FavoriteLocation> {
            getFavoritesCalls.incrementAndGet()
            return onGetFavorites()
        }

        override suspend fun getStarredFavorite(
            select: String,
            isStarred: String,
            limit: Int
        ): List<FavoriteLocation> = emptyList()

        override suspend fun addFavorite(body: InsertFavorite): Response<Unit> {
            addCalls.incrementAndGet()
            lastAdded.add(body)
            return onAddFavorite(body)
        }

        override suspend fun updateFavorite(id: String, body: UpdateFavorite): Response<Unit> {
            updateCalls.incrementAndGet()
            lastUpdated.add(id to body)
            return onUpdateFavorite(id, body)
        }

        override suspend fun unstarAll(isStarred: String, body: UpdateStarred): Response<Unit> {
            unstarAllCalls.incrementAndGet()
            return onUnstarAll(body)
        }

        override suspend fun deleteFavorite(id: String): Response<Unit> {
            deleteCalls.incrementAndGet()
            return onDeleteFavorite(id)
        }
    }

    private fun resolveRepoFile(relativePath: String): File {
        val candidates = listOf(
            relativePath,
            "../$relativePath"
        )
        for (candidate in candidates) {
            val file = File(candidate)
            if (file.exists()) return file
        }
        return File(File(".").canonicalFile, relativePath)
    }

    private fun resolveAppFile(appRelativePath: String): File {
        val candidates = listOf(
            "app/$appRelativePath",
            appRelativePath,
            "../app/$appRelativePath"
        )
        for (candidate in candidates) {
            val file = File(candidate)
            if (file.exists()) return file
        }
        return File(File(".").canonicalFile, "app/$appRelativePath")
    }

    private fun parseXml(file: File): Document {
        assertTrue("XML file must exist: ${file.path}", file.exists())
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder().parse(file).apply {
            documentElement.normalize()
        }
    }

    private fun Element.androidAttr(name: String): String {
        return getAttributeNS("http://schemas.android.com/apk/res/android", name)
            .ifEmpty { getAttribute("android:$name") }
    }

    private fun Element.appAttr(name: String): String {
        return getAttributeNS("http://schemas.android.com/apk/res-auto", name)
            .ifEmpty { getAttribute("app:$name") }
    }

    private fun collectIds(node: Node, out: MutableMap<String, Element>) {
        if (node is Element) {
            val idAttr = node.androidAttr("id")
            if (idAttr.isNotEmpty()) {
                val cleanId = idAttr.substringAfter("@+id/").substringAfter("@id/")
                out[cleanId] = node
            }
        }
        val children = node.childNodes
        for (i in 0 until children.length) {
            collectIds(children.item(i), out)
        }
    }

    private fun hasAncestorWithTag(element: Element, expectedTag: String): Boolean {
        var current: Node? = element.parentNode
        while (current != null) {
            if (current is Element && current.tagName == expectedTag) {
                return true
            }
            current = current.parentNode
        }
        return false
    }

    private fun parseDp(raw: String): Int? = raw.removeSuffix("dp").toIntOrNull()

    // ==================== 1. Portrait & Landscape XML + Source Wiring ====================

    @Test
    fun portraitAndLandscapeLayouts_andSupportingViews_satisfyMaterial3AmoledAndLegacyConstraints() {
        val portraitDoc = parseXml(resolveAppFile("src/main/res/layout/activity_settings.xml"))
        val portraitRoot = portraitDoc.documentElement
        assertEquals("androidx.core.widget.NestedScrollView", portraitRoot.tagName)
        assertEquals("true", portraitRoot.androidAttr("fitsSystemWindows"))
        assertEquals("true", portraitRoot.androidAttr("fillViewport"))
        assertEquals("vertical", portraitRoot.androidAttr("scrollbars"))
        assertEquals("@color/amoled_background", portraitRoot.androidAttr("background"))

        val landDoc = parseXml(resolveAppFile("src/main/res/layout-land/activity_settings.xml"))
        val landRoot = landDoc.documentElement
        assertEquals("LinearLayout", landRoot.tagName)
        assertEquals("horizontal", landRoot.androidAttr("orientation"))
        assertEquals("true", landRoot.androidAttr("fitsSystemWindows"))
        assertEquals("@color/amoled_background", landRoot.androidAttr("background"))

        val requiredLegacyIds = listOf(
            "btnBackSettings",
            "etFavName",
            "etFavUrl",
            "btnAddFavorite",
            "rvFavorites"
        )
        val requiredV2Ids = listOf(
            "tilFavName",
            "tilFavUrl",
            "btnPasteFavUrl",
            "pbFavoritesLoading",
            "llEmptyFavorites",
            "tvFavoritesCount",
            "cardBatteryOptimization",
            "tvBatteryOptimizationStatus",
            "btnBatteryOptimization"
        )

        for ((label, doc) in listOf("portrait" to portraitDoc, "landscape" to landDoc)) {
            val ids = mutableMapOf<String, Element>()
            collectIds(doc.documentElement, ids)

            for (id in requiredLegacyIds + requiredV2Ids) {
                assertNotNull("Missing required ID '$id' in $label settings layout", ids[id])
            }

            // TextInputLayout wrappers around etFavName and etFavUrl
            val tilName = ids["tilFavName"]!!
            val etName = ids["etFavName"]!!
            assertEquals("com.google.android.material.textfield.TextInputLayout", tilName.tagName)
            assertTrue(
                "etFavName must be wrapped by TextInputLayout in $label layout",
                hasAncestorWithTag(etName, "com.google.android.material.textfield.TextInputLayout")
            )

            val tilUrl = ids["tilFavUrl"]!!
            val etUrl = ids["etFavUrl"]!!
            assertEquals("com.google.android.material.textfield.TextInputLayout", tilUrl.tagName)
            assertEquals("@drawable/ic_content_paste", tilUrl.appAttr("endIconDrawable"))
            assertTrue(
                "etFavUrl must be wrapped by TextInputLayout in $label layout",
                hasAncestorWithTag(etUrl, "com.google.android.material.textfield.TextInputLayout")
            )

            // Accessible touch targets & content descriptions
            for (buttonId in listOf("btnBackSettings", "btnPasteFavUrl", "btnAddFavorite", "btnBatteryOptimization")) {
                val btn = ids[buttonId]!!
                val minHeight = parseDp(btn.androidAttr("minHeight")) ?: 0
                assertTrue("$buttonId minHeight must be >= 48dp in $label layout, was $minHeight", minHeight >= 48)
                assertTrue(
                    "$buttonId must have contentDescription in $label layout",
                    btn.androidAttr("contentDescription").isNotBlank()
                )
            }

            // RecyclerView scrollbars preserved
            assertEquals("vertical", ids["rvFavorites"]!!.androidAttr("scrollbars"))
        }

        // Verify supporting item_favorite.xml AMOLED MaterialCardView
        val itemDoc = parseXml(resolveAppFile("src/main/res/layout/item_favorite.xml"))
        assertEquals("com.google.android.material.card.MaterialCardView", itemDoc.documentElement.tagName)
        assertEquals("@color/amoled_surface_container_high", itemDoc.documentElement.appAttr("cardBackgroundColor"))
        val itemIds = mutableMapOf<String, Element>()
        collectIds(itemDoc.documentElement, itemIds)
        for (id in listOf("btnStar", "tvFavName", "tvFavUrl", "btnEdit", "btnDelete")) {
            assertNotNull("item_favorite.xml missing ID '$id'", itemIds[id])
        }

        // Verify supporting dialog_edit_favorite.xml AMOLED dark inputs (no legacy #333333 text)
        val dialogFile = resolveAppFile("src/main/res/layout/dialog_edit_favorite.xml")
        assertFalse(
            "dialog_edit_favorite.xml must not keep dark-on-dark #333333 title color",
            dialogFile.readText().contains("#333333")
        )
        val dialogDoc = parseXml(dialogFile)
        val dialogIds = mutableMapOf<String, Element>()
        collectIds(dialogDoc.documentElement, dialogIds)
        assertNotNull(dialogIds["tilEditName"])
        assertNotNull(dialogIds["tilEditUrl"])
        assertTrue(hasAncestorWithTag(dialogIds["etEditName"]!!, "com.google.android.material.textfield.TextInputLayout"))
        assertTrue(hasAncestorWithTag(dialogIds["etEditUrl"]!!, "com.google.android.material.textfield.TextInputLayout"))

        // Verify SettingsActivity.kt source wiring & exact legacy statement
        val settingsSource = resolveAppFile("src/main/java/com/skul9x/locateshare/SettingsActivity.kt").readText()
        assertTrue(settingsSource.contains("rvFavorites.isNestedScrollingEnabled = false"))
        assertTrue(settingsSource.contains("enableEdgeToEdge("))
        assertTrue(settingsSource.contains("SystemBarStyle.dark("))
        assertTrue(settingsSource.contains("ViewCompat.setOnApplyWindowInsetsListener"))
        assertTrue(settingsSource.contains("WindowInsetsCompat.Type.systemBars()"))
        assertTrue(settingsSource.contains("WindowInsetsCompat.Type.displayCutout()"))
        assertTrue(settingsSource.contains("WindowInsetsCompat.Type.ime()"))
        assertTrue(settingsSource.contains("WindowInsetsCompat.CONSUMED"))
        assertTrue(settingsSource.contains("BatteryOptimizationHelper"))
        assertTrue(settingsSource.contains("FavoriteFormValidator"))
        assertTrue(settingsSource.contains("MaterialAlertDialogBuilder"))

        // Verify restricted REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission is NOT declared
        val manifestText = resolveAppFile("src/main/AndroidManifest.xml").readText()
        assertFalse(
            "AndroidManifest.xml must not request restricted REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission",
            manifestText.contains("REQUEST_IGNORE_BATTERY_OPTIMIZATIONS")
        )
    }

    // ==================== 2. Validation, Clipboard Normalization & Mutation Guard ====================

    @Test
    fun favoriteFormValidator_andSettingsActivityMutationGuard_enforceValidationAndPreventOverlap() = runTest {
        // Pure-JVM form validation cases
        val bothBlank = FavoriteFormValidator.validate("   ", "") as FavoriteFormValidationResult.Invalid
        assertEquals(FavoriteFormValidator.ERROR_BLANK_NAME, bothBlank.nameError)
        assertEquals(FavoriteFormValidator.ERROR_BLANK_URL, bothBlank.urlError)

        val blankNameOnly = FavoriteFormValidator.validate(null, "https://maps.app.goo.gl/abc123")
            as FavoriteFormValidationResult.Invalid
        assertEquals(FavoriteFormValidator.ERROR_BLANK_NAME, blankNameOnly.nameError)
        assertNull(blankNameOnly.urlError)

        val blankUrlOnly = FavoriteFormValidator.validate("Nhà", "   ")
            as FavoriteFormValidationResult.Invalid
        assertNull(blankUrlOnly.nameError)
        assertEquals(FavoriteFormValidator.ERROR_BLANK_URL, blankUrlOnly.urlError)

        for (badUrl in listOf("khong phai url", "ftp://maps.google.com/a", "javascript:alert(1)", "https://invalid")) {
            val invalid = FavoriteFormValidator.validate("Công ty", badUrl) as FavoriteFormValidationResult.Invalid
            assertNull(invalid.nameError)
            assertEquals(FavoriteFormValidator.ERROR_INVALID_URL, invalid.urlError)
        }

        val validTrimmed = FavoriteFormValidator.validate(
            "  Aeon Mall  ",
            "  https://maps.app.goo.gl/xyz999.  "
        ) as FavoriteFormValidationResult.Valid
        assertEquals("Aeon Mall", validTrimmed.name)
        assertEquals("https://maps.app.goo.gl/xyz999", validTrimmed.url)

        // Clipboard normalization cases
        val multiLineClip = """
            BV K Hà Nội
            Số 30 Cầu Bươu, Thanh Trì
            https://maps.app.goo.gl/bvk176,
        """.trimIndent()
        val parsedEmptyName = FavoriteFormValidator.normalizeClipboardForFavorite(multiLineClip, "")
        assertNotNull(parsedEmptyName)
        assertEquals("https://maps.app.goo.gl/bvk176", parsedEmptyName!!.url)
        assertEquals("BV K Hà Nội", parsedEmptyName.suggestedName)

        val parsedKeepName = FavoriteFormValidator.normalizeClipboardForFavorite(multiLineClip, "Tên tự đặt")
        assertNotNull(parsedKeepName)
        assertEquals("https://maps.app.goo.gl/bvk176", parsedKeepName!!.url)
        assertEquals("Tên tự đặt", parsedKeepName.suggestedName)

        assertNull(FavoriteFormValidator.normalizeClipboardForFavorite("chỉ là văn bản thường", ""))

        // SettingsActivity mutation guard & cache invalidation
        val existingFav = FavoriteLocation(
            id = 1L,
            name = "Nhà",
            url = "https://maps.app.goo.gl/home1",
            isStarred = false,
            createdAt = "2026-12-23"
        )
        val addedFav = FavoriteLocation(
            id = 2L,
            name = "BV K",
            url = "https://maps.app.goo.gl/bvk2",
            isStarred = false,
            createdAt = "2026-12-24"
        )

        val addGate = CompletableDeferred<Response<Unit>>()
        var failNextUpdate = false
        val fakeApi = FakeApiService(
            onGetFavorites = { listOf(existingFav, addedFav) },
            onAddFavorite = { addGate.await() },
            onUpdateFavorite = { _, _ ->
                if (failNextUpdate) throw IllegalStateException("network timeout")
                Response.success(Unit)
            }
        )
        val cache = FavoritesCache(ttlMs = 60_000L, clock = { 1_000L })
        cache.putFavorites(listOf(existingFav))

        val dispatcher = StandardTestDispatcher(testScheduler)
        val testScope = TestScope(dispatcher)
        val activity = SettingsActivity().apply {
            api = fakeApi
            favoritesCache = cache
            coroutineScopeOverride = testScope
        }

        // Invalid input sends 0 API calls and records inline errors
        assertFalse(activity.addFavorite("", "not-a-url"))
        assertEquals(FavoriteFormValidator.ERROR_BLANK_NAME, activity.lastNameError)
        assertEquals(FavoriteFormValidator.ERROR_INVALID_URL, activity.lastUrlError)
        assertEquals(0, fakeApi.addCalls.get())

        // Start valid addFavorite and leave it in-flight
        assertTrue(activity.addFavorite("  BV K  ", "https://maps.app.goo.gl/bvk2."))
        assertTrue(activity.mutationGuard.isMutating())
        testScope.runCurrent()

        // All overlapping mutations MUST be rejected while first mutation is in-flight
        assertFalse(activity.addFavorite("Trùng", "https://maps.app.goo.gl/dup"))
        assertFalse(activity.toggleStar(existingFav))
        assertFalse(activity.updateFavorite(1L, "Nhà mới", "https://maps.app.goo.gl/home2"))
        assertFalse(activity.deleteFavorite(existingFav))

        testScope.runCurrent()
        assertEquals(1, fakeApi.addCalls.get())
        assertEquals(0, fakeApi.unstarAllCalls.get())
        assertEquals(0, fakeApi.updateCalls.get())
        assertEquals(0, fakeApi.deleteCalls.get())
        assertEquals("BV K", fakeApi.lastAdded.first().name)
        assertEquals("https://maps.app.goo.gl/bvk2", fakeApi.lastAdded.first().url)

        // Complete addFavorite -> guard releases & local list receives reloaded server rows
        addGate.complete(Response.success(Unit))
        testScope.runCurrent()
        assertFalse(activity.mutationGuard.isMutating())
        assertEquals(1, fakeApi.getFavoritesCalls.get())
        assertEquals(2, activity.currentFavoritesSnapshot.size)

        // Exception during update must also release guard cleanly
        failNextUpdate = true
        assertTrue(activity.updateFavorite(1L, "Lỗi", "https://maps.app.goo.gl/fail"))
        testScope.runCurrent()
        assertFalse(activity.mutationGuard.isMutating())

        // Subsequent toggleStar & delete succeed using local sync (no extra getFavorites call)
        failNextUpdate = false
        assertTrue(activity.toggleStar(addedFav))
        testScope.runCurrent()
        assertEquals(1, fakeApi.getFavoritesCalls.get())
        assertTrue(activity.currentFavoritesSnapshot.first().isStarred)
        assertEquals(2L, activity.currentFavoritesSnapshot.first().id)

        assertTrue(activity.deleteFavorite(existingFav))
        testScope.runCurrent()
        assertEquals(1, fakeApi.getFavoritesCalls.get())
        assertEquals(1, activity.currentFavoritesSnapshot.size)
        assertEquals(2L, activity.currentFavoritesSnapshot.first().id)
    }

    // ==================== 3. Battery-Optimization Intent Resolution & Fallback ====================

    @Test
    fun batteryOptimizationHelper_buildsApiOrderedTargetsAndFallsBackSafely() {
        val pkg = "com.skul9x.locateshare"

        // API 24..35 include IGNORE_BATTERY_OPTIMIZATION_SETTINGS -> APP_DETAILS_SETTINGS -> GENERAL_SETTINGS
        for (sdkInt in listOf(24, 26, 30, 33, 35)) {
            val targets = BatteryOptimizationHelper.buildCandidateTargets(pkg, sdkInt)
            assertEquals("Expected 3 targets on API $sdkInt", 3, targets.size)
            assertEquals(BatterySettingsTargetKind.IGNORE_BATTERY_OPTIMIZATION_SETTINGS, targets[0].kind)
            assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, targets[0].action)
            assertEquals(BatterySettingsTargetKind.APP_DETAILS_SETTINGS, targets[1].kind)
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, targets[1].action)
            assertEquals("package:$pkg", targets[1].dataUri)
            assertEquals(BatterySettingsTargetKind.GENERAL_SETTINGS, targets[2].kind)
            assertEquals(Settings.ACTION_SETTINGS, targets[2].action)
        }

        // Pre-API 23 skips ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS
        val legacyTargets = BatteryOptimizationHelper.buildCandidateTargets(pkg, sdkInt = 22)
        assertEquals(2, legacyTargets.size)
        assertEquals(BatterySettingsTargetKind.APP_DETAILS_SETTINGS, legacyTargets[0].kind)
        assertEquals(BatterySettingsTargetKind.GENERAL_SETTINGS, legacyTargets[1].kind)

        // Primary succeeds directly
        val primaryAttempted = mutableListOf<BatterySettingsTargetKind>()
        val primaryResult = BatteryOptimizationHelper.openBatteryOptimizationSettings(
            packageName = pkg,
            sdkInt = 35,
            canResolve = { true },
            launcher = { primaryAttempted.add(it.kind) }
        )
        assertTrue(primaryResult is BatterySettingsLaunchResult.Launched)
        assertEquals(
            BatterySettingsTargetKind.IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
            (primaryResult as BatterySettingsLaunchResult.Launched).target.kind
        )
        assertEquals(listOf(BatterySettingsTargetKind.IGNORE_BATTERY_OPTIMIZATION_SETTINGS), primaryAttempted)

        // Primary unresolvable -> falls back to APP_DETAILS_SETTINGS
        val unresolvableResult = BatteryOptimizationHelper.openBatteryOptimizationSettings(
            packageName = pkg,
            sdkInt = 35,
            canResolve = { it.kind != BatterySettingsTargetKind.IGNORE_BATTERY_OPTIMIZATION_SETTINGS },
            launcher = {}
        )
        assertEquals(
            BatterySettingsTargetKind.APP_DETAILS_SETTINGS,
            (unresolvableResult as BatterySettingsLaunchResult.Launched).target.kind
        )

        // Primary throws ActivityNotFoundException -> falls back to APP_DETAILS_SETTINGS
        val throwOnPrimary = BatteryOptimizationHelper.openBatteryOptimizationSettings(
            packageName = pkg,
            sdkInt = 35,
            canResolve = { true },
            launcher = { target ->
                if (target.kind == BatterySettingsTargetKind.IGNORE_BATTERY_OPTIMIZATION_SETTINGS) {
                    throw ActivityNotFoundException("OxygenOS blocked battery screen")
                }
            }
        )
        assertEquals(
            BatterySettingsTargetKind.APP_DETAILS_SETTINGS,
            (throwOnPrimary as BatterySettingsLaunchResult.Launched).target.kind
        )

        // Primary & App Details throw -> falls back to GENERAL_SETTINGS
        val throwBoth = BatteryOptimizationHelper.openBatteryOptimizationSettings(
            packageName = pkg,
            sdkInt = 35,
            canResolve = { true },
            launcher = { target ->
                if (target.kind != BatterySettingsTargetKind.GENERAL_SETTINGS) {
                    throw SecurityException("Restricted by OEM ROM")
                }
            }
        )
        assertEquals(
            BatterySettingsTargetKind.GENERAL_SETTINGS,
            (throwBoth as BatterySettingsLaunchResult.Launched).target.kind
        )

        // Every target fails/throws -> returns Unavailable cleanly without uncaught exception
        val unavailable = BatteryOptimizationHelper.openBatteryOptimizationSettings(
            packageName = pkg,
            sdkInt = 35,
            canResolve = { target ->
                if (target.kind == BatterySettingsTargetKind.GENERAL_SETTINGS) {
                    throw RuntimeException("PackageManager failure")
                }
                true
            },
            launcher = { throw ActivityNotFoundException("No settings activity") }
        )
        assertTrue(unavailable is BatterySettingsLaunchResult.Unavailable)
        assertNotNull((unavailable as BatterySettingsLaunchResult.Unavailable).lastError)
    }

    // ==================== 4. Documentation Consistency Check ====================

    @Test
    fun documentationFiles_syncAllLocateShareV2ComponentsAndFiveTestSuites() {
        val structureFile = resolveRepoFile("STRUCTURE.md")
        val changelogFile = resolveRepoFile("CHANGELOG.md")

        assertTrue("STRUCTURE.md must exist", structureFile.exists())
        assertTrue("CHANGELOG.md must exist", changelogFile.exists())

        val structureText = structureFile.readText()
        val changelogText = changelogFile.readText()

        val v2Components = listOf(
            "FavoritesCache",
            "return=minimal",
            "176",
            "1816",
            "BusStation",
            "Bus40OverlayLauncher",
            "Bus40OverlayPreferences",
            "MapsUrlHelper",
            "FavoriteFormValidator",
            "BatteryOptimizationHelper",
            "AMOLED",
            "Material 3"
        )
        val v2TestFiles = listOf(
            "SupabasePerformanceAndReliabilityTest",
            "Bus40DualStationAndGeometryTest",
            "OnePlus13ROverlayAndLauncherTest",
            "MobileMainAndPhoneUiTest",
            "SettingsUxAndInsetsTest"
        )

        for (token in v2Components + v2TestFiles) {
            assertTrue("STRUCTURE.md must reference '$token'", structureText.contains(token))
            assertTrue("CHANGELOG.md must reference '$token'", changelogText.contains(token))
        }
    }
}
