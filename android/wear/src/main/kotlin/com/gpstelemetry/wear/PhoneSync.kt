package com.gpstelemetry.wear

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.wear.tiles.TileService
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.gpstelemetry.core.Session
import com.gpstelemetry.core.WatchSync
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Sincronizzazione con il telefono (Data Layer): riceve tracciati e
 * impostazioni, consegna i giri cronometrati sull'orologio. Gli elementi
 * del Data Layer restano salvati: se il telefono è lontano, arrivano quando
 * si ricollega.
 */
object PhoneSync {
    private const val TAG = "PhoneSync"

    /** Applica un elemento ricevuto (tracciato o impostazioni). Da un thread in background. */
    fun apply(ctx: Context, item: DataItem) {
        val path = item.uri.path ?: return
        when {
            path == WatchSync.PATH_CONFIG -> read(ctx, item)?.let { WatchStore.saveConfig(ctx, it) }
            path.startsWith(WatchSync.PATH_TRACKS + "/") -> read(ctx, item)?.let { WatchStore.saveTrack(ctx, it) }
            else -> return
        }
    }

    /** Elemento cancellato dal telefono: tracciato tolto dall'orologio. */
    fun deleted(ctx: Context, uri: Uri) {
        val path = uri.path ?: return
        if (path.startsWith(WatchSync.PATH_TRACKS + "/")) WatchStore.removeTrack(ctx, WatchSync.idFromPath(path))
    }

    /**
     * Rilegge tutto dal Data Layer (all'apertura dell'app): tracciati
     * aggiunti o tolti mentre il servizio non era attivo.
     */
    fun pull(ctx: Context, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        thread(name = "phone-sync") {
            runCatching {
                val items = Tasks.await(Wearable.getDataClient(app).dataItems, 20, TimeUnit.SECONDS)
                val trackIds = mutableSetOf<String>()
                try {
                    items.forEach { item ->
                        val path = item.uri.path.orEmpty()
                        if (path.startsWith(WatchSync.PATH_TRACKS + "/")) trackIds += WatchSync.idFromPath(path)
                        apply(app, item)
                    }
                } finally {
                    items.release()
                }
                (WatchStore.trackIds(app) - trackIds).forEach { WatchStore.removeTrack(app, it) }
                refreshTile(app)
            }.onFailure { Log.w(TAG, "sincronizzazione non riuscita", it) }
            done()
        }
    }

    private fun read(ctx: Context, item: DataItem): ByteArray? = runCatching {
        val asset = DataMapItem.fromDataItem(item).dataMap.getAsset(WatchSync.KEY_JSON) ?: return null
        val r = Tasks.await(Wearable.getDataClient(ctx).getFdForAsset(asset), 20, TimeUnit.SECONDS)
        r.inputStream.use { it.readBytes() }
    }.onFailure { Log.w(TAG, "elemento non leggibile: ${item.uri}", it) }.getOrNull()

    /** Consegna il giro al telefono (resta in attesa finché il telefono non risponde). */
    fun sendSession(ctx: Context, s: Session) = runCatching {
        val req = PutDataMapRequest.create(WatchSync.sessionPath(s.id)).apply {
            dataMap.putAsset(WatchSync.KEY_JSON, Asset.createFromBytes(WatchSync.encodeSession(s)))
            dataMap.putLong("at", System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(ctx.applicationContext).putDataItem(req)
            .addOnFailureListener { Log.w(TAG, "giro non consegnato", it) }
    }.onFailure { Log.w(TAG, "Data Layer non disponibile", it) }

    /** Il telefono ha salvato il giro: l'elemento non serve più. */
    fun acked(ctx: Context, sessionId: String) {
        WatchStore.mark(ctx, sessionId, phone = true)
        val uri = Uri.Builder().scheme("wear").path(WatchSync.sessionPath(sessionId)).build()
        runCatching { Wearable.getDataClient(ctx.applicationContext).deleteDataItems(uri) }
    }

    /** Giri non ancora confermati dal telefono: si riconsegnano (es. dopo un riavvio). */
    fun resend(ctx: Context) {
        WatchStore.sessions(ctx).filter { !it.phone }.forEach { sendSession(ctx, it.session) }
    }

    fun refreshTile(ctx: Context) {
        runCatching { TileService.getUpdater(ctx).requestUpdate(TrackTileService::class.java) }
    }
}
