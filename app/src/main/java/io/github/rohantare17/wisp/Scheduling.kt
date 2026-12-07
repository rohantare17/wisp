package io.github.rohantare17.wisp

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Light background refresh of your chargers every 15 min when monitoring is off. */
class RefreshWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        if (!Store.isMonitoring(applicationContext)) Updater.refreshTracked(applicationContext)
        return Result.success()
    }
}

/** Downloads the national price list about once a day, on Wi-Fi. */
class TariffWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        if (!Tariffs.isStale(applicationContext)) return Result.success()
        return if (Tariffs.download(applicationContext)) Result.success() else Result.retry()
    }
}

/** Once a day on Wi-Fi: your cities' parking tables, so searches there answer from the phone. */
/** Daily: the parking tables of your ticked offline cities (Settings), so searches there answer from the phone. */
class CityWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val c = applicationContext
        if (Store.cityAuto(c) == "off") return Result.success()
        for (city in Store.offlineCities(c).filter { it.on }) {
            try { Store.setCityInfo(c, city.gm, NlZones.download(c, city.gm, force = false)) } catch (_: Exception) { }
            FreeSpots.prefetch(c, city.lat, city.lon, 1000.0)   // probably-free parking in the centre (tiles cached a month)
        }
        // And around your own places.
        (listOfNotNull(Store.place(c, "home"), Store.place(c, "work")) + Store.myPlaces(c)).forEach { FreeSpots.prefetch(c, it.lat, it.lon, 300.0) }
        return Result.success()
    }
}

object Scheduler {
    /** Offline cities: daily on Wi-Fi or any network (Settings), plus once now. Cached a day, so it's cheap. */
    fun cities(c: Context, policy: ExistingPeriodicWorkPolicy) {
        val wm = WorkManager.getInstance(c)
        val mode = Store.cityAuto(c)
        if (mode == "off") { wm.cancelUniqueWork("cities-daily"); return }
        val cons = Constraints.Builder().setRequiredNetworkType(if (mode == "any") NetworkType.CONNECTED else NetworkType.UNMETERED).build()
        wm.enqueueUniqueWork("cities-now", ExistingWorkPolicy.KEEP, OneTimeWorkRequest.Builder(CityWorker::class.java).setConstraints(cons).build())
        wm.enqueueUniquePeriodicWork("cities-daily", policy, PeriodicWorkRequest.Builder(CityWorker::class.java, 24, TimeUnit.HOURS).setConstraints(cons).build())
    }

    fun ensurePeriodic(c: Context) {
        val wm = WorkManager.getInstance(c)
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        wm.enqueueUniquePeriodicWork(
            "periodic-refresh", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequest.Builder(RefreshWorker::class.java, 15, TimeUnit.MINUTES).setConstraints(net).build()
        )
        val wifi = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
        cities(c, ExistingPeriodicWorkPolicy.KEEP)
        wm.enqueueUniquePeriodicWork(
            "tariffs-daily", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequest.Builder(TariffWorker::class.java, 24, TimeUnit.HOURS).setConstraints(wifi).build()
        )
    }
}
