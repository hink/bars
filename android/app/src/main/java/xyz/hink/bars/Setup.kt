package xyz.hink.bars

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.flow.MutableStateFlow

/** What Android has allowed Bars. */
data class Access(
    val mic: Boolean = false,
    /** Bars's accessibility service is running. */
    val service: Boolean = false,
    /**
     * Switched on in Accessibility settings, but not running: Android can
     * lose track of it when Bars is updated. Off and on again fixes it.
     */
    val stuck: Boolean = false,
    /** Left out of battery optimization. */
    val battery: Boolean = false,
)

/** Checks for what Bars needs, and the system screens that grant it. */
object Setup {
    val access = MutableStateFlow(Access())

    /** Called when Bars comes back to the front (from system settings), and when its service starts or stops. */
    fun refresh(ctx: Context) {
        val running = serviceEnabled(ctx)
        access.value = Access(
            mic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            service = running,
            stuck = !running && switchedOn(ctx),
            battery = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName),
        )
    }

    private fun serviceEnabled(ctx: Context): Boolean {
        if (BarsApp.app.service != null) return true
        val am = ctx.getSystemService(AccessibilityManager::class.java)
        return am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo.serviceInfo.packageName == ctx.packageName }
    }

    /** Whether Bars is switched on in Accessibility settings, running or not. */
    private fun switchedOn(ctx: Context): Boolean {
        val on = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val ours = ComponentName(ctx, BarsService::class.java)
        return on.split(':').any { ComponentName.unflattenFromString(it) == ours }
    }

    /** Accessibility settings, with Bars's entry highlighted where Android supports it. */
    fun openAccessibility(ctx: Context) {
        val component = ComponentName(ctx, BarsService::class.java).flattenToString()
        val args = Bundle().apply { putString(":settings:fragment_args_key", component) }
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(":settings:fragment_args_key", component)
            .putExtra(":settings:show_fragment_args", args)
        ctx.startActivity(intent)
    }

    fun openAppInfo(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    @SuppressLint("BatteryLife")
    fun askBattery(ctx: Context) {
        try {
            ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
        } catch (_: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    /**
     * Installed from outside an app store. Android 13+ then blocks turning
     * on accessibility until "Allow restricted settings" in App info.
     */
    fun sideloaded(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val installer = try {
            ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
        } catch (_: Exception) {
            null
        }
        return installer !in setOf("com.android.vending", "com.sec.android.app.samsungapps", "org.fdroid.fdroid", "com.android.shell")
    }

    val samsung: Boolean get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    fun metered(ctx: Context): Boolean = ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
}
