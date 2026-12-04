package com.gpstelemetry.app

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.materialswitch.MaterialSwitch
import com.gpstelemetry.core.TrackType

/**
 * Profilo → Smartwatch → Tracciati sull'orologio: un interruttore per
 * tracciato personale. Acceso = il tracciato (con i suoi record) è
 * sull'orologio e si può cronometrare lì, anche senza telefono.
 */
class WatchTracksActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_watch_tracks)
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        list = findViewById(R.id.wtList)
        status = findViewById(R.id.wtStatus)
        render()
        // Impostazioni aggiornate (account, veicolo, unità) per l'invio dei giri dall'orologio.
        WatchTracks.pushConfig(this)
    }

    override fun onResume() {
        super.onResume()
        WatchTracks.connected(this) { names ->
            if (isFinishing) return@connected
            status.text = if (names.isEmpty()) getString(R.string.watch_tracks_offline)
            else getString(R.string.watch_tracks_connected, names.joinToString(", "))
            status.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_watch, 0, 0, 0)
            status.compoundDrawableTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, if (names.isEmpty()) R.color.text_secondary else R.color.accent),
            )
        }
    }

    internal fun render() {
        list.removeAllViews()
        val tracks = TrackStore.listTracks(this).sortedBy { it.name.lowercase() }
        findViewById<View>(R.id.wtEmpty).visibility = if (tracks.isEmpty()) View.VISIBLE else View.GONE
        val inflater = LayoutInflater.from(this)
        tracks.forEach { t ->
            val row = inflater.inflate(R.layout.item_notify_setting, list, false)
            val on = WatchTracks.isOnWatch(this, t.id)
            row.findViewById<ImageView>(R.id.notifyIcon).setImageResource(if (on) R.drawable.ic_watch else R.drawable.ic_map)
            row.findViewById<TextView>(R.id.notifyTitle).text = t.name
            val kind = getString(if (t.type == TrackType.CIRCULAR) R.string.watch_kind_circuit else R.string.watch_kind_open) +
                " · " + getString(if (t.remoteId != null) R.string.watch_tracks_linked else R.string.watch_tracks_private)
            row.findViewById<TextView>(R.id.notifyHint).text =
                if (on) getString(R.string.watch_tracks_on, kind) else getString(R.string.watch_tracks_off)
            val sw = row.findViewById<MaterialSwitch>(R.id.notifySwitch)
            sw.isChecked = on
            sw.contentDescription = t.name
            sw.setOnCheckedChangeListener { _, checked ->
                if (checked) WatchTracks.send(this, t) else WatchTracks.remove(this, t.id)
                list.post { render() }
            }
            row.setOnClickListener { sw.toggle() }
            list.addView(row)
        }
    }
}
