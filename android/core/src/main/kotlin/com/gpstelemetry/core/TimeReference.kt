package com.gpstelemetry.core

/**
 * RIFERIMENTO DEI TEMPI per il cronometro dal vivo: con cosa si confronta un
 * settore (o il giro) per calcolare il distacco e il colore.
 *  - [Mode.PERSONAL]  i propri giri salvati (come sempre);
 *  - [Mode.COMMUNITY] la classifica del tracciato: record di ogni pilota;
 *  - [Mode.BOTH]      tutti e due: il riquadro del settore è diviso, sopra
 *                     i colori personali e sotto quelli della community.
 *
 * Della community il server conserva il giro record di ogni pilota con i
 * suoi settori: "media" è la media di quei record, "migliore" il record del
 * tracciato. Senza community (tracciato non in classifica, nessun giro,
 * niente rete) si usano i tempi personali.
 */
object TimeReference {

    enum class Mode { PERSONAL, COMMUNITY, BOTH }

    /**
     * Riferimenti della community dai record dei piloti in classifica.
     * [category] filtra per tipo di veicolo; null = tutti i piloti (per ora
     * sempre: il filtro è pronto ma non ancora nelle impostazioni). Se nella
     * categoria non c'è nessuno, si usano tutti.
     */
    fun community(entries: List<LeaderboardEntry>, splitCount: Int, category: VehicleType? = null): Sectors.Benchmark? {
        val pool = category?.let { c -> entries.filter { it.vehicleType == c }.ifEmpty { null } } ?: entries
        val valid = pool.filter { it.lapMs > 0 }
        if (valid.isEmpty()) return null
        val n = Sectors.count(splitCount)
        // I settori neutralizzati valgono 0: non hanno tempo, restano senza riferimento.
        val sectors = List(n) { i ->
            stat(valid.filter { it.sectorsMs.size == n }.mapNotNull { e -> e.sectorsMs[i].takeIf { it > 0 } })
        }
        return Sectors.Benchmark(sectors, stat(valid.map { it.lapMs }))
    }

    private fun stat(v: List<Long>): Sectors.Stat? =
        if (v.isEmpty()) null else Sectors.Stat(v.min(), v.sum() / v.size, v.size)

    /** Riferimenti da usare con [mode], dati quelli personali e (se ci sono) quelli della community. */
    data class Refs(val mode: Mode, val personal: Sectors.Benchmark, val community: Sectors.Benchmark?) {
        /** Modo effettivo: senza community si torna ai tempi personali. */
        val effective: Mode get() = if (community == null) Mode.PERSONAL else mode

        /** Riferimento principale: colori pieni, avanzamento del settore, distacco singolo. */
        val primary: Sectors.Benchmark get() = if (effective == Mode.COMMUNITY) community!! else personal

        /** Riferimento della metà inferiore (solo con [Mode.BOTH]). */
        val secondary: Sectors.Benchmark? get() = if (effective == Mode.BOTH) community else null

        fun sector(i: Int, ms: Long) = judge(ms, primary.sectors.getOrNull(i), secondary?.sectors?.getOrNull(i))
        fun lap(ms: Long) = judge(ms, primary.lap, secondary?.lap)

        private fun judge(ms: Long, p: Sectors.Stat?, c: Sectors.Stat?) = Judgement(
            mode = effective,
            rating = Sectors.rate(ms, p),
            delta = Sectors.deltaToBest(ms, p),
            communityRating = if (effective == Mode.BOTH) Sectors.rate(ms, c) else null,
            communityDelta = if (effective == Mode.BOTH) Sectors.deltaToBest(ms, c) else null,
        )
    }

    /**
     * Valutazione di un tempo. [rating]/[delta] sono rispetto al riferimento
     * principale (personale, o community con [Mode.COMMUNITY]); con
     * [Mode.BOTH] [communityRating]/[communityDelta] sono quelli della community.
     */
    data class Judgement(
        val mode: Mode,
        val rating: Sectors.Rating,
        val delta: Long?,
        val communityRating: Sectors.Rating?,
        val communityDelta: Long?,
    ) {
        /** Viola su tutti e due: meglio del proprio record e del record della community. */
        val absoluteBest: Boolean
            get() = mode == Mode.BOTH && rating == Sectors.Rating.BEST && communityDelta != null && communityDelta < 0
    }
}
