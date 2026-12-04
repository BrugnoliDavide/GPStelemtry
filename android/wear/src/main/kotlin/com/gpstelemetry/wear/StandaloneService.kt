package com.gpstelemetry.wear

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.ServiceCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.gpstelemetry.core.GpsSample
import com.gpstelemetry.core.HrSample
import com.gpstelemetry.core.Session
import com.gpstelemetry.core.SessionStatus
import com.gpstelemetry.core.SplitTime
import com.gpstelemetry.core.TimingEngine
import com.gpstelemetry.core.Track
import com.gpstelemetry.core.WatchLink
import com.gpstelemetry.core.WatchSync
import java.util.UUID
import kotlin.concurrent.thread

/**
 * CRONOMETRO SULL'OROLOGIO, senza telefono: GPS e battito dell'orologio,
 * stesso cronometro dell'app telefono ([TimingEngine]) e stessa dashboard.
 * A fine giro il risultato si salva sull'orologio, va al telefono (che lo
 * mette tra le sessioni come "· Orologio") e alla classifica.
 */
class StandaloneService : Service() {

    companion object {
        const val EXTRA_TRACK_ID = "trackId"
        private const val ACTION_STOP = "com.gpstelemetry.wear.STOP"
        private const val CHANNEL_ID = "standalone"
        private const val NOTIF_ID = 8

        /** Vero mentre un cronometro dell'orologio è in corso. */
        @Volatile var running = false
            private set

        /** Permessi senza i quali non si può partire. */
        fun missingPermissions(ctx: Context): List<String> = buildList {
            if (ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }

        fun start(ctx: Context, trackId: String) {
            ctx.startForegroundService(Intent(ctx, StandaloneService::class.java).putExtra(EXTRA_TRACK_ID, trackId))
        }

        fun stop(ctx: Context) {
            if (running) ctx.startService(Intent(ctx, StandaloneService::class.java).setAction(ACTION_STOP))
        }

        fun locationEnabled(ctx: Context) =
            LocationManagerCompat.isLocationEnabled(ctx.getSystemService(LocationManager::class.java))
    }

    private lateinit var track: Track
    private var pkg: WatchSync.TrackPackage? = null
    private lateinit var session: Session
    private lateinit var engine: TimingEngine
    private lateinit var config: WatchSync.Config
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastSpeed: Double? = null
    private var lastFixAt = 0L
    private val main = Handler(Looper.getMainLooper())
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (running) finish(finished = engine.state == TimingEngine.State.FINISHED)
            return START_NOT_STICKY
        }
        if (running) return START_NOT_STICKY
        val p = intent?.getStringExtra(EXTRA_TRACK_ID)?.let { WatchStore.track(this, it) }
        if (p == null || missingPermissions(this).isNotEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        pkg = p
        track = p.track
        config = WatchStore.config(this)
        val now = System.currentTimeMillis()
        session = Session(
            id = UUID.randomUUID().toString(),
            trackId = track.id,
            name = WatchSync.sessionName(track.name, now),
            startedAt = now,
            trackType = track.type,
            trackStart = track.start,
            trackFinish = track.finish,
            trackSplits = track.splits.toList(),
            vehicleType = config.vehicleType,
            vehicle = config.vehicle,
        )
        engine = TimingEngine(track, events)
        running = true

        val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
            (if (HrMonitor.hasPermission(this)) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0)
        ServiceCompat.startForeground(this, NOTIF_ID, notification(), types)

        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gpstelemetry:watch")
            .apply { acquire(4 * 60 * 60 * 1000L) }
        requestLocation()
        HrMonitor.addSampleListener(onHr)
        HrMonitor.start(this)

        push()
        main.post(ticker)
        openDashboard()
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // verificato in missingPermissions()
    private fun requestLocation() {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .build()
        fused.requestLocationUpdates(req, location, Looper.getMainLooper())
    }

    private val location = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (!running) return
            for (loc in result.locations) {
                val fix = GpsSample(
                    t = if (loc.time > 0) loc.time else System.currentTimeMillis(),
                    lat = loc.latitude,
                    lon = loc.longitude,
                    ele = if (loc.hasAltitude()) loc.altitude else null,
                    acc = if (loc.hasAccuracy()) loc.accuracy else null,
                    speed = if (loc.hasSpeed()) loc.speed else null,
                    heading = if (loc.hasBearing()) loc.bearing else null,
                )
                lastFixAt = System.currentTimeMillis()
                lastSpeed = fix.speed?.let { config.speed(it.toDouble()) }
                session.samples.add(fix)
                engine.feed(fix)
                if (!running) return // traguardo: sessione già chiusa
            }
            push()
        }
    }

    private val onHr: (HrSample) -> Unit = { if (running) session.hr.add(it) }

    /** Eventi di gara: vibrazione e dashboard aggiornata subito. */
    private val events = object : TimingEngine.Listener {
        override fun onStart(t: Long) = buzz(longArrayOf(0, 120))
        override fun onSplit(split: SplitTime, index: Int) = buzz(longArrayOf(0, 80, 80, 80))
        override fun onOffTrackEnter(t: Long, episodes: Int) = buzz(longArrayOf(0, 400))
        override fun onNeutralEnter(t: Long, sectorIndex: Int) = buzz(longArrayOf(0, 60, 60, 60, 60, 60))
        override fun onNeutralExit(t: Long, durationMs: Long) = buzz(longArrayOf(0, 120))
        override fun onFinish(t: Long, elapsedMs: Long) {
            buzz(longArrayOf(0, 250, 100, 250))
            main.post { if (running) finish(finished = true) }
        }
    }

    private fun buzz(pattern: LongArray) {
        runCatching { getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(pattern, -1)) }
    }

    /** Ogni secondo, anche senza punti GPS (il tempo deve avanzare sullo schermo). */
    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            push()
            main.postDelayed(this, 1000)
        }
    }

    private fun push(stopped: Boolean = false) {
        val now = System.currentTimeMillis()
        // Posizione spenta o nessun punto da 10 s: avviso sulla dashboard.
        val gpsOff = !locationEnabled(this) || (engine.state != TimingEngine.State.FINISHED && lastFixAt > 0 && now - lastFixAt > 10_000)
        val live = WatchLink.snapshot(session.id, track, engine, pkg?.benchmark, lastSpeed, config.speedUnit, now, stopped, gpsOff)
        LiveStore.update(live, local = true)
    }

    private fun finish(finished: Boolean) {
        if (!running) return
        session.result = engine.summary()
        session.status = if (finished) SessionStatus.FINISHED else SessionStatus.ABORTED
        push(stopped = !finished)
        running = false
        teardown()
        val app = applicationContext
        val s = session
        val old = pkg
        thread(name = "watch-save") {
            if (finished) {
                WatchStore.saveSession(app, s)
                // Record aggiornati subito, per il giro successivo.
                if (old != null) {
                    val bench = WatchSync.withLap(old.track, old.benchmark, listOf(s.result!!))
                    WatchStore.saveTrack(app, old.copy(benchmark = bench))
                }
                PhoneSync.sendSession(app, s)
                if (ServerUpload.upload(app, s.id) == ServerUpload.Outcome.RETRY) ServerUpload.schedule(app)
                PhoneSync.refreshTile(app)
            }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun teardown() {
        main.removeCallbacks(ticker)
        runCatching { fused.removeLocationUpdates(location) }
        HrMonitor.removeSampleListener(onHr)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    override fun onDestroy() {
        if (running) finish(finished = false)
        super.onDestroy()
    }

    private fun openDashboard() {
        runCatching {
            startActivity(Intent(this, DashboardActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.standalone_channel), NotificationManager.IMPORTANCE_LOW))
        }
        val pi = PendingIntent.getActivity(this, 2,
            Intent(this, DashboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.standalone_running))
            .setContentText(track.name)
            .setContentIntent(pi)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_STOPWATCH)
            .build()
    }
}
