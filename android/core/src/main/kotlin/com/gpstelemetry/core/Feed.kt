package com.gpstelemetry.core

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Notizie della community per le notifiche (POST /v1/users/me/feed): il
 * telefono le chiede da sé circa ogni 15 minuti, passando l'orologio del
 * server ricevuto l'ultima volta, e mostra una notifica per ciascuna.
 */
object Feed {

    enum class Type {
        /** Un altro pilota ha superato il tuo record su un tracciato. */
        RECORD_BEATEN,
        /** Nuovo tracciato pubblicato vicino a te. */
        NEARBY_TRACK,
        /** Un amico ha pubblicato un tracciato. */
        FRIEND_TRACK,
        /** Un amico ha fatto un nuovo record su un tracciato. */
        FRIEND_RECORD,
    }

    data class Item(
        val id: String,
        val type: Type,
        /** Null se il pilota ha il profilo privato. */
        val nickname: String?,
        val userId: String?,
        val trackId: String,
        val trackName: String,
        val timeMs: Long? = null,
        val distanceM: Double? = null,
        val at: Long = 0,
    )

    data class Page(val now: Long, val items: List<Item>)

    data class Request(
        val since: Long,
        val friends: List<Friend>,
        val lat: Double?,
        val lon: Double?,
        val radiusKm: Int,
        val types: Set<Type>,
    )

    fun body(r: Request): JSONObject = JSONObject().apply {
        put("since", r.since)
        put("friends", JSONArray().apply { r.friends.forEach { put(it.userId) } })
        if (r.lat != null && r.lon != null) {
            put("lat", r.lat)
            put("lon", r.lon)
        }
        put("radiusKm", r.radiusKm)
        put("types", JSONArray().apply { r.types.sortedBy { it.ordinal }.forEach { put(it.name) } })
    }

    fun parse(o: JSONObject): Page {
        val arr = o.optJSONArray("items") ?: JSONArray()
        val items = (0 until arr.length()).mapNotNull { i ->
            val it = arr.getJSONObject(i)
            val type = runCatching { Type.valueOf(it.getString("type")) }.getOrNull() ?: return@mapNotNull null
            val d = it.optJSONObject("driver")
            val t = it.getJSONObject("track")
            Item(
                id = it.getString("id"),
                type = type,
                nickname = d?.optString("nickname")?.takeIf { n -> n.isNotBlank() },
                userId = d?.optString("userId")?.takeIf { n -> n.isNotBlank() },
                trackId = t.getString("id"),
                trackName = t.optString("name"),
                timeMs = if (it.has("timeMs")) it.getLong("timeMs") else null,
                distanceM = if (it.has("distanceM")) it.getDouble("distanceM") else null,
                at = it.optLong("at"),
            )
        }
        return Page(o.optLong("now"), items)
    }

    /** Testo di una notifica. */
    data class Message(val title: String, val text: String)

    /**
     * Testi delle notifiche:
     *  - "NICK ha superato il tuo record"
     *  - "È stato pubblicato un nuovo tracciato in zona" · "Controlla in app"
     *  - "NICK ha pubblicato un nuovo tracciato"
     *  - "NICK ha fatto un nuovo record su TRACCIATO"
     */
    fun message(it: Item, distance: (Double) -> String = ::km): Message {
        val who = it.nickname ?: "Un pilota"
        return when (it.type) {
            Type.RECORD_BEATEN -> Message(
                "$who ha superato il tuo record",
                it.trackName + (it.timeMs?.let { t -> " · " + clock(t) } ?: ""),
            )
            Type.NEARBY_TRACK -> Message(
                "È stato pubblicato un nuovo tracciato in zona",
                "Controlla in app · " + it.trackName + (it.distanceM?.let { d -> ", a " + distance(d) } ?: ""),
            )
            Type.FRIEND_TRACK -> Message("$who ha pubblicato un nuovo tracciato", it.trackName)
            Type.FRIEND_RECORD -> Message(
                "$who ha fatto un nuovo record su ${it.trackName}",
                it.timeMs?.let { t -> "Nuovo tempo: " + clock(t) } ?: "Guarda la classifica in app",
            )
        }
    }

    /** Più tracciati in zona nello stesso controllo: una notifica sola. */
    fun nearbyGroup(items: List<Item>): Message {
        val names = items.map { it.trackName }
        val list = if (names.size <= 3) names.joinToString(", ") else names.take(3).joinToString(", ") + "…"
        return Message("Sono stati pubblicati ${items.size} nuovi tracciati in zona", "Controlla in app · $list")
    }

    fun clock(ms: Long): String = WatchLink.clock(ms)

    private fun km(m: Double): String =
        if (m < 1000) "${m.toInt()} m" else String.format(Locale.ITALY, "%.1f km", m / 1000)
}
