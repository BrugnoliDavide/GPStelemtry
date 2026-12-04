package com.gpstelemetry.core

import org.json.JSONObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class FeedTest {

    private val json = """
        {"now": 1800000000123, "items": [
          {"id":"e1","type":"RECORD_BEATEN","driver":{"userId":"u1","nickname":"anna"},
           "track":{"id":"t1","name":"Mugello"},"timeMs":105400,"at":5},
          {"id":"e2","type":"RECORD_BEATEN","track":{"id":"t1","name":"Mugello"},"timeMs":104000,"at":6},
          {"id":"tX","type":"NEARBY_TRACK","driver":{"userId":"u2","nickname":"bruno"},
           "track":{"id":"t2","name":"Colle"},"distanceM":1240,"at":7},
          {"id":"tY","type":"FRIEND_TRACK","driver":{"userId":"u1","nickname":"anna"},"track":{"id":"t3","name":"Passo"},"at":8},
          {"id":"e3","type":"FRIEND_RECORD","driver":{"userId":"u1","nickname":"anna"},
           "track":{"id":"t1","name":"Mugello"},"timeMs":101200,"at":9},
          {"id":"z","type":"NUOVO_TIPO","track":{"id":"t9","name":"?"}}
        ]}
    """.trimIndent()

    @Test
    fun leggeLeNotizieEIgnoraITipiSconosciuti() {
        val p = Feed.parse(JSONObject(json))
        assertEquals(1800000000123, p.now)
        assertEquals(5, p.items.size)
        assertEquals("anna", p.items[0].nickname)
        assertNull(p.items[1].nickname) // pilota privato
        assertEquals(1240.0, p.items[2].distanceM)
    }

    @Test
    fun testiDelleNotifiche() {
        val m = Feed.parse(JSONObject(json)).items.map { Feed.message(it) }
        assertEquals(Feed.Message("anna ha superato il tuo record", "Mugello · 01:45.4"), m[0])
        assertEquals("Un pilota ha superato il tuo record", m[1].title)
        assertEquals(Feed.Message("È stato pubblicato un nuovo tracciato in zona", "Controlla in app · Colle, a 1,2 km"), m[2])
        assertEquals(Feed.Message("anna ha pubblicato un nuovo tracciato", "Passo"), m[3])
        assertEquals(Feed.Message("anna ha fatto un nuovo record su Mugello", "Nuovo tempo: 01:41.2"), m[4])
    }

    @Test
    fun piuTracciatiInZonaInUnaNotifica() {
        val it = Feed.Item("a", Feed.Type.NEARBY_TRACK, "x", "u", "t", "Uno")
        val g = Feed.nearbyGroup(listOf(it, it.copy(trackName = "Due"), it.copy(trackName = "Tre"), it.copy(trackName = "Quattro")))
        assertEquals("Sono stati pubblicati 4 nuovi tracciati in zona", g.title)
        assertEquals("Controlla in app · Uno, Due, Tre…", g.text)
    }

    @Test
    fun corpoDellaRichiesta() {
        val b = Feed.body(Feed.Request(42, listOf(Friend("u1", "anna")), null, null, 25,
            setOf(Feed.Type.FRIEND_RECORD, Feed.Type.RECORD_BEATEN)))
        assertEquals(42, b.getLong("since"))
        assertEquals("u1", b.getJSONArray("friends").getString(0))
        assertFalse(b.has("lat"))
        assertEquals("RECORD_BEATEN", b.getJSONArray("types").getString(0))
    }
}
