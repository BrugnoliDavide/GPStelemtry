package com.gpstelemetry.app

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.gpstelemetry.core.Feed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotifierTest {

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val nm get() = app.getSystemService(NotificationManager::class.java)

    private fun item(id: String, type: Feed.Type, nick: String? = "anna", track: String = "Mugello", time: Long? = 105_400) =
        Feed.Item(id, type, nick, "u", "t-$id", track, timeMs = time, distanceM = 2_500.0)

    private fun titles() = shadowOf(nm).allNotifications.map { it.extras.getString(Notification.EXTRA_TITLE) }.sortedBy { it }

    @Before
    fun permesso() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun unaNotificaPerNotiziaConITestiGiusti() {
        Notifier.post(app, listOf(
            item("1", Feed.Type.RECORD_BEATEN),
            item("2", Feed.Type.FRIEND_TRACK, nick = "luca", track = "Passo"),
            item("3", Feed.Type.FRIEND_RECORD, nick = "giorgio", track = "Kartodromo Sud"),
            item("4", Feed.Type.NEARBY_TRACK, track = "Colle"),
        ))
        assertEquals(
            listOf(
                "anna ha superato il tuo record",
                "giorgio ha fatto un nuovo record su Kartodromo Sud",
                "luca ha pubblicato un nuovo tracciato",
                "È stato pubblicato un nuovo tracciato in zona",
            ),
            titles(),
        )
        // Un canale di sistema per tipo.
        assertEquals(4, shadowOf(nm).notificationChannels.count { (it as android.app.NotificationChannel).id.startsWith("feed_") })
        val nearby = shadowOf(nm).allNotifications.first { it.channelId == "feed_nearby_track" }
        assertEquals("Controlla in app · Colle, a 2.50 km", nearby.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun piuTracciatiInZonaDiventanoUnaNotifica() {
        Notifier.post(app, (1..3).map { item("n$it", Feed.Type.NEARBY_TRACK, track = "T$it") })
        assertEquals(listOf("Sono stati pubblicati 3 nuovi tracciati in zona"), titles())
    }

    @Test
    fun senzaPermessoNiente() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Notifier.post(app, listOf(item("1", Feed.Type.RECORD_BEATEN)))
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
    }

    @Test
    fun notizieGiaMostrateNonSiRipetono() {
        FeedState.reset(app)
        assertTrue(FeedState.markSeen(app, "e1"))
        assertFalse(FeedState.markSeen(app, "e1"))
        assertTrue(FeedState.markSeen(app, "e2"))
    }

    @Test
    fun sceltaDeiTipi() {
        Feed.Type.entries.forEach { Settings.setNotify(app, it, true) }
        assertEquals(Feed.Type.entries.toSet(), Settings.notifyTypes(app))
        Settings.setNotify(app, Feed.Type.NEARBY_TRACK, false)
        assertFalse(Feed.Type.NEARBY_TRACK in Settings.notifyTypes(app))
        // La prova mostra solo i tipi attivi.
        assertTrue(Notifier.sample(app))
        assertEquals(3, shadowOf(nm).allNotifications.size)
    }
}
