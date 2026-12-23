package com.skul9x.locateshare.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Standard user-facing settings destinations ordered from most specific battery-optimization
 * screen to universal OEM fallback screens (e.g., OxygenOS 15 / ColorOS).
 */
enum class BatterySettingsTargetKind {
    IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
    APP_DETAILS_SETTINGS,
    GENERAL_SETTINGS
}

/**
 * Pure-JVM descriptor of an OS settings intent target for battery-optimization configuration.
 */
data class BatterySettingsTarget(
    val kind: BatterySettingsTargetKind,
    val action: String,
    val dataUri: String? = null
)

/**
 * Result of attempting to open OS battery-optimization settings safely.
 */
sealed interface BatterySettingsLaunchResult {
    data class Launched(val target: BatterySettingsTarget) : BatterySettingsLaunchResult
    data class Unavailable(val lastError: Throwable? = null) : BatterySettingsLaunchResult
}

/**
 * Safe, standard OS settings helper for guiding users to disable battery optimization for
 * reliable background operation of Floating Bus 40 without declaring restricted permissions.
 */
object BatteryOptimizationHelper {

    const val MIN_BATTERY_SETTINGS_API = 23

    /**
     * Builds an ordered fallback chain of standard settings targets across API levels.
     */
    fun buildCandidateTargets(
        packageName: String,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): List<BatterySettingsTarget> {
        val pkg = packageName.trim()
        val targets = mutableListOf<BatterySettingsTarget>()

        if (sdkInt >= MIN_BATTERY_SETTINGS_API) {
            targets.add(
                BatterySettingsTarget(
                    kind = BatterySettingsTargetKind.IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                    action = Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                    dataUri = null
                )
            )
        }

        if (pkg.isNotEmpty()) {
            targets.add(
                BatterySettingsTarget(
                    kind = BatterySettingsTargetKind.APP_DETAILS_SETTINGS,
                    action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    dataUri = "package:$pkg"
                )
            )
        }

        targets.add(
            BatterySettingsTarget(
                kind = BatterySettingsTargetKind.GENERAL_SETTINGS,
                action = Settings.ACTION_SETTINGS,
                dataUri = null
            )
        )

        return targets
    }

    /**
     * Converts a [BatterySettingsTarget] into an Android [Intent].
     */
    fun toIntent(target: BatterySettingsTarget): Intent {
        return Intent(target.action).apply {
            target.dataUri?.let { uriString ->
                data = Uri.parse(uriString)
            }
        }
    }

    /**
     * Pure-JVM testable launcher that walks [buildCandidateTargets] and catches all resolution
     * or launch exceptions so custom ROMs cannot crash the app.
     */
    fun openBatteryOptimizationSettings(
        packageName: String,
        sdkInt: Int = Build.VERSION.SDK_INT,
        canResolve: (BatterySettingsTarget) -> Boolean,
        launcher: (BatterySettingsTarget) -> Unit
    ): BatterySettingsLaunchResult {
        var lastError: Throwable? = null

        for (target in buildCandidateTargets(packageName, sdkInt)) {
            val resolvable = try {
                canResolve(target)
            } catch (t: Throwable) {
                lastError = t
                false
            }
            if (!resolvable) continue

            try {
                launcher(target)
                return BatterySettingsLaunchResult.Launched(target)
            } catch (t: Throwable) {
                lastError = t
            }
        }

        return BatterySettingsLaunchResult.Unavailable(lastError)
    }

    /**
     * Opens the best available OS battery-optimization settings screen for [context].
     */
    fun openBatteryOptimizationSettings(context: Context): BatterySettingsLaunchResult {
        val packageManager = context.packageManager
        return openBatteryOptimizationSettings(
            packageName = context.packageName,
            sdkInt = Build.VERSION.SDK_INT,
            canResolve = { target ->
                packageManager.resolveActivity(toIntent(target), 0) != null
            },
            launcher = { target ->
                context.startActivity(toIntent(target))
            }
        )
    }

    /**
     * Safely checks whether the app is currently exempted from battery optimizations,
     * returning `null` if the system service is unavailable or below API 23.
     */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                powerManager?.isIgnoringBatteryOptimizations(context.packageName)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
