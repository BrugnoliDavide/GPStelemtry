package com.gpstelemetry.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchLinkTest {
    private val lat0 = 45.0
    private val mPerDegLon = 111_320.0 * cos(lat0 * PI / 180)
    private val t0 = 1_700_000_000_000L

    private fun pt(x: Double) = LatLon(lat0, 9.0 + x / mPerDegLon)
    private fun gate(x: Double) = pt(x).let { Gate(it.lat, it.lon, 0.0, 30.0) }
    private fun fix(x: Double, t: Long) = pt(x).let { GpsSample(t = t, lat = it.lat, lon = it.lon) }

    /** Rettilineo di 1000 m: partenza a 0, P1 a 500, traguardo a 1000 (10 m/s). */
    private val track = Track(
        id = "t", name = "Rettilineo", type = TrackType.OPEN, tolerance = 10.0,
        createdAt = 0, start = gate(0.0), finish = gate(1000.0),
        splits = mutableListOf(SplitGate("P1", gate(500.0))),
        path = (0..20).map { pt(it * 50.0).let { p -> PathPoint(p.lat, p.lon) } }.toMutableList(),
    )
    /** Record: S1 48 s, S2 50 s, giro 100 s (medie 52/52/104). */
    private val bench = Sectors.Benchmark(
        listOf(Sectors.Stat(48_000, 52_000, 3), Sectors.Stat(50_000, 52_000, 3)),
        Sectors.Stat(100_000, 104_000, 3),
    )

    private fun drive(eng: TimingEngine, toX: Double) {
        var i = 0
        while (true) {
            val x = -20.0 + i * 10.0
            if (x > toX) break
            eng.feed(fix(x, t0 + i * 1000L))
            i++
        }
    }

    @Test
    fun inAttesaDellaPartenza() {
        val eng = TimingEngine(track)
        val l = WatchLink.snapshot("s1", track, eng, bench, 0.0, "km/h", t0)
        assertEquals(WatchLink.Phase.ARMED, l.phase)
        assertFalse(l.ticking)
        assertEquals(listOf(null, null), l.sectors)
        assertEquals(100_000L, l.bestLapMs)
        assertTrue(l.active)
    }

    @Test
    fun dopoIlParzialeMostraIlDeltaDelSettore() {
        val eng = TimingEngine(track)
        drive(eng, 600.0) // partenza a t0+2 s, P1 a t0+52 s: S1 = 50 s
        val now = t0 + 62_000
        val l = WatchLink.snapshot("s1", track, eng, bench, 36.0, "km/h", now)
        assertEquals(WatchLink.Phase.RUNNING, l.phase)
        assertTrue(l.ticking)
        assertEquals(60_000L, l.elapsedMs)
        assertEquals(listOf(WatchLink.Mark.BETTER, null), l.sectors) // 50 s: sotto la media, sopra il record
        assertEquals(1, l.current)
        assertEquals("S1", l.lastLabel)
        assertEquals(2_000L, l.lastDeltaMs)
        assertEquals(10_000L, l.inSectorMs)
        assertEquals(52_000L, l.sectorAvgMs)
        // L'orologio fa avanzare il tempo da solo.
        assertEquals(61_500L, WatchLink.elapsedAt(l, 5_000, 6_500))
        assertEquals(11_500f / 52_000f, WatchLink.sectorProgress(l, 5_000, 6_500))
    }

    @Test
    fun giroConclusoConRecord() {
        val eng = TimingEngine(track)
        drive(eng, 1050.0) // 100 m in 10 s → giro di 100 s, pari al record: non lo batte
        val l = WatchLink.snapshot("s1", track, eng, bench, null, "km/h", t0 + 200_000)
        assertEquals(WatchLink.Phase.FINISHED, l.phase)
        assertFalse(l.ticking)
        assertFalse(l.active)
        assertEquals(100_000L, l.elapsedMs)
        assertEquals("GIRO", l.lastLabel)
        assertEquals(0L, l.lastDeltaMs)
        assertEquals(2, l.sectors.count { it != null })
        // Senza storico il primo giro è il record.
        val first = WatchLink.snapshot("s1", track, eng, null, null, "km/h", t0 + 200_000)
        assertEquals(WatchLink.Mark.BEST, first.lastMark)
        assertNull(first.lastDeltaMs)
    }

    @Test
    fun interruzioneManuale() {
        val eng = TimingEngine(track)
        drive(eng, 300.0)
        val l = WatchLink.snapshot("s1", track, eng, bench, null, "km/h", t0 + 40_000, stopped = true)
        assertEquals(WatchLink.Phase.STOPPED, l.phase)
        assertFalse(l.ticking)
    }

    @Test
    fun codificaEDecodifica() {
        val eng = TimingEngine(track)
        drive(eng, 600.0)
        val l = WatchLink.snapshot("abc", track, eng, bench, 87.4, "mph", t0 + 62_000)
        assertEquals(l, WatchLink.decode(WatchLink.encode(l)))
        val bare = WatchLink.snapshot("abc", track, TimingEngine(track), null, null, "km/h", t0)
        assertEquals(bare, WatchLink.decode(WatchLink.encode(bare)))
        val noGps = WatchLink.snapshot("abc", track, eng, bench, null, "km/h", t0 + 63_000, gpsOff = true)
        assertTrue(WatchLink.decode(WatchLink.encode(noGps))!!.gpsOff)
        // Messaggio di una versione precedente senza il campo: GPS considerato acceso.
        val old = String(WatchLink.encode(l)).replace(",\"gpsOff\":false", "")
        assertFalse(WatchLink.decode(old.toByteArray())!!.gpsOff)
        assertNull(WatchLink.decode("non json".toByteArray()))
        assertNull(WatchLink.decode("""{"v":99}""".toByteArray()))
    }

    @Test
    fun formati() {
        assertEquals("01:23.4", WatchLink.clock(83_456))
        assertEquals("1:00:00.0", WatchLink.clock(3_600_000))
        assertEquals("−0.42", WatchLink.signed(-420))
        assertEquals("+1.30", WatchLink.signed(1_300))
    }
}
