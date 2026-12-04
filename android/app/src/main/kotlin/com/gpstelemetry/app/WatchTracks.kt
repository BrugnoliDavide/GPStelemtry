package com.gpstelemetry.app

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.gpstelemetry.core.Track
import com.gpstelemetry.core.WatchSync
import kotlin.concurrent.thread

/**
 * Tracciati mandati all'orologio per il cronometro senza telefono
 * ([WatchSync]): ognuno è un elemento del Data Layer con i record del
 * tracciato, che l'orologio riceve anche se ora non è collegato. Insieme
 * vanno le impostazioni (account, veicolo, unità) per l'invio dei giri.
 */
object WatchTracks {
    private const val TAG = "WatchTracks"
    private const val PREFS = "watch_tracks"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Tracciati sull'orologio (come li ricorda il telefono). */
    fun ids(ctx: Context): Set<String> = prefs(ctx).getStringSet("ids", emptySet())!!.toSet()

    fun isOnWatch(ctx: Context, id: String) = id in ids(ctx)

    private fun setIds(ctx: Context, ids: Set<String>) = prefs(ctx).edit().putStringSet("ids", ids).apply()

    /** Manda (o aggiorna) il tracciato sull'orologio, con i record attuali. */
    fun send(ctx: Context, track: Track) {
        val app = ctx.applicationContext
        setIds(app, ids(app) + track.id)
        thread(name = "watch-track") {
            runCatching {
                val pkg = WatchSync.TrackPackage(track, TrackStore.benchmark(app, track), System.currentTimeMillis())
                val req = PutDataMapRequest.create(WatchSync.trackPath(track.id)).apply {
                    dataMap.putAsset(WatchSync.KEY_JSON, Asset.createFromBytes(WatchSync.encodeTrack(pkg)))
                    dataMap.putLong("at", pkg.sentAt)
                }.asPutDataRequest().setUrgent()
                Wearable.getDataClient(app).putDataItem(req)
                pushConfig(app)
            }.onFailure { Log.w(TAG, "tracciato non inviato all'orologio", it) }
        }
    }

    /** Toglie il tracciato dall'orologio. */
    fun remove(ctx: Context, id: String) {
        val app = ctx.applicationContext
        setIds(app, ids(app) - id)
        runCatching { Wearable.getDataClient(app).deleteDataItems(uri(WatchSync.trackPath(id))) }
            .onFailure { Log.w(TAG, "tracciato non tolto dall'orologio", it) }
    }

    /** Tracciato modificato o nuovi record: se è sull'orologio, si aggiorna. */
    fun refresh(ctx: Context, trackId: String) {
        if (!isOnWatch(ctx, trackId)) return
        val t = TrackStore.getTrack(ctx, trackId) ?: return remove(ctx, trackId)
        send(ctx, t)
    }

    /**
     * Impostazioni per l'orologio: senza un account sul server vero
     * l'orologio non invia i giri da sé (ci pensa il telefono).
     */
    fun pushConfig(ctx: Context) {
        val app = ctx.applicationContext
        if (ids(app).isEmpty()) return
        runCatching {
            if (!Community.isReady) Community.connect(app)
            val acc = Profile.account(app)
            val real = Community.api.let { !it.isMock && it.isAvailable }
            val (type, model) = Profile.vehicleForNewSession(app)
            val cfg = WatchSync.Config(
                serverUrl = if (real && acc != null) Community.SERVER_URL else null,
                token = if (real) acc?.token else null,
                nickname = acc?.nickname,
                autoPublish = Profile.autoPublishResults(app),
                vehicleType = type,
                vehicle = model,
                speedUnit = Units.speedUnit,
            )
            val req = PutDataMapRequest.create(WatchSync.PATH_CONFIG).apply {
                dataMap.putAsset(WatchSync.KEY_JSON, Asset.createFromBytes(WatchSync.encodeConfig(cfg)))
            }.asPutDataRequest()
            Wearable.getDataClient(app).putDataItem(req)
        }.onFailure { Log.w(TAG, "impostazioni non inviate all'orologio", it) }
    }

    /** Orologi collegati ora (nome), per la schermata del telefono. */
    fun connected(ctx: Context, callback: (List<String>) -> Unit) {
        runCatching {
            Wearable.getNodeClient(ctx.applicationContext).connectedNodes
                .addOnSuccessListener { nodes -> callback(nodes.map { it.displayName }) }
                .addOnFailureListener { callback(emptyList()) }
        }.onFailure { callback(emptyList()) }
    }

    private fun uri(path: String): Uri = Uri.Builder().scheme("wear").path(path).build()
}
