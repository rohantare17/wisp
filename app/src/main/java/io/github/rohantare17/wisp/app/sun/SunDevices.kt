package io.github.rohantare17.wisp.app.sun

import android.content.Context
import android.content.Intent
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.LocalDateTime
import javax.inject.Inject
import javax.inject.Singleton

/** An app on the phone that can be opened from the home screen. */
data class PhoneApp(val packageName: String, val label: String)

/**
 * What the Energy tab does on the phone itself, behind an interface so the ViewModel is tested without Android:
 * open the app you use for a load (Kia, Home Connect, …: Wisp never controls devices itself), and set reminders.
 *
 * Opening apps needs no account and no API: Wisp lists the apps that have a home-screen icon (the manifest's
 * `<queries>` for the launcher intent, no special permission) and launches the one you picked. Nothing leaves the phone.
 */
interface SunDevices {
    fun launchableApps(): List<PhoneApp>
    /** False if the app is gone (uninstalled since you picked it). */
    fun open(packageName: String): Boolean
    fun appLabel(packageName: String): String?
    fun startChecks()
    fun planReminders(verdict: DayVerdict, now: LocalDateTime)
    fun cancelReminders()
}

@Singleton
class SunDevicesImpl @Inject constructor(@ApplicationContext private val ctx: Context) : SunDevices {
    override fun launchableApps(): List<PhoneApp> {
        val pm = ctx.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0)
            .map { PhoneApp(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.packageName != ctx.packageName }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    override fun open(packageName: String): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    override fun appLabel(packageName: String): String? = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (_: Exception) { null }

    override fun startChecks() = SunNotifications.scheduleChecks(ctx)
    override fun planReminders(verdict: DayVerdict, now: LocalDateTime) = SunNotifications.scheduleReminders(ctx, verdict, now)
    override fun cancelReminders() { SunNotifications.cancelReminders(ctx) }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class SunDevicesModule {
    @Binds abstract fun devices(impl: SunDevicesImpl): SunDevices
}
