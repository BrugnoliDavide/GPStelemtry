package com.gpstelemetry.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.gpstelemetry.core.Feed

/**
 * Notifiche della community. Un canale di sistema per tipo, così ognuno si
 * può regolare anche dalle impostazioni di Android (suono, vibrazione…).
 * Toccando la notifica si apre il tracciato; più tracciati in zona nello
 * stesso controllo diventano una notifica sola che apre Esplora.
 */
object Notifier {

    private fun channelId(t: Feed.Type) = "feed_" + t.name.lowercase()

    private fun channelName(t: Feed.Type) = when (t) {
        Feed.Type.RECORD_BEATEN -> R.string.notif_ch_record_beaten
        Feed.Type.NEARBY_TRACK -> R.string.notif_ch_nearby
        Feed.Type.FRIEND_TRACK -> R.string.notif_ch_friend_tracks
        Feed.Type.FRIEND_RECORD -> R.string.notif_ch_friend_records
    }

    private fun icon(t: Feed.Type) = when (t) {
        Feed.Type.RECORD_BEATEN -> R.drawable.ic_timer
        Feed.Type.NEARBY_TRACK -> R.drawable.ic_map
        Feed.Type.FRIEND_TRACK -> R.drawable.ic_group
        Feed.Type.FRIEND_RECORD -> R.drawable.ic_trophy
    }

    /** Si possono mostrare notifiche (permesso concesso e non bloccate nel sistema)? */
    fun canPost(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    }

    private fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        Feed.Type.entries.forEach { t ->
            if (nm.getNotificationChannel(channelId(t)) == null) {
                val importance = if (t == Feed.Type.NEARBY_TRACK) NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_HIGH
                nm.createNotificationChannel(NotificationChannel(channelId(t), ctx.getString(channelName(t)), importance))
            }
        }
    }

    /** Mostra le notizie nuove: una notifica ciascuna, i tracciati in zona raggruppati. */
    fun post(ctx: Context, items: List<Feed.Item>) {
        if (items.isEmpty() || !canPost(ctx)) return
        ensureChannels(ctx)
        val (nearby, others) = items.partition { it.type == Feed.Type.NEARBY_TRACK }
        others.forEach { show(ctx, it.type, it.id, Feed.message(it, ::distance), openTrack(ctx, it.trackId)) }
        when (nearby.size) {
            0 -> Unit
            1 -> nearby[0].let { show(ctx, it.type, it.id, Feed.message(it, ::distance), openTrack(ctx, it.trackId)) }
            else -> show(ctx, Feed.Type.NEARBY_TRACK, "nearby-" + nearby.first().id, Feed.nearbyGroup(nearby), openExplore(ctx))
        }
    }

    /** Un esempio per tipo attivo, per vedere come appaiono (Profilo → Notifiche). */
    fun sample(ctx: Context): Boolean {
        if (!canPost(ctx)) return false
        ensureChannels(ctx)
        val now = System.currentTimeMillis()
        val samples = listOf(
            Feed.Item("demo-1", Feed.Type.RECORD_BEATEN, "marta_rc", null, "", "Autodromo del Mugello", timeMs = 112_840),
            Feed.Item("demo-2", Feed.Type.NEARBY_TRACK, "luca", null, "", "Salita del Passo", distanceM = 4_300.0),
            Feed.Item("demo-3", Feed.Type.FRIEND_TRACK, "giorgio", null, "", "Kartodromo Sud"),
            Feed.Item("demo-4", Feed.Type.FRIEND_RECORD, "marta_rc", null, "", "Circuito del Lago", timeMs = 61_380),
        ).filter { Settings.notify(ctx, it.type) }
        samples.forEach { show(ctx, it.type, it.id + now, Feed.message(it, ::distance), openExplore(ctx)) }
        return samples.isNotEmpty()
    }

    private fun show(ctx: Context, type: Feed.Type, key: String, m: Feed.Message, tap: PendingIntent) {
        val n = NotificationCompat.Builder(ctx, channelId(type))
            .setSmallIcon(icon(type))
            .setColor(ContextCompat.getColor(ctx, R.color.accent))
            .setContentTitle(m.title)
            .setContentText(m.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(m.text))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(if (type == Feed.Type.NEARBY_TRACK) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(key.hashCode(), n)
        } catch (_: SecurityException) {
            // permesso revocato nel frattempo
        }
    }

    private fun openTrack(ctx: Context, trackId: String): PendingIntent {
        val i = Intent(ctx, PublishedTrackActivity::class.java)
            .putExtra(PublishedTrackActivity.EXTRA_ID, trackId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(ctx, trackId.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun openExplore(ctx: Context): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_EXPLORE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(ctx, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun distance(m: Double): String = Units.dist(m)
}
