package io.github.rohantare17.wisp.app.sun

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.github.rohantare17.wisp.R
import io.github.rohantare17.wisp.app.AppActivity
import io.github.rohantare17.wisp.app.data.Outcome
import io.github.rohantare17.wisp.app.data.SunForecastRepository
import io.github.rohantare17.wisp.app.data.SunSettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Posts the Energy tab's notifications (rules in [SunNudges]) and the reminders set by "Plan it". */
object SunNotifications {
    private const val CHANNEL = "sun_v1"
    private const val CHECK_WORK = "sun_check"
    private const val REMINDER_TAG = "sun_reminder"
    const val ACTION_NOT_TODAY = "io.github.rohantare17.wisp.SUN_NOT_TODAY"

    /** Checks the forecast every hour; [SunNudges] decides whether anything is worth saying. */
    fun scheduleChecks(ctx: Context) {
        val work = PeriodicWorkRequestBuilder<SunCheckWorker>(1, TimeUnit.HOURS).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(CHECK_WORK, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    /** One reminder per planned load, at its start time. Replaces any earlier plan. */
    fun scheduleReminders(ctx: Context, verdict: DayVerdict, now: LocalDateTime) {
        val wm = WorkManager.getInstance(ctx)
        wm.cancelAllWorkByTag(REMINDER_TAG)
        verdict.loads.forEach { p ->
            val at = verdict.day.date.atTime(p.from)
            val delay = Duration.between(now, at)
            if (delay.isNegative) return@forEach
            val req = OneTimeWorkRequestBuilder<SunReminderWorker>()
                .setInitialDelay(delay.toMinutes(), TimeUnit.MINUTES)
                .setInputData(Data.Builder()
                    .putString("title", "Time for your sun: ${p.load.label.lowercase()}")
                    .putString("text", "${p.load.hint} ${SunNudges.hhmm(p.from)}–${SunNudges.hhmm(p.to)}. Saves about ${eur(p.saving)}.")
                    .putString("load", p.load.name).build())
                .addTag(REMINDER_TAG).build()
            wm.enqueueUniqueWork("$REMINDER_TAG:${p.id}", ExistingWorkPolicy.REPLACE, req)
        }
    }

    fun cancelReminders(ctx: Context) = WorkManager.getInstance(ctx).cancelAllWorkByTag(REMINDER_TAG)

    fun text(n: SunNudges.Nudge): Pair<String, String> {
        val v = n.verdict()
        val w = SunNudges.windowText(v).orEmpty()
        val top = v.loads.take(2).joinToString(" and ") { it.load.label.lowercase() }
        return when (n) {
            is SunNudges.Nudge.EveningPlan ->
                if (v.strength == Strength.STRONG) "Your plan for tomorrow is ready" to "Sunny $w. Use it for the $top. Saves about ${eur(v.total)}."
                else "Short sun window tomorrow: $w" to "Enough for the ${v.loads.last().load.label.lowercase()}. Saves about ${eur(v.total)}."
            is SunNudges.Nudge.MorningUpdate -> "The sun moved" to "Your window is now $w. Plan updated."
            is SunNudges.Nudge.UseItNow -> "Use your sun now" to "Until about ${SunNudges.hhmm(v.window!!.endInclusive)} your panels make more than your home uses. Good time for the $top."
        }
    }

    fun post(ctx: Context, id: Int, title: String, text: String, notToday: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Use your sun", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "Your plan for tomorrow and when to use your own solar power" })
        val open = PendingIntent.getActivity(ctx, id, Intent(ctx, AppActivity::class.java).putExtra(AppActivity.EXTRA_TAB, "energy"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true)
        if (notToday) {
            val snooze = PendingIntent.getBroadcast(ctx, id, Intent(ctx, SunNotTodayReceiver::class.java).setAction(ACTION_NOT_TODAY),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(0, "Not today", snooze)
        }
        nm.notify(id, b.build())
    }

    private fun SunNudges.Nudge.verdict() = when (this) {
        is SunNudges.Nudge.EveningPlan -> verdict
        is SunNudges.Nudge.MorningUpdate -> verdict
        is SunNudges.Nudge.UseItNow -> verdict
    }
}

fun eur(v: Double) = "€%.2f".format(java.util.Locale.US, v)

/** Hilt access for workers and receivers, which Android creates itself. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SunEntryPoint {
    fun forecast(): SunForecastRepository
    fun settings(): SunSettingsRepository
}

internal fun Context.sunEntry() = EntryPointAccessors.fromApplication(applicationContext, SunEntryPoint::class.java)

class SunCheckWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result = runBlocking {
        val e = applicationContext.sunEntry()
        val setup = e.settings().setup.first() ?: return@runBlocking Result.success()
        val days = (e.forecast().forecast(setup.lat, setup.lon, setup.facing) as? Outcome.Ok)?.value ?: return@runBlocking Result.retry()
        val now = LocalDateTime.now(ZoneId.systemDefault())
        val byDate = days.associateBy { it.date }
        fun v(d: LocalDate) = byDate[d]?.let { SunPlanner.verdict(it, setup.loads) }
        val log = e.settings().log()
        val nudge = SunNudges.decide(now, v(now.toLocalDate()), v(now.toLocalDate().plusDays(1)), log) ?: return@runBlocking Result.success()
        val (title, text) = SunNotifications.text(nudge)
        val today = now.toLocalDate()
        when (nudge) {
            is SunNudges.Nudge.EveningPlan -> { SunNotifications.post(applicationContext, 301, title, text); e.settings().updateLog { it.copy(eveningSent = today) } }
            is SunNudges.Nudge.MorningUpdate -> {
                SunNotifications.scheduleReminders(applicationContext, nudge.verdict, now)
                SunNotifications.post(applicationContext, 302, title, text)
                e.settings().updateLog { it.copy(morningSent = today, plannedWindow = SunNudges.windowText(nudge.verdict)) }
            }
            is SunNudges.Nudge.UseItNow -> { SunNotifications.post(applicationContext, 303, title, text, notToday = true); e.settings().updateLog { it.copy(nowSent = today) } }
        }
        Result.success()
    }
}

class SunReminderWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val load = inputData.getString("load") ?: return Result.success()
        SunNotifications.post(applicationContext, 310 + Load.valueOf(load).ordinal,
            inputData.getString("title").orEmpty(), inputData.getString("text").orEmpty())
        return Result.success()
    }
}

/** "Not today" on the "Use your sun now" notification: quiet until tomorrow. */
class SunNotTodayReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != SunNotifications.ACTION_NOT_TODAY) return
        val pending = goAsync()
        Thread {
            runBlocking { ctx.sunEntry().settings().updateLog { it.copy(snoozed = LocalDate.now()) } }
            ctx.getSystemService(NotificationManager::class.java).cancel(303)
            pending.finish()
        }.start()
    }
}
