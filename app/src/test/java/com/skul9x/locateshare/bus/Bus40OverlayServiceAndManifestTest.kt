package com.skul9x.locateshare.bus

import android.content.pm.ServiceInfo
import android.os.Build
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class Bus40OverlayServiceAndManifestTest {

    private fun resolveProjectFile(appRelativePath: String): File {
        val candidates = listOf(
            "app/$appRelativePath",
            appRelativePath,
            "../app/$appRelativePath"
        )
        for (candidate in candidates) {
            val file = File(candidate)
            if (file.exists()) {
                return file
            }
        }
        return File(File(".").canonicalFile, "app/$appRelativePath")
    }

    private fun Element.androidAttr(name: String): String {
        return getAttributeNS("http://schemas.android.com/apk/res/android", name)
            .ifEmpty { getAttribute("android:$name") }
    }

    @Test
    fun manifest_declaresOverlayAndSpecialUseForegroundServicePermissionsAndProperty() {
        val manifestFile = resolveProjectFile("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml should exist at ${manifestFile.path}", manifestFile.exists())

        val doc = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(manifestFile)
        doc.documentElement.normalize()

        val permissionNodes = doc.getElementsByTagName("uses-permission")
        val declaredPermissions = mutableSetOf<String>()
        for (i in 0 until permissionNodes.length) {
            val element = permissionNodes.item(i) as? Element ?: continue
            val name = element.androidAttr("name")
            if (name.isNotEmpty()) {
                declaredPermissions.add(name)
            }
        }

        val expectedPermissions = listOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.POST_NOTIFICATIONS"
        )
        for (permission in expectedPermissions) {
            assertTrue("Missing permission $permission", declaredPermissions.contains(permission))
        }

        val serviceNodes = doc.getElementsByTagName("service")
        var busService: Element? = null
        for (i in 0 until serviceNodes.length) {
            val element = serviceNodes.item(i) as? Element ?: continue
            if (element.androidAttr("name") == ".bus.Bus40OverlayService") {
                busService = element
                break
            }
        }

        assertNotNull("Manifest must declare .bus.Bus40OverlayService", busService)
        val service = busService!!
        assertEquals("false", service.androidAttr("exported"))
        assertEquals("specialUse", service.androidAttr("foregroundServiceType"))

        val propertyNodes = service.getElementsByTagName("property")
        var fgsSubtypeValue: String? = null
        for (i in 0 until propertyNodes.length) {
            val prop = propertyNodes.item(i) as? Element ?: continue
            if (prop.androidAttr("name") == "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE") {
                fgsSubtypeValue = prop.androidAttr("value")
                break
            }
        }

        assertNotNull(
            "Bus40OverlayService must declare android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE",
            fgsSubtypeValue
        )
        assertTrue(
            "PROPERTY_SPECIAL_USE_FGS_SUBTYPE value must be non-blank",
            fgsSubtypeValue!!.isNotBlank()
        )
    }

    @Test
    fun buildGradle_declaresLifecycleServiceDependency() {
        val gradleFile = resolveProjectFile("build.gradle.kts")
        assertTrue("app/build.gradle.kts should exist at ${gradleFile.path}", gradleFile.exists())

        val content = gradleFile.readText()
        assertTrue(
            "app/build.gradle.kts must declare androidx.lifecycle:lifecycle-service",
            content.contains("androidx.lifecycle:lifecycle-service")
        )
    }

    @Suppress("DEPRECATION")
    @Test
    fun overlayPermissionHelper_resolvesWindowTypeNotificationAndFgsTypeAcrossApiLevels() {
        val apiLevels = listOf(24, 25, 26, 30, 33, 34, 35)

        for (api in apiLevels) {
            val expectedWindowType = if (api >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_PHONE
            }
            assertEquals(
                "Window type mismatch for API $api",
                expectedWindowType,
                OverlayPermissionHelper.resolveOverlayWindowType(api)
            )

            val expectedNeedsNotif = api >= Build.VERSION_CODES.TIRAMISU
            assertEquals(
                "Notification permission check mismatch for API $api",
                expectedNeedsNotif,
                OverlayPermissionHelper.needsNotificationPermission(api)
            )

            val expectedFgsType = if (api >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            assertEquals(
                "Foreground service type mismatch for API $api",
                expectedFgsType,
                OverlayPermissionHelper.resolveForegroundServiceType(api)
            )
        }
    }

    @Test
    fun overlayService_intentConstantsAndPresentationMapper_allUiStates() {
        assertTrue(Bus40OverlayService.ACTION_START.isNotBlank())
        assertTrue(Bus40OverlayService.ACTION_STOP.isNotBlank())
        assertTrue(Bus40OverlayService.ACTION_REFRESH.isNotBlank())
        assertEquals(
            3,
            setOf(
                Bus40OverlayService.ACTION_START,
                Bus40OverlayService.ACTION_STOP,
                Bus40OverlayService.ACTION_REFRESH
            ).size
        )

        // 1. Loading
        val loading = Bus40OverlayService.toPresentation(BusUiState.Loading)
        assertTrue(loading.isLoadingVisible)
        assertFalse(loading.isPrimaryVisible)
        assertFalse(loading.isNextVisible)
        assertTrue(loading.isStatusVisible)
        assertEquals("Đang tải dữ liệu Bus 40...", loading.statusText)
        assertFalse(loading.isUpdatedVisible)

        // 2. Success (near < 1000m highlight + two buses)
        val nearBus = BusVehicle(
            plate = "29E-957.62",
            route = "40",
            distanceMeters = 505.0,
            etaSeconds = 90L,
            speedKmh = 20.0,
            fleetCode = "40",
            direction = 1
        )
        val secondBus = BusVehicle(
            plate = "29E-111.22",
            route = "40CT",
            distanceMeters = 2800.0,
            etaSeconds = 420L,
            speedKmh = 25.0,
            fleetCode = "40CT",
            direction = 1
        )
        val successTwoBuses = Bus40OverlayService.toPresentation(
            BusUiState.Success(
                primary = nearBus,
                next = secondBus,
                totalCount = 2,
                updatedAtFormatted = "14:20:05"
            )
        )
        assertFalse(successTwoBuses.isLoadingVisible)
        assertTrue(successTwoBuses.isPrimaryVisible)
        assertTrue(successTwoBuses.isPrimaryNear)
        assertEquals(Bus40OverlayService.COLOR_AMBER, successTwoBuses.primarySummaryColor)
        assertEquals("505 m  •  ~2 phút", successTwoBuses.primarySummary)
        assertEquals("Biển số: 29E-957.62  (40)", successTwoBuses.primaryMeta)
        assertTrue(successTwoBuses.isNextVisible)
        assertEquals("Xe sau: 2.8 km • ~7 phút (29E-111.22)", successTwoBuses.nextText)
        assertFalse(successTwoBuses.isStatusVisible)
        assertTrue(successTwoBuses.isUpdatedVisible)
        assertEquals("Cập nhật: 14:20:05", successTwoBuses.updatedText)

        // 3. Success (>= 1000m normal color + single bus)
        val farBus = nearBus.copy(distanceMeters = 1000.0, etaSeconds = 25L)
        val successSingleFarBus = Bus40OverlayService.toPresentation(
            BusUiState.Success(
                primary = farBus,
                next = null,
                totalCount = 1,
                updatedAtFormatted = "14:20:25"
            )
        )
        assertTrue(successSingleFarBus.isPrimaryVisible)
        assertFalse(successSingleFarBus.isPrimaryNear)
        assertEquals(Bus40OverlayService.COLOR_WHITE, successSingleFarBus.primarySummaryColor)
        assertEquals("1.0 km  •  < 1 phút", successSingleFarBus.primarySummary)
        assertFalse(successSingleFarBus.isNextVisible)
        assertEquals("", successSingleFarBus.nextText)

        // 4. Empty
        val empty = Bus40OverlayService.toPresentation(BusUiState.Empty("14:21:00"))
        assertFalse(empty.isLoadingVisible)
        assertFalse(empty.isPrimaryVisible)
        assertFalse(empty.isNextVisible)
        assertTrue(empty.isStatusVisible)
        assertEquals("Hiện chưa có xe tuyến 40 đang tới trạm 1816", empty.statusText)
        assertTrue(empty.isUpdatedVisible)
        assertEquals("Cập nhật: 14:21:00", empty.updatedText)

        // 5. OffServiceHours
        val offHours = Bus40OverlayService.toPresentation(BusUiState.OffServiceHours("22:00:00"))
        assertFalse(offHours.isLoadingVisible)
        assertFalse(offHours.isPrimaryVisible)
        assertFalse(offHours.isNextVisible)
        assertTrue(offHours.isStatusVisible)
        assertEquals("Ngoài giờ hoạt động (21:30 - 05:00)", offHours.statusText)
        assertTrue(offHours.isUpdatedVisible)
        assertEquals("Cập nhật: 22:00:00", offHours.updatedText)

        // 6. Error
        val error = Bus40OverlayService.toPresentation(
            BusUiState.Error("Lỗi kết nối — tự thử lại sau 20s", "14:22:00")
        )
        assertFalse(error.isLoadingVisible)
        assertFalse(error.isPrimaryVisible)
        assertFalse(error.isNextVisible)
        assertTrue(error.isStatusVisible)
        assertEquals("Lỗi kết nối — tự thử lại sau 20s", error.statusText)
        assertTrue(error.isUpdatedVisible)
        assertEquals("Cập nhật: 14:22:00", error.updatedText)
    }
}
