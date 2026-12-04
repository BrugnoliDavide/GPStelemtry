package com.gpstelemetry.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/**
 * Protocollo telefono → orologio per la dashboard Wear OS.
 *
 * Quando sul telefono parte un cronometraggio, l'app telefono apre la
 * dashboard sull'orologio e le invia (Data Layer, percorso [PATH_LIVE])
 * un'istantanea dello stato circa una volta al secondo e a ogni evento
 * (partenza, parziale, neutralizzazione, uscita di pista, arrivo).
 * L'orologio fa avanzare il cronometro da solo tra un'istantanea e l'altra
 * ([elapsedAt]), così resta fluido anche con messaggi radi.
 */
object WatchLink {
    const val PATH_LIVE = "/gpstelemetry/live"
    const val PATH_HR = "/gpstelemetry/hr"
    /** Indirizzo con cui il telefono apre la dashboard sull'orologio. */
    const val DASHBOARD_URI = "gpstelemetry://dashboard"
    private const val VERSION = 1

    enum class Phase { ARMED, RUNNING, FINISHED, STOPPED }

    /** Esito di un settore concluso: come i colori del telefono, più le neutralizzazioni. */
    enum class Mark { BEST, BETTER, WORSE, NEUTRAL }

    data class Live(
        val sessionId: String,
        val track: String,
        val phase: Phase,
        /** Orologio del telefono al momento dell'invio. */
        val sentAt: Long,
        /** Tempo effettivo del giro all'invio (finale se concluso). */
        val elapsedMs: Long,
        /** Il cronometro sta correndo (partito, non in neutralizzazione, non concluso). */
        val ticking: Boolean,
        /** Un elemento per settore: esito se concluso, null se ancora da fare. */
        val sectors: List<Mark?>,
        /** Indice del settore in corso. */
        val current: Int,
        /** Tempo già trascorso nel settore in corso. */
        val inSectorMs: Long,
        /** Media storica del settore in corso (per la barra di avanzamento). */
        val sectorAvgMs: Long?,
        /** Ultimo tempo valutato: "S2", "N1"… oppure "GIRO" a fine giro. */
        val lastLabel: String?,
        /** Differenza dal record di quel tempo (null = primo tempo, è il record). */
        val lastDeltaMs: Long?,
        val lastMark: Mark?,
        /** Record del giro prima di questo. */
        val bestLapMs: Long?,
        val speed: Double?,
        val speedUnit: String,
        val neutral: Boolean,
        val offTrack: Boolean,
        /** Posizione (GPS) del telefono spenta: il cronometro non riceve più punti. */
        val gpsOff: Boolean = false,
    ) {
        val active: Boolean get() = phase == Phase.ARMED || phase == Phase.RUNNING
    }

    /**
     * Istantanea dello stato del cronometro. [speed] è già nell'unità
     * scelta dall'utente ([speedUnit]); [stopped] indica un'interruzione
     * manuale prima del traguardo.
     */
    fun snapshot(
        sessionId: String,
        track: Track,
        engine: TimingEngine,
        benchmark: Sectors.Benchmark?,
        speed: Double?,
        speedUnit: String,
        now: Long,
        stopped: Boolean = false,
        gpsOff: Boolean = false,
    ): Live {
        val phase = when {
            engine.state == TimingEngine.State.FINISHED -> Phase.FINISHED
            stopped -> Phase.STOPPED
            engine.state == TimingEngine.State.RUNNING -> Phase.RUNNING
            else -> Phase.ARMED
        }
        val n = Sectors.count(track.splits.size)
        val mask = Neutral.sectorMask(track.splits)
        val labels = Neutral.sectorLabels(mask)
        val elapsed = engine.elapsedMs(now)
        val total = if (phase == Phase.FINISHED) elapsed else null
        val done = Sectors.durations(engine.splitTimes, total)
        val marks = List(n) { i ->
            val d = done.getOrNull(i) ?: return@List null
            if (mask.getOrElse(i) { false }) Mark.NEUTRAL
            else Mark.valueOf(Sectors.rate(d, benchmark?.sectors?.getOrNull(i)).name)
        }
        var label: String? = null
        var delta: Long? = null
        var mark: Mark? = null
        if (phase == Phase.FINISHED) {
            label = "GIRO"
            delta = Sectors.deltaToBest(elapsed, benchmark?.lap)
            mark = Mark.valueOf(Sectors.rate(elapsed, benchmark?.lap).name)
        } else {
            val i = done.indices.lastOrNull { !mask.getOrElse(it) { false } }
            if (i != null) {
                val ref = benchmark?.sectors?.getOrNull(i)
                label = labels.getOrNull(i)
                delta = Sectors.deltaToBest(done[i], ref)
                mark = Mark.valueOf(Sectors.rate(done[i], ref).name)
            }
        }
        val current = minOf(engine.splitTimes.size, n - 1)
        return Live(
            sessionId = sessionId,
            track = track.name,
            phase = phase,
            sentAt = now,
            elapsedMs = elapsed,
            ticking = phase == Phase.RUNNING && !engine.isNeutral,
            sectors = marks,
            current = current,
            inSectorMs = if (phase == Phase.RUNNING) maxOf(0L, elapsed - (engine.splitTimes.lastOrNull()?.elapsed ?: 0L)) else 0L,
            sectorAvgMs = benchmark?.sectors?.getOrNull(current)?.avg?.takeUnless { mask.getOrElse(current) { false } },
            lastLabel = label,
            lastDeltaMs = delta,
            lastMark = mark,
            bestLapMs = benchmark?.lap?.best,
            speed = speed,
            speedUnit = speedUnit,
            neutral = engine.isNeutral && phase == Phase.RUNNING,
            offTrack = engine.isOffTrack && phase == Phase.RUNNING,
            gpsOff = gpsOff,
        )
    }

    /** Tempo da mostrare [now] (orologio locale), ricevuta l'istantanea a [receivedAt]. */
    fun elapsedAt(l: Live, receivedAt: Long, now: Long): Long =
        if (l.ticking) l.elapsedMs + maxOf(0L, now - receivedAt) else l.elapsedMs

    /** Avanzamento (0..1+) del settore in corso rispetto alla sua media. */
    fun sectorProgress(l: Live, receivedAt: Long, now: Long): Float {
        val avg = l.sectorAvgMs ?: return 0f
        if (avg <= 0 || l.phase != Phase.RUNNING) return 0f
        val inSector = l.inSectorMs + if (l.ticking) maxOf(0L, now - receivedAt) else 0L
        return inSector.toFloat() / avg
    }

    /** "01:23.4" (come il cronometro del telefono). */
    fun clock(ms: Long): String {
        val cs = (ms / 100) % 10
        val s = (ms / 1000) % 60
        val m = (ms / 60000) % 60
        val h = ms / 3600000
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d.%d", h, m, s, cs)
        else String.format(Locale.US, "%02d:%02d.%d", m, s, cs)
    }

    /** "+0.42" / "−1.30". */
    fun signed(ms: Long): String {
        val s = String.format(Locale.US, "%.2f", abs(ms) / 1000.0)
        return if (ms < 0) "−$s" else "+$s"
    }

    fun encode(l: Live): ByteArray = JSONObject().apply {
        put("v", VERSION)
        put("sid", l.sessionId)
        put("track", l.track)
        put("phase", l.phase.name)
        put("at", l.sentAt)
        put("el", l.elapsedMs)
        put("tick", l.ticking)
        put("sec", JSONArray().apply { l.sectors.forEach { put(it?.name ?: JSONObject.NULL) } })
        put("cur", l.current)
        put("inSec", l.inSectorMs)
        l.sectorAvgMs?.let { put("secAvg", it) }
        l.lastLabel?.let { put("lbl", it) }
        l.lastDeltaMs?.let { put("dlt", it) }
        l.lastMark?.let { put("mark", it.name) }
        l.bestLapMs?.let { put("best", it) }
        l.speed?.let { put("spd", it) }
        put("unit", l.speedUnit)
        put("neu", l.neutral)
        put("off", l.offTrack)
        put("gpsOff", l.gpsOff)
    }.toString().toByteArray(Charsets.UTF_8)

    /** Null se il messaggio non è leggibile (versione diversa o danneggiato). */
    fun decode(b: ByteArray): Live? = runCatching {
        val o = JSONObject(String(b, Charsets.UTF_8))
        if (o.optInt("v") != VERSION) return null
        val sec = o.optJSONArray("sec") ?: JSONArray()
        fun optLong(k: String) = if (o.has(k) && !o.isNull(k)) o.getLong(k) else null
        Live(
            sessionId = o.getString("sid"),
            track = o.optString("track"),
            phase = Phase.valueOf(o.getString("phase")),
            sentAt = o.getLong("at"),
            elapsedMs = o.getLong("el"),
            ticking = o.optBoolean("tick"),
            sectors = List(sec.length()) { i -> if (sec.isNull(i)) null else Mark.valueOf(sec.getString(i)) },
            current = o.optInt("cur"),
            inSectorMs = o.optLong("inSec"),
            sectorAvgMs = optLong("secAvg"),
            lastLabel = if (o.has("lbl")) o.getString("lbl") else null,
            lastDeltaMs = optLong("dlt"),
            lastMark = if (o.has("mark")) Mark.valueOf(o.getString("mark")) else null,
            bestLapMs = optLong("best"),
            speed = if (o.has("spd")) o.getDouble("spd") else null,
            speedUnit = o.optString("unit", "km/h"),
            neutral = o.optBoolean("neu"),
            offTrack = o.optBoolean("off"),
            gpsOff = o.optBoolean("gpsOff"),
        )
    }.getOrNull()
}
