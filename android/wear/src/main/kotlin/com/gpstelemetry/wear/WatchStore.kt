package com.gpstelemetry.wear

import android.content.Context
import com.gpstelemetry.core.Json
import com.gpstelemetry.core.Session
import com.gpstelemetry.core.SessionStatus
import com.gpstelemetry.core.WatchSync
import org.json.JSONObject
import java.io.File

/**
 * Dati salvati sull'orologio, per funzionare anche senza telefono:
 * tracciati ricevuti dal telefono (con i record), impostazioni, giri
 * cronometrati qui e il loro stato di invio.
 */
object WatchStore {
    private const val PREFS = "watch"
    private const val MAX_SESSIONS = 50

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun tracksDir(ctx: Context) = File(ctx.filesDir, "tracks").apply { mkdirs() }
    private fun sessionsDir(ctx: Context) = File(ctx.filesDir, "sessions").apply { mkdirs() }

    /* ------------------------------ Tracciati ------------------------------ */

    @Synchronized
    fun saveTrack(ctx: Context, bytes: ByteArray): WatchSync.TrackPackage? {
        val p = WatchSync.decodeTrack(bytes) ?: return null
        write(File(tracksDir(ctx), safe(p.track.id) + ".json"), bytes)
        return p
    }

    @Synchronized
    fun saveTrack(ctx: Context, p: WatchSync.TrackPackage) {
        write(File(tracksDir(ctx), safe(p.track.id) + ".json"), WatchSync.encodeTrack(p))
    }

    @Synchronized
    fun removeTrack(ctx: Context, id: String) {
        File(tracksDir(ctx), safe(id) + ".json").delete()
        if (tileTrack(ctx) == id) prefs(ctx).edit().remove("tileTrack").apply()
    }

    fun track(ctx: Context, id: String): WatchSync.TrackPackage? =
        File(tracksDir(ctx), safe(id) + ".json").takeIf { it.exists() }?.let { WatchSync.decodeTrack(it.readBytes()) }

    /** Tracciati sull'orologio, per nome. */
    fun tracks(ctx: Context): List<WatchSync.TrackPackage> =
        (tracksDir(ctx).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { WatchSync.decodeTrack(it.readBytes()) }
            .sortedBy { it.track.name.lowercase() }

    fun trackIds(ctx: Context): Set<String> =
        (tracksDir(ctx).listFiles()?.map { it.name.removeSuffix(".json") } ?: emptyList()).toSet()

    /* ---------------------------- Impostazioni ---------------------------- */

    fun config(ctx: Context): WatchSync.Config =
        prefs(ctx).getString("config", null)?.let { WatchSync.decodeConfig(it.toByteArray()) } ?: WatchSync.Config.DEFAULT

    fun saveConfig(ctx: Context, bytes: ByteArray) {
        if (WatchSync.decodeConfig(bytes) != null) prefs(ctx).edit().putString("config", String(bytes, Charsets.UTF_8)).apply()
    }

    /* ------------------------------ Riquadro ------------------------------ */

    /** Tracciato del riquadro (tile): quello scelto, altrimenti il primo. */
    fun tileTrack(ctx: Context): String? =
        prefs(ctx).getString("tileTrack", null)?.takeIf { it in trackIds(ctx) }

    fun tilePackage(ctx: Context): WatchSync.TrackPackage? =
        tileTrack(ctx)?.let { track(ctx, it) } ?: tracks(ctx).firstOrNull()

    fun setTileTrack(ctx: Context, id: String) = prefs(ctx).edit().putString("tileTrack", id).apply()

    /* -------------------------------- Giri -------------------------------- */

    /**
     * Giro cronometrato sull'orologio e dove è arrivato: [phone] il telefono
     * l'ha salvato, [server] la classifica l'ha ricevuto (o non serve inviarlo).
     */
    data class Entry(val session: Session, val phone: Boolean, val server: Boolean)

    @Synchronized
    fun saveSession(ctx: Context, s: Session, phone: Boolean = false, server: Boolean = false) {
        val o = JSONObject().put("session", Json.session(s)).put("phone", phone).put("server", server)
        write(File(sessionsDir(ctx), safe(s.id) + ".json"), o.toString().toByteArray())
        // Si tengono solo gli ultimi giri già arrivati a destinazione.
        val all = sessions(ctx)
        all.drop(MAX_SESSIONS).filter { it.phone && it.server }.forEach { File(sessionsDir(ctx), safe(it.session.id) + ".json").delete() }
    }

    fun session(ctx: Context, id: String): Entry? =
        File(sessionsDir(ctx), safe(id) + ".json").takeIf { it.exists() }?.let { parse(it) }

    /** Giri dell'orologio, dal più recente. */
    fun sessions(ctx: Context): List<Entry> =
        (sessionsDir(ctx).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .mapNotNull { parse(it) }
            .sortedByDescending { it.session.startedAt }

    @Synchronized
    fun mark(ctx: Context, id: String, phone: Boolean? = null, server: Boolean? = null, remoteLapId: String? = null) {
        val e = session(ctx, id) ?: return
        if (remoteLapId != null) e.session.remoteLapId = remoteLapId
        saveSession(ctx, e.session, phone ?: e.phone, server ?: e.server)
    }

    /** Risultati conclusi su un tracciato (per aggiornare i record senza telefono). */
    fun results(ctx: Context, trackId: String) = sessions(ctx)
        .filter { it.session.trackId == trackId && it.session.status == SessionStatus.FINISHED }
        .mapNotNull { it.session.result }

    private fun parse(f: File): Entry? = runCatching {
        val o = JSONObject(f.readText())
        Entry(Json.parseSession(o.getJSONObject("session")), o.optBoolean("phone"), o.optBoolean("server"))
    }.getOrNull()

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    private fun write(f: File, bytes: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }
}
