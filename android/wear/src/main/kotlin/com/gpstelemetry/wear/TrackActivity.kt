package com.gpstelemetry.wear

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.gpstelemetry.core.TrackType
import com.gpstelemetry.core.WatchLink

/**
 * Un tracciato sull'orologio: record e pulsante AVVIA per il cronometro
 * senza telefono. Con [EXTRA_AUTOSTART] (tocco sul riquadro) parte subito,
 * chiedendo prima i permessi se mancano.
 */
class TrackActivity : Activity() {

    companion object {
        const val EXTRA_TRACK_ID = "trackId"
        const val EXTRA_AUTOSTART = "autostart"
        private const val PERMISSION_REQUEST = 12
    }

    private val trackId get() = intent.getStringExtra(EXTRA_TRACK_ID).orEmpty()
    private lateinit var tileButton: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = WatchStore.track(this, trackId) ?: return finish()
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        col.addView(TextView(this).apply {
            text = p.track.name
            textSize = 15f
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(getColor(R.color.text_primary))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        val type = getString(if (p.track.type == TrackType.CIRCULAR) R.string.track_circular else R.string.track_open)
        col.addView(TextView(this).apply {
            text = p.benchmark?.lap?.best?.let { getString(R.string.track_best, WatchLink.clock(it)) } ?: getString(R.string.track_no_best)
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(getColor(if (p.benchmark?.lap != null) R.color.best else R.color.text_secondary))
        })
        col.addView(TextView(this).apply {
            text = if (p.track.splits.isEmpty()) type else type + " · " + getString(R.string.track_splits, p.track.splits.size)
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.text_secondary))
        })
        col.addView(TextView(this).apply {
            text = getString(R.string.track_start)
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.on_neutral))
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setCompoundDrawablesRelativeWithIntrinsicBounds(0, R.drawable.ic_play, 0, 0)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.on_neutral))
            setBackgroundResource(R.drawable.bg_start)
            setPadding(0, dp(10), 0, 0)
            setOnClickListener { tryStart() }
        }, LinearLayout.LayoutParams(dp(84), dp(84)).apply { topMargin = dp(10); bottomMargin = dp(8) })
        tileButton = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.text_primary))
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnClickListener {
                WatchStore.setTileTrack(this@TrackActivity, trackId)
                PhoneSync.refreshTile(this@TrackActivity)
                renderTile()
            }
        }
        col.addView(tileButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        renderTile()
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0xFF000000.toInt())
            addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        })

        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_AUTOSTART, false)) tryStart()
    }

    private fun renderTile() {
        tileButton.text = getString(if (WatchStore.tileTrack(this) == trackId) R.string.track_tile_set else R.string.track_tile)
    }

    private fun tryStart() {
        if (StandaloneService.running) return openDashboard()
        if (LiveStore.sessionActive() && !LiveStore.local) {
            Toast.makeText(this, R.string.start_phone_busy, Toast.LENGTH_SHORT).show()
            return openDashboard()
        }
        val missing = StandaloneService.missingPermissions(this).toMutableList()
        if (!HrMonitor.hasPermission(this)) missing += Manifest.permission.BODY_SENSORS
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        if (missing.isNotEmpty()) return requestPermissions(missing.toTypedArray(), PERMISSION_REQUEST)
        if (!StandaloneService.locationEnabled(this)) {
            Toast.makeText(this, R.string.start_location_off, Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            return
        }
        StandaloneService.start(this, trackId)
        finish()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != PERMISSION_REQUEST) return
        // Il battito è facoltativo: senza la posizione invece non si cronometra.
        if (StandaloneService.missingPermissions(this).isEmpty()) tryStartAfterPermissions()
        else Toast.makeText(this, R.string.start_need_location, Toast.LENGTH_LONG).show()
    }

    private fun tryStartAfterPermissions() {
        if (!StandaloneService.locationEnabled(this)) {
            Toast.makeText(this, R.string.start_location_off, Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            return
        }
        StandaloneService.start(this, trackId)
        finish()
    }

    private fun openDashboard() {
        startActivity(Intent(this, DashboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
