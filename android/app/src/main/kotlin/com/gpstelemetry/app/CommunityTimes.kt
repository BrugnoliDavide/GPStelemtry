package com.gpstelemetry.app

import android.content.Context
import android.util.Log
import com.gpstelemetry.core.Sectors
import com.gpstelemetry.core.TimeReference
import com.gpstelemetry.core.Track
import com.gpstelemetry.core.WatchSync
import org.json.JSONObject

/**
 * Tempi della community di un tracciato in classifica, per il riferimento
 * dei tempi del cronometro ([TimeReference]). Si scaricano prima del giro
 * e restano salvati: senza rete si usano quelli dell'ultima volta.
 */
object CommunityTimes {
    private const val PREFS = "community_times"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Ultimi riferimenti salvati per il tracciato, se ci sono. */
    fun cached(ctx: Context, track: Track): Sectors.Benchmark? {
        val id = track.remoteId ?: return null
        val raw = prefs(ctx).getString(key(id, track), null) ?: return null
        return runCatching { WatchSync.parseBenchmark(JSONObject(raw)) }.getOrNull()
    }

    /**
     * Riferimenti aggiornati dal server (o, senza rete, quelli salvati).
     * Null se il tracciato non è in classifica o nessuno ha ancora un tempo.
     * Il callback arriva su un thread in background.
     */
    fun load(ctx: Context, track: Track, callback: (Sectors.Benchmark?) -> Unit) {
        val app = ctx.applicationContext
        val id = track.remoteId ?: return callback(null)
        if (!Community.isReady) Community.connect(app)
        runCatching {
            Community.api.leaderboard(id, Profile.account(app), null) { r ->
                r.onSuccess { entries ->
                    val b = TimeReference.community(entries, track.splits.size)
                    val e = prefs(app).edit()
                    if (b != null) e.putString(key(id, track), WatchSync.benchmark(b).toString()) else e.remove(key(id, track))
                    e.apply()
                    callback(b)
                }.onFailure {
                    Log.w("CommunityTimes", "tempi della community non disponibili", it)
                    callback(cached(app, track))
                }
            }
        }.onFailure { callback(cached(app, track)) }
    }

    /** I settori dipendono dai parziali: se cambiano, i vecchi riferimenti non valgono. */
    private fun key(id: String, track: Track) = "$id/${track.splits.size}"
}
