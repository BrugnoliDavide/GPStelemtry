package com.gpstelemetry.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchSyncTest {
    private val lat0 = 45.0
    private val mPerDegLon = 111_320.0 * cos(lat0 * PI / 180)
    private val t0 = 1_700_000_000_000L

    private fun pt(x: Double) = LatLon(lat0, 9.0 + x / mPerDegLon)
    private fun gate(x: Double) = pt(x).let { Gate(it.lat, it.lon, 0.0, 30.0) }

    private val track = Track(
        id = "t", name = "Rettilineo", type = TrackType.OPEN, tolerance = 10.0,
        createdAt = 0, start = gate(0.0), finish = gate(1000.0),
        splits = mutableListOf(SplitGate("P1", gate(500.0))),
        path = (0..20).map { pt(it * 50.0).let { p -> PathPoint(p.lat, p.lon) } }.toMutableList(),
        remoteId = "pub-1",
    )
    private val bench = Sectors.Benchmark(listOf(Sectors.Stat(48_000, 52_000, 3), null), Sectors.Stat(100_000, 104_000, 3))

    private fun lap(id: String, ms: Long, lapId: String? = null) = Session(
        id = id, trackId = "t", name = WatchSync.sessionName("Rettilineo", t0), startedAt = t0,
        trackType = TrackType.OPEN, trackStart = track.start, trackFinish = track.finish, trackSplits = track.splits,
        result = SessionResult(SessionStatus.FINISHED, t0 + 2_000, t0 + 2_000 + ms, ms,
            listOf(SplitTime("P1", t0 + 50_000, 48_000)), 0, 0),
        status = SessionStatus.FINISHED, vehicleType = VehicleType.MOTORCYCLE, vehicle = "CBR", remoteLapId = lapId,
    )

    @Test
    fun tracciatoERecordArrivanoUguali() {
        val p = WatchSync.decodeTrack(WatchSync.encodeTrack(WatchSync.TrackPackage(track, bench, 42)))!!
        assertEquals("Rettilineo", p.track.name)
        assertEquals("pub-1", p.track.remoteId)
        assertEquals(track.splits.size, p.track.splits.size)
        assertEquals(bench, p.benchmark)
        assertEquals(42, p.sentAt)
        assertNull(WatchSync.decodeTrack("non json".toByteArray()))
    }

    @Test
    fun impostazioni() {
        val c = WatchSync.Config("https://x/v1", "tok", "anna", true, VehicleType.MOTORCYCLE, "CBR", "mph")
        val d = WatchSync.decodeConfig(WatchSync.encodeConfig(c))!!
        assertEquals(c, d)
        assertTrue(d.canUpload)
        assertEquals(100.0, d.speed(160.9344 / 3.6), 0.001)
        // Server di prova o invio automatico spento: l'orologio non invia da sé.
        assertFalse(c.copy(serverUrl = null).canUpload)
        assertFalse(c.copy(autoPublish = false).canUpload)
        assertFalse(WatchSync.Config.DEFAULT.canUpload)
    }

    @Test
    fun giroDellOrologioMarcatoEInviabile() {
        val s = lap("w1", 99_000)
        assertTrue(s.name.endsWith("· Orologio"))
        assertTrue(WatchSync.isFromWatch(s))
        val back = WatchSync.decodeSession(WatchSync.encodeSession(s))!!
        assertEquals("w1", back.id)
        assertEquals(VehicleType.MOTORCYCLE, back.vehicleType)
        // Stesso giro inviato dall'orologio e dal telefono: richiesta identica (il server lo riconosce).
        val a = WatchSync.lapUpload(track, s)!!
        val b = WatchSync.lapUpload(track, back)!!
        assertEquals(a, b)
        assertEquals("pub-1", a.publishedTrackId)
        assertEquals(t0 + 101_000, a.setAt)
        assertNull(WatchSync.lapUpload(track.copy(remoteId = null), s))
    }

    @Test
    fun niente_doppioni_sul_telefono() {
        assertEquals(WatchSync.Merge.SAVE, WatchSync.merge(null, lap("w1", 99_000)))
        assertEquals(WatchSync.Merge.NONE, WatchSync.merge(lap("w1", 99_000), lap("w1", 99_000)))
        assertEquals(WatchSync.Merge.LAP_ID, WatchSync.merge(lap("w1", 99_000), lap("w1", 99_000, "L1")))
        assertEquals(WatchSync.Merge.NONE, WatchSync.merge(lap("w1", 99_000, "L1"), lap("w1", 99_000, "L1")))
    }

    @Test
    fun recordAggiornatiDopoUnGiroSullOrologio() {
        val b = WatchSync.withLap(track, bench, listOf(lap("w1", 99_000).result!!))
        assertEquals(99_000, b.lap!!.best)
        assertEquals(48_000, b.sectors[0]!!.best)
        assertNotNull(b.sectors[1]) // prima mancava: ora c'è il settore del giro nuovo
        assertEquals(bench, WatchSync.withLap(track, bench, emptyList()))
    }
}
