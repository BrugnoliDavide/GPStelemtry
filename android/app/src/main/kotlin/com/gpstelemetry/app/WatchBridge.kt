package com.gpstelemetry.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.Wearable
import com.gpstelemetry.core.Sectors
import com.gpstelemetry.core.TimingEngine
import com.gpstelemetry.core.Track
import com.gpstelemetry.core.WatchLink
import java.util.concurrent.Executors

/**
 * Collegamento con l'app Wear OS durante una sessione: all'avvio del
 * cronometro apre la dashboard sull'orologio accoppiato e le invia lo stato
 * ([WatchLink]) circa una volta al secondo e a ogni evento di gara.
 * Senza orologio (o senza l'app installata) non fa nulla.
 */
class WatchBridge(private val ctx: Context, private val sessionId: String, private val track: Track) {

    private val app = ctx.applicationContext
    private val io = Executors.newSingleThreadExecutor { Thread(it, "watch-bridge") }
    @Volatile private var nodes: List<String> = emptyList()
    private var nodesAt = 0L
    private var lastSent = 0L

    /** Apre la dashboard sull'orologio e invia il primo stato. */
    fun open(engine: TimingEngine, benchmark: () -> Sectors.Benchmark?, gpsOff: () -> Boolean) {
        refreshNodes { ids ->
            if (ids.isEmpty()) return@refreshNodes
            val helper = RemoteActivityHelper(app, io)
            val intent = Intent(Intent.ACTION_VIEW)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setData(Uri.parse(WatchLink.DASHBOARD_URI))
            // Se l'app non è installata sull'orologio la richiesta fallisce: si ignora.
            ids.forEach { id -> runCatching { helper.startRemoteActivity(intent, id) } }
            update(engine, benchmark(), null, force = true, gpsOff = gpsOff())
        }
    }

    /** Stato aggiornato: inviato al massimo una volta al secondo, subito se [force]. */
    fun update(
        engine: TimingEngine,
        benchmark: Sectors.Benchmark?,
        speedMs: Float?,
        force: Boolean = false,
        stopped: Boolean = false,
        gpsOff: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSent < 1000) return
        lastSent = now
        val speed = speedMs?.let { Units.speedValue(it * 3.6) }
        val live = WatchLink.snapshot(sessionId, track, engine, benchmark, speed, Units.speedUnit, now, stopped, gpsOff)
        send(WatchLink.encode(live))
    }

    /** Le richieste già in coda vengono completate. */
    fun close() = io.shutdown()

    private fun send(payload: ByteArray) {
        val now = System.currentTimeMillis()
        if (now - nodesAt > 30_000) refreshNodes { }
        val mc = Wearable.getMessageClient(app)
        nodes.forEach { id -> runCatching { mc.sendMessage(id, WatchLink.PATH_LIVE, payload) } }
    }

    private fun refreshNodes(then: (List<String>) -> Unit) {
        nodesAt = System.currentTimeMillis()
        runCatching {
            Wearable.getNodeClient(app).connectedNodes
                .addOnSuccessListener { list ->
                    nodes = list.map { it.id }
                    then(nodes)
                }
        }
    }
}
