package com.gpstelemetry.wear

import android.Manifest
import android.app.Activity
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.gpstelemetry.core.WatchLink
import java.util.Locale

/**
 * Dashboard sull'orologio durante un cronometraggio avviato sul telefono:
 * anello dei settori sul bordo, tempo grande, distacco dal record
 * dell'ultimo settore (o del giro all'arrivo), velocità e battito.
 * Si apre da sola quando parte il cronometro sul telefono; la usa anche il
 * cronometro dell'orologio ([StandaloneService]), con il pulsante STOP.
 */
class DashboardActivity : Activity() {

    companion object {
        private const val PERMISSION_REQUEST = 11
        /** Dopo la fine del giro il sensore cardiaco resta acceso ancora un po'. */
        private const val HR_LINGER_MS = 60_000L
    }

    private lateinit var ring: SectorRingView
    private lateinit var tvTrack: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvClock: TextView
    private lateinit var tvDelta: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var tvUnit: TextView
    private lateinit var tvHr: TextView
    private lateinit var tvHint: TextView
    private lateinit var btnStop: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val onLive: () -> Unit = { render() }
    private val onHr: () -> Unit = { renderHr() }
    private var endedAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dashboard)
        ring = findViewById(R.id.ring)
        tvTrack = findViewById(R.id.tvTrack)
        tvStatus = findViewById(R.id.tvStatus)
        tvClock = findViewById(R.id.tvClock)
        tvDelta = findViewById(R.id.tvDelta)
        tvSpeed = findViewById(R.id.tvSpeed)
        tvUnit = findViewById(R.id.tvUnit)
        tvHr = findViewById(R.id.tvHr)
        tvHint = findViewById(R.id.tvHint)
        btnStop = findViewById(R.id.btnStop)
        // Cronometro dell'orologio: STOP interrompe il giro, CHIUDI torna ai tracciati.
        btnStop.setOnClickListener {
            if (StandaloneService.running) StandaloneService.stop(this) else finish()
        }
        // Senza permesso dei sensori: un tocco sul battito lo chiede.
        tvHr.setOnClickListener {
            if (!HrMonitor.hasPermission(this)) requestPermissions(arrayOf(Manifest.permission.BODY_SENSORS), PERMISSION_REQUEST)
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        LiveStore.dashboardVisible = true
        PhoneListenerService.cancelNotice(this)
        LiveStore.addListener(onLive)
        HrMonitor.addListener(onHr)
        HrMonitor.start(this)
        handler.post(tick)
    }

    override fun onPause() {
        LiveStore.dashboardVisible = false
        LiveStore.removeListener(onLive)
        HrMonitor.removeListener(onHr)
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        // Chiusa la dashboard a sessione finita, il sensore non serve più.
        if (!LiveStore.sessionActive()) HrMonitor.stop()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST) HrMonitor.start(this)
        renderHr()
    }

    private fun color(id: Int) = getColor(id)

    private fun status(text: String, bg: Int, fg: Int, icon: Int = 0) {
        tvStatus.text = text
        tvStatus.backgroundTintList = ColorStateList.valueOf(color(bg))
        tvStatus.setTextColor(color(fg))
        tvStatus.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        tvStatus.compoundDrawableTintList = ColorStateList.valueOf(color(fg))
    }

    internal fun render() {
        val now = SystemClock.elapsedRealtime()
        val l = LiveStore.live
        if (l == null) {
            tvTrack.text = getString(R.string.app_name)
            status(getString(R.string.dash_waiting_phone), R.color.pill, R.color.text_primary)
            tvClock.text = WatchLink.clock(0)
            tvDelta.text = ""
            tvSpeed.text = "—"
            ring.set(emptyList(), -1, 0f)
            tvHint.visibility = View.GONE
            renderHr()
            return
        }
        tvTrack.text = l.track
        val elapsed = WatchLink.elapsedAt(l, LiveStore.receivedAt, now)
        tvClock.text = WatchLink.clock(elapsed)
        tvClock.setTextColor(color(R.color.text_primary))
        ring.set(l.sectors, l.current, WatchLink.sectorProgress(l, LiveStore.receivedAt, now))

        when (l.phase) {
            WatchLink.Phase.ARMED -> status(getString(R.string.dash_armed), R.color.pill, R.color.text_primary)
            WatchLink.Phase.RUNNING -> when {
                l.neutral -> status(getString(R.string.dash_neutral), R.color.neutral, R.color.on_neutral)
                l.offTrack -> status(getString(R.string.dash_off_track), R.color.warn, R.color.on_neutral)
                l.sectors.size > 1 -> status(getString(R.string.dash_sector, l.current + 1, l.sectors.size), R.color.pill, R.color.text_primary)
                else -> status(getString(R.string.dash_running), R.color.pill, R.color.text_primary)
            }
            WatchLink.Phase.FINISHED -> {
                val record = l.lastMark == WatchLink.Mark.BEST
                status(getString(if (record) R.string.dash_record else R.string.dash_finished),
                    if (record) R.color.best else R.color.pill, R.color.text_primary)
                l.lastMark?.let { tvClock.setTextColor(SectorRingView.markColor(this, it)) }
            }
            WatchLink.Phase.STOPPED -> status(getString(R.string.dash_stopped), R.color.pill, R.color.text_secondary)
        }
        if (l.neutral) tvClock.setTextColor(color(R.color.neutral))
        // GPS del telefono spento: ha la precedenza su tutto, il tempo non avanza più bene.
        val gpsOff = l.gpsOff && l.active
        if (gpsOff) status(getString(R.string.dash_gps_off), R.color.warn, R.color.on_neutral, R.drawable.ic_gps_off)

        // Distacco: ultimo settore (o giro) rispetto al record; prima, il record del giro.
        val label = l.lastLabel
        val mark = l.lastMark
        if (label != null && mark != null && l.phase != WatchLink.Phase.STOPPED) {
            val name = if (label == "GIRO") getString(R.string.dash_lap) else label
            tvDelta.text = "$name  " + (l.lastDeltaMs?.let { WatchLink.signed(it) } ?: getString(R.string.dash_first))
            tvDelta.setTextColor(SectorRingView.markColor(this, mark))
        } else {
            tvDelta.text = l.bestLapMs?.let { getString(R.string.dash_best, WatchLink.clock(it)) } ?: ""
            tvDelta.setTextColor(color(R.color.best))
        }

        tvSpeed.text = l.speed?.let { String.format(Locale.US, "%.0f", it) } ?: "—"
        tvUnit.text = l.speedUnit

        btnStop.visibility = if (LiveStore.local) View.VISIBLE else View.GONE
        btnStop.text = getString(if (l.active) R.string.dash_stop else R.string.dash_close)

        val stale = !LiveStore.local && LiveStore.stale(now)
        tvHint.visibility = if (stale || gpsOff) View.VISIBLE else View.GONE
        if (stale) tvHint.text = getString(R.string.dash_phone_lost)
        else if (gpsOff) tvHint.text = getString(if (LiveStore.local) R.string.dash_no_gps_hint else R.string.dash_gps_off_hint)

        // Schermo acceso durante la sessione; a fine giro torna normale e il
        // sensore cardiaco si spegne dopo un minuto.
        if (l.active) {
            endedAt = 0
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (!HrMonitor.running) HrMonitor.start(this)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (endedAt == 0L) endedAt = now
            if (HrMonitor.running && now - endedAt > HR_LINGER_MS) HrMonitor.stop()
        }
        renderHr()
    }

    private fun renderHr() {
        tvHr.text = when {
            !HrMonitor.hasPermission(this) -> getString(R.string.dash_hr_tap)
            else -> "♥ " + (HrMonitor.bpm?.toString() ?: "—")
        }
        tvHr.textSize = if (HrMonitor.hasPermission(this)) 20f else 12f
        tvHr.alpha = if (HrMonitor.running || !HrMonitor.hasPermission(this)) 1f else 0.5f
    }
}
