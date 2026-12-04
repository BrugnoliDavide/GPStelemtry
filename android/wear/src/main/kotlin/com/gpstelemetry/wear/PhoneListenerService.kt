package com.gpstelemetry.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.gpstelemetry.core.WatchLink
import com.gpstelemetry.core.WatchSync

/**
 * Riceve dal telefono lo stato del cronometro (anche con l'app chiusa),
 * i tracciati e le impostazioni per l'uso senza telefono e la conferma dei
 * giri consegnati.
 * Di norma il telefono apre già la dashboard; se all'avvio di una nuova
 * sessione la dashboard non compare, la apre questo servizio e, se il
 * sistema non lo consente, mostra una notifica a tutto schermo che la apre.
 */
class PhoneListenerService : WearableListenerService() {

    companion object {
        private const val CHANNEL_ID = "session"
        const val NOTIF_ID = 7
        /** Ultima sessione per cui si è già aperta la dashboard. */
        @Volatile private var launchedFor: String? = null

        fun cancelNotice(ctx: Context) {
            (ctx.getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID)
        }
    }

    /** Tracciati e impostazioni dal telefono (anche ad app chiusa). */
    override fun onDataChanged(events: DataEventBuffer) {
        var changed = false
        events.forEach { e ->
            when (e.type) {
                DataEvent.TYPE_CHANGED -> PhoneSync.apply(this, e.dataItem).also { changed = true }
                DataEvent.TYPE_DELETED -> PhoneSync.deleted(this, e.dataItem.uri).also { changed = true }
            }
        }
        if (changed) PhoneSync.refreshTile(this)
    }

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == WatchSync.PATH_SESSION_ACK) {
            PhoneSync.acked(this, String(event.data, Charsets.UTF_8))
            return
        }
        if (event.path != WatchLink.PATH_LIVE) return
        // Cronometro dell'orologio in corso: ha la precedenza sullo schermo.
        if (StandaloneService.running) return
        val live = WatchLink.decode(event.data) ?: return
        LiveStore.update(live)
        if (!live.active) {
            cancelNotice(this)
            return
        }
        if (launchedFor == live.sessionId) return
        launchedFor = live.sessionId
        // Il telefono apre la dashboard da sé: si interviene solo se dopo
        // un attimo non è ancora in primo piano.
        val app = applicationContext
        Handler(Looper.getMainLooper()).postDelayed({
            if (!LiveStore.dashboardVisible && LiveStore.sessionActive()) open(app, live)
        }, 1500)
    }

    private fun open(ctx: Context, live: WatchLink.Live) {
        val intent = Intent(ctx, DashboardActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runCatching { ctx.startActivity(intent) }
        val nm = ctx.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, ctx.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_HIGH))
        }
        val pi = PendingIntent.getActivity(ctx, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(ctx.getString(R.string.notif_started))
            .setContentText(live.track)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .setAutoCancel(true)
            .setCategory(android.app.Notification.CATEGORY_STOPWATCH)
            .build()
        runCatching { nm.notify(NOTIF_ID, n) } // senza permesso notifiche: si ignora
    }
}
