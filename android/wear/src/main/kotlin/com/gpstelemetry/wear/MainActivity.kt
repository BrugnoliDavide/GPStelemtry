package com.gpstelemetry.wear

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.gpstelemetry.core.TrackType
import com.gpstelemetry.core.WatchLink
import com.gpstelemetry.core.WatchSync

/**
 * Schermata iniziale dell'app Wear OS: i tracciati mandati dal telefono
 * (tocca per avviare il cronometro sull'orologio), gli ultimi giri fatti
 * qui e il battito da inviare al telefono. Se c'è già un cronometro in
 * corso (sul telefono o sull'orologio) apre subito la dashboard.
 *
 * Con [EXTRA_PICK] serve a scegliere il tracciato del riquadro (tile).
 */
class MainActivity : Activity() {

    companion object {
        const val EXTRA_PICK = "pick"
        private const val PERMISSION_REQUEST = 10
    }

    private lateinit var list: LinearLayout
    private var hrChip: LinearLayout? = null
    private val pick get() = intent.getBooleanExtra(EXTRA_PICK, false)
    private val onHr: () -> Unit = { renderHr() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val side = (resources.displayMetrics.widthPixels * 0.12).toInt()
            setPadding(side, dp(30), side, dp(44))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            isVerticalScrollBarEnabled = true
            addView(list)
            requestFocus() // corona dell'orologio per scorrere
        })
        // Al primo avvio chiede subito i permessi: posizione per il
        // cronometro, sensori per il battito, notifiche per gli avvisi.
        if (savedInstanceState == null && !pick) requestMissing()
    }

    override fun onResume() {
        super.onResume()
        if (!pick && (StandaloneService.running || LiveStore.sessionActive())) return openDashboard()
        HrMonitor.addListener(onHr)
        render()
        // Tracciati aggiunti o tolti mentre l'app era chiusa; giri da consegnare.
        PhoneSync.pull(this) { runOnUiThread { if (!isFinishing) render() } }
        if (!pick) {
            PhoneSync.resend(this)
            ServerUpload.schedule(this)
        }
    }

    override fun onPause() {
        HrMonitor.removeListener(onHr)
        super.onPause()
    }

    private fun openDashboard() {
        startActivity(Intent(this, DashboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun requestMissing() {
        val missing = buildList {
            addAll(StandaloneService.missingPermissions(this@MainActivity))
            if (!HrMonitor.hasPermission(this@MainActivity)) add(Manifest.permission.BODY_SENSORS)
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), PERMISSION_REQUEST)
    }

    internal fun render() {
        list.removeAllViews()
        // Nessuna intestazione con il nome dell'app: solo il titolo della scelta del riquadro.
        if (pick) list.addView(text(getString(R.string.home_pick_tile), 13f, R.color.text_secondary).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(dp(12), 0, dp(12), 0)
        })

        val tracks = WatchStore.tracks(this)
        list.addView(header(getString(R.string.home_tracks)))
        if (tracks.isEmpty()) {
            list.addView(text(getString(R.string.home_empty), 12f, R.color.text_secondary).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(4), dp(4), dp(8))
            })
        }
        val tile = WatchStore.tilePackage(this)?.track?.id
        tracks.forEach { p ->
            list.addView(chip(
                title = p.track.name,
                subtitle = describe(p),
                icon = R.drawable.ic_flag,
                iconTint = if (pick && p.track.id == tile) R.color.better else R.color.accent,
            ) {
                if (pick) {
                    WatchStore.setTileTrack(this, p.track.id)
                    PhoneSync.refreshTile(this)
                    finish()
                } else {
                    startActivity(Intent(this, TrackActivity::class.java).putExtra(TrackActivity.EXTRA_TRACK_ID, p.track.id))
                }
            })
        }
        if (pick) return

        val laps = WatchStore.sessions(this).take(5)
        if (laps.isNotEmpty()) {
            list.addView(header(getString(R.string.home_laps)))
            laps.forEach { e ->
                val ms = e.session.result?.elapsedMs
                val sub = getString(if (e.phone) R.string.home_sync_phone else R.string.home_sync_waiting) +
                    if (e.session.remoteLapId != null) " · " + getString(R.string.track_board) else ""
                list.addView(chip(
                    title = ms?.let { WatchLink.clock(it) } ?: "—",
                    subtitle = trackName(e.session.trackId) + "\n" + (if (e.phone) "✓ " else "… ") + sub,
                    icon = 0,
                    iconTint = R.color.text_primary,
                    onClick = null,
                ))
            }
        }

        list.addView(View(this), LinearLayout.LayoutParams(1, dp(10)))
        hrChip = chip(getString(R.string.home_hr), "", 0, R.color.heart) {
            if (HrMonitor.running) HrMonitor.stop()
            else if (!HrMonitor.start(this)) requestPermissions(arrayOf(Manifest.permission.BODY_SENSORS), PERMISSION_REQUEST)
        }
        list.addView(hrChip)
        list.addView(chip(getString(R.string.open_dashboard), getString(R.string.main_hint), 0, R.color.text_primary) { openDashboard() })
        renderHr()
    }

    private fun trackName(id: String) = WatchStore.track(this, id)?.track?.name.orEmpty()

    private fun describe(p: WatchSync.TrackPackage): String {
        p.benchmark?.lap?.best?.let { return getString(R.string.track_best, WatchLink.clock(it)) }
        val type = getString(if (p.track.type == TrackType.CIRCULAR) R.string.track_circular else R.string.track_open)
        return if (p.track.splits.isEmpty()) type else type + " · " + getString(R.string.track_splits, p.track.splits.size)
    }

    private fun renderHr() {
        val c = hrChip ?: return
        @Suppress("UNCHECKED_CAST") val pair = c.tag as? Pair<TextView, TextView> ?: return
        val (title, sub) = pair
        title.text = getString(R.string.home_hr) + "  ♥ " + (HrMonitor.bpm?.toString() ?: "—")
        sub.text = getString(
            when {
                !HrMonitor.running -> R.string.start_hr
                HrMonitor.bpm != null && HrMonitor.connected -> R.string.sending
                else -> R.string.measuring
            }
        )
    }

    /* ------------------------------ Viste ------------------------------ */

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(getColor(color))
    }

    private fun header(s: String) = text(s, 12f, R.color.text_secondary).apply {
        setPadding(dp(8), dp(12), 0, dp(4))
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** Riga a pillola come i "chip" di Wear OS: icona, titolo e sottotitolo. */
    private fun chip(title: String, subtitle: String, icon: Int, iconTint: Int, onClick: (() -> Unit)?): LinearLayout =
        LinearLayout(this).also { row ->
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setBackgroundResource(R.drawable.bg_chip)
            row.minimumHeight = dp(52)
            row.setPadding(dp(14), dp(6), dp(14), dp(6))
            row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
            val iconView = TextView(this@MainActivity).apply {
                if (icon != 0) {
                    setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
                    compoundDrawableTintList = android.content.res.ColorStateList.valueOf(getColor(iconTint))
                    setPadding(0, 0, dp(8), 0)
                }
                visibility = if (icon != 0) View.VISIBLE else View.GONE
            }
            row.addView(iconView)
            val titleView = text(title, 14f, R.color.text_primary).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            val sub = text(subtitle, 11f, R.color.text_secondary).apply {
                maxLines = 3
                visibility = if (subtitle.isEmpty() && onClick == null) View.GONE else View.VISIBLE
            }
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleView)
                addView(sub)
            }
            row.tag = titleView to sub
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (onClick != null) row.setOnClickListener { onClick() } else row.isClickable = false
        }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST && HrMonitor.hasPermission(this) && hrChip != null) renderHr()
    }
}
