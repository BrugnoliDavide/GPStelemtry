package com.gpstelemetry.app

import android.content.Context
import com.gpstelemetry.core.Feed
import com.gpstelemetry.core.TimeReference

/**
 * Impostazioni dell'app (oltre a tema e profilo community).
 *
 * Attive oggi: [units] (unità di misura), la voce al pilota e le notifiche
 * della community ([notify]). PREDISPOSTA: modalità della classifica. Le azioni "elimina tempi" ed "elimina
 * profilo" hanno l'interfaccia e il contratto API pronti
 * (CommunityApi.deleteAllLaps / deleteAccount, vedi docs/API.md).
 */
object Settings {
    private const val PREFS = "settings"

    /** Classifiche: solo il miglior giro di ogni pilota, o tutti i giri. */
    enum class LeaderboardMode { BEST_ONLY, ALL_LAPS }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /* ------------------------------ Server ------------------------------ */

    /**
     * Server di prova: la community simulata sul telefono invece del server
     * vero (utile per provare senza toccare i dati reali).
     */
    fun useTestServer(ctx: Context) = prefs(ctx).getBoolean("testServer", false)

    fun setUseTestServer(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("testServer", v).apply()

    /* --------------------------- Unità di misura ------------------------- */

    fun units(ctx: Context): UnitSystem = runCatching {
        UnitSystem.valueOf(prefs(ctx).getString("units", null) ?: UnitSystem.METRIC.name)
    }.getOrDefault(UnitSystem.METRIC)

    /** Riferimento dei tempi per il cronometro dal vivo: personali, community o entrambi. */
    fun timeReference(ctx: Context): TimeReference.Mode = runCatching {
        TimeReference.Mode.valueOf(prefs(ctx).getString("timeReference", null) ?: TimeReference.Mode.PERSONAL.name)
    }.getOrDefault(TimeReference.Mode.PERSONAL)

    fun setTimeReference(ctx: Context, m: TimeReference.Mode) =
        prefs(ctx).edit().putString("timeReference", m.name).apply()

    fun setUnits(ctx: Context, u: UnitSystem) {
        prefs(ctx).edit().putString("units", u.name).apply()
        Units.system = u
    }

    /** Carica il sistema scelto (all'avvio dell'app). */
    fun applyUnits(ctx: Context) {
        Units.system = units(ctx)
    }

    /* ---------------------------- Notifiche ------------------------------ */

    /**
     * Notifiche della community, una per tipo ([Feed.Type]): le controlla
     * [FeedWorker] circa ogni 15 minuti. Tutte attive di serie.
     */
    fun notify(ctx: Context, type: Feed.Type): Boolean = prefs(ctx).getBoolean(notifyKey(type), true)

    fun setNotify(ctx: Context, type: Feed.Type, v: Boolean) {
        prefs(ctx).edit().putBoolean(notifyKey(type), v).apply()
        FeedWorker.schedule(ctx)
    }

    /** Tipi di notifica attivi. */
    fun notifyTypes(ctx: Context): Set<Feed.Type> = Feed.Type.entries.filter { notify(ctx, it) }.toSet()

    private fun notifyKey(type: Feed.Type) = when (type) {
        Feed.Type.RECORD_BEATEN -> "notifyRecordBeaten" // chiave già usata dalla versione predisposta
        Feed.Type.NEARBY_TRACK -> "notifyNearbyTracks"
        Feed.Type.FRIEND_TRACK -> "notifyFriendTracks"
        Feed.Type.FRIEND_RECORD -> "notifyFriendRecords"
    }

    /** Raggio della "zona" per i nuovi tracciati (km). */
    val NEARBY_RADII = listOf(10, 25, 50, 100)
    fun nearbyRadiusKm(ctx: Context) = prefs(ctx).getInt("nearbyRadiusKm", 25)
    fun setNearbyRadiusKm(ctx: Context, km: Int) = prefs(ctx).edit().putInt("nearbyRadiusKm", km).apply()

    /* --------------------------- Voce al pilota -------------------------- */

    /** Lettura vocale dei tempi di settore e giro (attiva di serie). */
    fun voiceEnabled(ctx: Context) = prefs(ctx).getBoolean("voiceEnabled", true)
    fun setVoiceEnabled(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("voiceEnabled", v).apply()

    /** Lettura delle note vocali del tracciato al passaggio (attiva di serie). */
    fun voiceNotes(ctx: Context) = prefs(ctx).getBoolean("voiceNotes", true)
    fun setVoiceNotes(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("voiceNotes", v).apply()

    /** Apre la dashboard sullo smartwatch Wear OS quando parte il cronometro. */
    fun watchDashboard(ctx: Context) = prefs(ctx).getBoolean("watchDashboard", true)
    fun setWatchDashboard(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("watchDashboard", v).apply()

    /** Motore della voce: neurale (Piper, da scaricare) o sintesi di sistema. */
    enum class VoiceEngine { NEURAL, SYSTEM }

    fun voiceEngine(ctx: Context): VoiceEngine = runCatching {
        VoiceEngine.valueOf(prefs(ctx).getString("voiceEngine", null) ?: VoiceEngine.NEURAL.name)
    }.getOrDefault(VoiceEngine.NEURAL)

    fun setVoiceEngine(ctx: Context, e: VoiceEngine) = prefs(ctx).edit().putString("voiceEngine", e.name).apply()

    /** Voce di sistema scelta (nome del motore TTS); null = femminile italiana automatica. */
    fun voiceName(ctx: Context): String? = prefs(ctx).getString("voiceName", null)
    fun setVoiceName(ctx: Context, name: String?) = prefs(ctx).edit().putString("voiceName", name).apply()

    /* ----------------------- Tutorial e avvertenze ----------------------- */

    /** Vero dopo che l'utente ha completato il tutorial (e accettato le avvertenze). */
    fun tutorialDone(ctx: Context) = prefs(ctx).getBoolean("tutorialDone", false)

    /** Registra il completamento del tutorial e l'accettazione delle avvertenze. */
    fun setTutorialDone(ctx: Context, done: Boolean) {
        val e = prefs(ctx).edit().putBoolean("tutorialDone", done)
        if (done) e.putLong("disclaimerAcceptedAt", System.currentTimeMillis())
        e.apply()
    }

    /** Quando sono state accettate le avvertenze d'uso (0 = mai). */
    fun disclaimerAcceptedAt(ctx: Context) = prefs(ctx).getLong("disclaimerAcceptedAt", 0L)

    /* ---------------------------- Classifiche ---------------------------- */

    /** Modalità delle classifiche (predisposta: oggi si mostra il miglior giro). */
    fun leaderboardMode(ctx: Context): LeaderboardMode = runCatching {
        LeaderboardMode.valueOf(prefs(ctx).getString("leaderboardMode", null) ?: LeaderboardMode.BEST_ONLY.name)
    }.getOrDefault(LeaderboardMode.BEST_ONLY)

    fun setLeaderboardMode(ctx: Context, m: LeaderboardMode) =
        prefs(ctx).edit().putString("leaderboardMode", m.name).apply()
}
