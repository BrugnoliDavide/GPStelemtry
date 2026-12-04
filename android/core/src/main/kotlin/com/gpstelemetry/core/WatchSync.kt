package com.gpstelemetry.core

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * OROLOGIO AUTONOMO: tracciati, impostazioni e giri scambiati tra telefono
 * e orologio con il Data Layer (DataClient: gli elementi restano salvati e
 * arrivano anche se i due dispositivi si ricollegano più tardi).
 *
 *  - telefono → orologio: un elemento per tracciato ([PATH_TRACKS]/id) con
 *    il tracciato e i suoi record (per i colori dei settori), più le
 *    impostazioni ([PATH_CONFIG]: account, server, veicolo, unità).
 *  - orologio → telefono: un elemento per giro cronometrato sull'orologio
 *    ([PATH_SESSIONS]/id). Il telefono lo salva tra le sessioni come le
 *    registrazioni importate ("· Orologio") e risponde con [PATH_SESSION_ACK].
 *
 * INVIO ALLA CLASSIFICA, a due strade in parallelo: l'orologio prova da sé
 * (Wi-Fi/LTE o la rete del telefono) e lo fa anche il telefono quando
 * riceve il giro. Non ci sono doppioni:
 *  - il giro ha lo stesso id sull'orologio e sul telefono ([merge]);
 *  - il server riconosce lo stesso giro (stesso tempo, stesso istante,
 *    stessa categoria) e restituisce lo stesso risultato senza salvarlo due
 *    volte né mandare due notifiche.
 */
object WatchSync {
    const val PATH_TRACKS = "/gpstelemetry/tracks"
    const val PATH_CONFIG = "/gpstelemetry/config"
    const val PATH_SESSIONS = "/gpstelemetry/sessions"
    /** Messaggio telefono → orologio: giro ricevuto e salvato (payload: id). */
    const val PATH_SESSION_ACK = "/gpstelemetry/session-ack"
    /** Chiave dell'Asset con il JSON (i tracciati possono superare i 100 KB di un elemento). */
    const val KEY_JSON = "json"
    /** Marchio dei giri cronometrati dall'orologio (come "· Garmin" per gli import). */
    const val SOURCE = "Orologio"

    fun trackPath(id: String) = "$PATH_TRACKS/$id"
    fun sessionPath(id: String) = "$PATH_SESSIONS/$id"
    fun idFromPath(path: String) = path.substringAfterLast('/')

    /* ------------------------------ Tracciati ------------------------------ */

    /** Tracciato inviato all'orologio, con i record per i colori dei settori. */
    data class TrackPackage(val track: Track, val benchmark: Sectors.Benchmark?, val sentAt: Long)

    fun encodeTrack(p: TrackPackage): ByteArray = JSONObject()
        .put("v", 1)
        .put("track", Json.track(p.track))
        .put("bench", p.benchmark?.let { benchmark(it) } ?: JSONObject.NULL)
        .put("at", p.sentAt)
        .toString().toByteArray(Charsets.UTF_8)

    fun decodeTrack(bytes: ByteArray): TrackPackage? = runCatching {
        val o = JSONObject(String(bytes, Charsets.UTF_8))
        TrackPackage(
            Json.parseTrack(o.getJSONObject("track")),
            o.optJSONObject("bench")?.let { parseBenchmark(it) },
            o.optLong("at"),
        )
    }.getOrNull()

    private fun stat(s: Sectors.Stat) = JSONObject().put("best", s.best).put("avg", s.avg).put("n", s.count)
    private fun parseStat(o: JSONObject) = Sectors.Stat(o.getLong("best"), o.getLong("avg"), o.optInt("n", 1))

    fun benchmark(b: Sectors.Benchmark): JSONObject = JSONObject()
        .put("sectors", JSONArray().apply { b.sectors.forEach { put(it?.let { s -> stat(s) } ?: JSONObject.NULL) } })
        .put("lap", b.lap?.let { stat(it) } ?: JSONObject.NULL)

    fun parseBenchmark(o: JSONObject): Sectors.Benchmark {
        val a = o.optJSONArray("sectors") ?: JSONArray()
        return Sectors.Benchmark(
            List(a.length()) { i -> a.optJSONObject(i)?.let { parseStat(it) } },
            o.optJSONObject("lap")?.let { parseStat(it) },
        )
    }

    /**
     * Record aggiornati dopo un giro fatto sull'orologio, senza aspettare il
     * telefono: il giro entra nella storia del tracciato.
     */
    fun withLap(track: Track, old: Sectors.Benchmark?, history: List<SessionResult>): Sectors.Benchmark =
        if (history.isEmpty()) old ?: Sectors.Benchmark.empty(Sectors.count(track.splits.size))
        else Sectors.benchmark(history, track.splits.size).let { fresh ->
            // Il telefono conosce anche i giri vecchi: si tiene il migliore dei due.
            if (old == null) fresh
            else Sectors.Benchmark(
                List(maxOf(fresh.sectors.size, old.sectors.size)) { i -> better(old.sectors.getOrNull(i), fresh.sectors.getOrNull(i)) },
                better(old.lap, fresh.lap),
            )
        }

    private fun better(a: Sectors.Stat?, b: Sectors.Stat?): Sectors.Stat? = when {
        a == null -> b
        b == null -> a
        else -> Sectors.Stat(minOf(a.best, b.best), a.avg, a.count + b.count)
    }

    /* ---------------------------- Impostazioni ---------------------------- */

    /**
     * Impostazioni copiate dal telefono. Senza [serverUrl] (server di prova
     * o nessun account) l'orologio non invia da sé: ci pensa il telefono.
     */
    data class Config(
        val serverUrl: String?,
        val token: String?,
        val nickname: String?,
        /** Invio automatico dei giri alla classifica (come sul telefono). */
        val autoPublish: Boolean,
        val vehicleType: VehicleType?,
        val vehicle: String?,
        /** "km/h" oppure "mph". */
        val speedUnit: String,
    ) {
        val canUpload: Boolean get() = autoPublish && !serverUrl.isNullOrBlank() && !token.isNullOrBlank()

        /** Velocità nell'unità scelta, da m/s. */
        fun speed(ms: Double): Double = if (speedUnit == "mph") ms * 3.6 / 1.609344 else ms * 3.6

        companion object {
            val DEFAULT = Config(null, null, null, true, null, null, "km/h")
        }
    }

    fun encodeConfig(c: Config): ByteArray = JSONObject()
        .put("v", 1)
        .put("server", c.serverUrl ?: JSONObject.NULL)
        .put("token", c.token ?: JSONObject.NULL)
        .put("nick", c.nickname ?: JSONObject.NULL)
        .put("auto", c.autoPublish)
        .put("vehicleType", c.vehicleType?.name ?: JSONObject.NULL)
        .put("vehicle", c.vehicle ?: JSONObject.NULL)
        .put("unit", c.speedUnit)
        .toString().toByteArray(Charsets.UTF_8)

    fun decodeConfig(bytes: ByteArray): Config? = runCatching {
        val o = JSONObject(String(bytes, Charsets.UTF_8))
        Config(
            serverUrl = Json.optStr(o, "server"),
            token = Json.optStr(o, "token"),
            nickname = Json.optStr(o, "nick"),
            autoPublish = o.optBoolean("auto", true),
            vehicleType = VehicleType.parse(Json.optStr(o, "vehicleType")),
            vehicle = Json.optStr(o, "vehicle"),
            speedUnit = o.optString("unit", "km/h"),
        )
    }.getOrNull()

    /* -------------------------------- Giri -------------------------------- */

    /** Nome della sessione cronometrata sull'orologio. */
    fun sessionName(trackName: String, startedAt: Long): String =
        "$trackName — ${SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY).format(Date(startedAt))} · $SOURCE"

    fun isFromWatch(s: Session) = s.name.endsWith("· $SOURCE")

    fun encodeSession(s: Session): ByteArray = Json.session(s).toString().toByteArray(Charsets.UTF_8)

    fun decodeSession(bytes: ByteArray): Session? =
        runCatching { Json.parseSession(JSONObject(String(bytes, Charsets.UTF_8))) }.getOrNull()

    /** Cosa fare di un giro arrivato dall'orologio, dato quello già salvato con lo stesso id. */
    enum class Merge {
        /** Nuovo: si salva (e si invia alla classifica se serve). */
        SAVE,
        /** Già salvato, ma l'orologio l'ha inviato alla classifica: si copia l'id remoto. */
        LAP_ID,
        /** Già salvato e niente di nuovo. */
        NONE,
    }

    fun merge(existing: Session?, incoming: Session): Merge = when {
        existing == null -> Merge.SAVE
        existing.remoteLapId == null && incoming.remoteLapId != null -> Merge.LAP_ID
        else -> Merge.NONE
    }

    /** Giro da inviare alla classifica del tracciato collegato, se si può. */
    fun lapUpload(track: Track, s: Session): LapSubmission? =
        track.remoteId?.let { CommunityJson.lapFromSession(it, s) }
}
