package com.gpstelemetry.app

import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.gpstelemetry.core.Session
import com.gpstelemetry.core.WatchSync
import java.util.concurrent.TimeUnit

/**
 * Riceve i giri cronometrati sull'orologio (anche ad app chiusa) e li salva
 * tra le sessioni, marcati "· Orologio" come le registrazioni importate.
 * Se l'orologio non li ha già messi in classifica, li invia il telefono:
 * lo stesso giro arrivato due volte non crea doppioni ([WatchSync.merge]).
 */
class WatchSessionService : WearableListenerService() {

    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { e ->
            val path = e.dataItem.uri.path.orEmpty()
            if (e.type != DataEvent.TYPE_CHANGED || !path.startsWith(WatchSync.PATH_SESSIONS + "/")) return@forEach
            val node = e.dataItem.uri.host
            val bytes = runCatching {
                val asset = DataMapItem.fromDataItem(e.dataItem).dataMap.getAsset(WatchSync.KEY_JSON) ?: return@forEach
                Tasks.await(Wearable.getDataClient(this).getFdForAsset(asset), 20, TimeUnit.SECONDS).inputStream.use { it.readBytes() }
            }.onFailure { Log.w(TAG, "giro dell'orologio non leggibile", it) }.getOrNull() ?: return@forEach
            val s = WatchSync.decodeSession(bytes) ?: return@forEach
            receive(s)
            if (node != null) {
                Wearable.getMessageClient(this).sendMessage(node, WatchSync.PATH_SESSION_ACK, s.id.toByteArray(Charsets.UTF_8))
            }
        }
    }

    private fun receive(incoming: Session) {
        val app = applicationContext
        val existing = TrackStore.getSession(app, incoming.id)
        when (WatchSync.merge(existing, incoming)) {
            WatchSync.Merge.SAVE -> {
                // Tracciato tolto dal telefono nel frattempo: il giro si tiene comunque.
                TrackStore.saveSession(app, incoming)
                if (incoming.remoteLapId == null) ResultPublisher.autoSubmit(app, incoming.id)
                // Nuovo giro: record aggiornati anche sull'orologio.
                WatchTracks.refresh(app, incoming.trackId)
            }
            WatchSync.Merge.LAP_ID -> {
                existing!!.remoteLapId = incoming.remoteLapId
                TrackStore.saveSession(app, existing)
                LapQueue.remove(app, existing.id)
            }
            WatchSync.Merge.NONE -> Unit
        }
    }

    companion object {
        private const val TAG = "WatchSessionService"
    }
}
