package com.gpstelemetry.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimeReferenceTest {

    private fun e(lap: Long, sectors: List<Long>, type: VehicleType? = VehicleType.MOTORCYCLE) =
        LeaderboardEntry(rank = 0, driver = "x", lapMs = lap, sectorsMs = sectors, setAt = 0, vehicleType = type)

    /** Tre piloti, due parziali (3 settori); il secondo settore di uno è neutralizzato (0). */
    private val board = listOf(
        e(100_000, listOf(30_000, 35_000, 35_000)),
        e(110_000, listOf(33_000, 0, 37_000)),
        e(120_000, listOf(36_000, 41_000, 43_000), VehicleType.KART),
    )

    private val personal = Sectors.Benchmark(
        listOf(Sectors.Stat(32_000, 34_000, 5), Sectors.Stat(36_000, 38_000, 5), null),
        Sectors.Stat(104_000, 108_000, 5),
    )

    @Test
    fun mediaERecordDeiPilotiInClassifica() {
        val c = TimeReference.community(board, 2)!!
        assertEquals(Sectors.Stat(100_000, 110_000, 3), c.lap)
        assertEquals(Sectors.Stat(30_000, 33_000, 3), c.sectors[0])
        assertEquals(Sectors.Stat(35_000, 38_000, 2), c.sectors[1]) // lo 0 non conta
        assertNull(TimeReference.community(emptyList(), 2))
    }

    @Test
    fun filtroPerCategoriaPronto() {
        assertEquals(120_000, TimeReference.community(board, 2, VehicleType.KART)!!.lap!!.best)
        // Nessuno nella categoria: tutti i piloti.
        assertEquals(100_000, TimeReference.community(board, 2, VehicleType.CAR)!!.lap!!.best)
    }

    @Test
    fun senzaCommunitySiUsanoITempiPersonali() {
        val r = TimeReference.Refs(TimeReference.Mode.BOTH, personal, null)
        assertEquals(TimeReference.Mode.PERSONAL, r.effective)
        assertNull(r.secondary)
        assertNull(r.sector(0, 31_000).communityRating)
    }

    @Test
    fun treRiferimenti() {
        val c = TimeReference.community(board, 2)!!
        // S1 in 31 s: record personale (32) battuto, record community (30) no, media community 33.
        val p = TimeReference.Refs(TimeReference.Mode.PERSONAL, personal, c).sector(0, 31_000)
        assertEquals(Sectors.Rating.BEST, p.rating)
        assertEquals(-1_000L, p.delta)
        val k = TimeReference.Refs(TimeReference.Mode.COMMUNITY, personal, c).sector(0, 31_000)
        assertEquals(Sectors.Rating.BETTER, k.rating)
        assertEquals(1_000L, k.delta)
        val b = TimeReference.Refs(TimeReference.Mode.BOTH, personal, c).sector(0, 31_000)
        assertEquals(Sectors.Rating.BEST, b.rating)
        assertEquals(Sectors.Rating.BETTER, b.communityRating)
        assertEquals(1_000L, b.communityDelta)
        assertFalse(b.absoluteBest)
        assertTrue(TimeReference.Refs(TimeReference.Mode.BOTH, personal, c).sector(0, 29_500).absoluteBest)
    }

    @Test
    fun voce() {
        val c = TimeReference.community(board, 2)!!
        fun say(mode: TimeReference.Mode, ms: Long) = Speech.sector(2, null, ms, TimeReference.Refs(mode, personal, c).sector(0, ms))
        assertEquals("Settore 2 completato in 31 secondi. Settore viola! 1 secondo meglio del record.", say(TimeReference.Mode.PERSONAL, 31_000))
        assertEquals("Settore 2 completato in 31 secondi. 1 secondo più lento del record della community.", say(TimeReference.Mode.COMMUNITY, 31_000))
        assertEquals(
            "Settore 2 completato in 31 secondi. Settore viola! 1 secondo meglio del tuo record. 1 secondo più lento del record della community.",
            say(TimeReference.Mode.BOTH, 31_000),
        )
        assertEquals(
            "Settore 2 completato in 29,5 secondi. Primo tempo in assoluto! 5 decimi meglio del record della community.",
            say(TimeReference.Mode.BOTH, 29_500),
        )
        assertEquals("Settore 2 completato in 30 secondi. Pari al record della community.", say(TimeReference.Mode.COMMUNITY, 30_000))
        // Giro.
        val lap = TimeReference.Refs(TimeReference.Mode.BOTH, personal, c).lap(106_000)
        assertEquals("Giro completato in 1 minuto e 46 secondi. 2 secondi più lento del tuo record. 6 secondi più lento del record della community.",
            Speech.lap(106_000, lap))
    }
}
