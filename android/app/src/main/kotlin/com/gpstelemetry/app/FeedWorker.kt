package com.gpstelemetry.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Tasks
import com.gpstelemetry.core.Feed
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Controllo periodico delle notizie della community (record superati,
 * tracciati in zona e degli amici, record degli amici): WorkManager lo
 * esegue circa ogni 15 minuti con la rete, anche ad app chiusa, e
 * [Notifier] mostra una notifica per ogni notizia nuova.
 * Non usa servizi push esterni: è il telefono a chiedere al server.
 */
class FeedWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    companion object {
        private const val TAG = "FeedWorker"
        private const val WORK = "community-feed"

        /** Programma (o annulla, se tutte le notifiche sono spente) il controllo periodico. */
        fun schedule(ctx: Context) {
            val app = ctx.applicationContext
            runCatching {
                val wm = WorkManager.getInstance(app)
                if (Settings.notifyTypes(app).isEmpty()) {
                    wm.cancelUniqueWork(WORK)
                    return
                }
                val req = PeriodicWorkRequestBuilder<FeedWorker>(15, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
                wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
            }.onFailure { Log.w(TAG, "programmazione non riuscita", it) }
        }
    }

    override fun doWork(): Result {
        val app = applicationContext
        val types = Settings.notifyTypes(app)
        if (types.isEmpty()) return Result.success()
        if (!Community.isReady) Community.connect(app)
        val account = Profile.account(app) ?: return Result.success() // senza account niente notizie
        // Zona: ultima posizione nota del telefono, altrimenti l'ultima ricordata.
        val pos = if (Feed.Type.NEARBY_TRACK in types) lastLocation(app) ?: FeedState.position(app) else null
        val req = Feed.Request(
            since = FeedState.since(app),
            friends = FriendsStore.list(app),
            lat = pos?.first,
            lon = pos?.second,
            radiusKm = Settings.nearbyRadiusKm(app),
            types = types,
        )
        val latch = CountDownLatch(1)
        var result: kotlin.Result<Feed.Page>? = null
        Community.api.feed(account, req) {
            result = it
            latch.countDown()
        }
        if (!latch.await(60, TimeUnit.SECONDS)) return Result.retry()
        val page = result!!.getOrElse { e ->
            Log.w(TAG, "notizie non disponibili", e)
            return if ((e as? CommunityException)?.retryable == false) Result.success() else Result.retry()
        }
        FeedState.setSince(app, page.now)
        Notifier.post(app, page.items.filter { FeedState.markSeen(app, it.id) })
        return Result.success()
    }

    /** Ultima posizione nota (senza accendere il GPS); la ricorda per le volte successive. */
    @SuppressLint("MissingPermission")
    private fun lastLocation(ctx: Context): Pair<Double, Double>? {
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        val loc = runCatching {
            Tasks.await(LocationServices.getFusedLocationProviderClient(ctx).lastLocation, 10, TimeUnit.SECONDS)
        }.getOrNull() ?: return null
        FeedState.setPosition(ctx, loc.latitude, loc.longitude)
        return loc.latitude to loc.longitude
    }
}

/** Stato del controllo delle notizie: orologio del server, notizie già mostrate, zona. */
object FeedState {
    private const val PREFS = "feed"
    private const val MAX_SEEN = 300

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun since(ctx: Context) = prefs(ctx).getLong("since", 0L)
    fun setSince(ctx: Context, v: Long) = prefs(ctx).edit().putLong("since", v).apply()

    /** Vero se la notizia non era già stata mostrata (e la segna come mostrata). */
    @Synchronized
    fun markSeen(ctx: Context, id: String): Boolean {
        val seen = prefs(ctx).getString("seen", "").orEmpty().split('\n').filter { it.isNotEmpty() }
        if (id in seen) return false
        prefs(ctx).edit().putString("seen", (seen + id).takeLast(MAX_SEEN).joinToString("\n")).apply()
        return true
    }

    fun position(ctx: Context): Pair<Double, Double>? {
        val p = prefs(ctx)
        if (!p.contains("lat")) return null
        return Double.fromBits(p.getLong("lat", 0)) to Double.fromBits(p.getLong("lon", 0))
    }

    fun setPosition(ctx: Context, lat: Double, lon: Double) =
        prefs(ctx).edit().putLong("lat", lat.toRawBits()).putLong("lon", lon.toRawBits()).apply()

    /** Cambio di account o di server: si riparte da adesso. */
    fun reset(ctx: Context) = prefs(ctx).edit().remove("since").remove("seen").apply()
}
