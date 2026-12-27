package net.antibs.client.service

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import net.antibs.client.data.SeasonalIcon
import net.antibs.client.engine.AppStore
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * Only launcher aliases are changed, never MainActivity, the VPN service, app ID or data.
 * Android 13+ switches all component states in a single transaction. Earlier releases enable
 * the new entry first, so an interruption cannot strand the app without a launcher icon.
 */
object SeasonalLauncherIcons {
    private const val PREFIX = "net.antibs.client.Launcher"
    private const val PERIODIC = "antibs_seasonal_launcher_periodic"
    private const val REFRESH = "antibs_seasonal_launcher_refresh"

    @Synchronized
    fun refresh(context: Context): Boolean = runCatching {
        val ctx = context.applicationContext
        val adv = AppStore(ctx).snapshot().adv
        // Cold background process must read the same confirmed calendar as the UI.
        net.antibs.client.data.MuslimDates.load(ctx.filesDir)
        val selected = SeasonalIcon.select(LocalDate.now(), adv.seasonalDecor, adv.customHolidays)
        val pm = ctx.packageManager
        fun component(key: String) = ComponentName(ctx.packageName, PREFIX + key)
        val enabled = SeasonalIcon.keys.filter { key ->
            when (pm.getComponentEnabledSetting(component(key))) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> key == SeasonalIcon.DEFAULT
                else -> false
            }
        }.toSet()
        val changes = SeasonalIcon.changes(selected, enabled)
        if (changes.isNotEmpty()) {
            val flags = PackageManager.DONT_KILL_APP
            fun state(on: Boolean) = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.setComponentEnabledSettings(changes.map { (key, on) ->
                    PackageManager.ComponentEnabledSetting(component(key), state(on), flags)
                })
            } else {
                changes.forEach { (key, on) ->
                    pm.setComponentEnabledSetting(component(key), state(on), flags)
                }
            }
        }
        true
    }.getOrElse { false }

    /** No network constraint or exact-alarm permission; doze can delay a launcher refresh. */
    fun schedule(context: Context, refreshSoon: Boolean = false) = runCatching {
        val manager = WorkManager.getInstance(context.applicationContext)
        val now = ZonedDateTime.now()
        val nextHour = now.withMinute(0).withSecond(0).withNano(0).plusHours(1)
        val delayMillis = Duration.between(now, nextHour).toMillis().coerceAtLeast(0)
        val periodic = PeriodicWorkRequestBuilder<SeasonalLauncherWorker>(1, TimeUnit.HOURS)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .build()
        manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        if (refreshSoon) {
            manager.enqueueUniqueWork(REFRESH, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SeasonalLauncherWorker>().build())
        }
    }
}

class SeasonalLauncherWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result =
        if (SeasonalLauncherIcons.refresh(applicationContext)) Result.success() else Result.retry()
}

/** Re-evaluate after reboot, upgrade, time or zone changes even without a foreground activity. */
class SeasonalLauncherReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED ->
                SeasonalLauncherIcons.schedule(context, refreshSoon = true)
        }
    }
}
