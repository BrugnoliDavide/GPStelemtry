package com.gpstelemetry.wear

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.gpstelemetry.core.CommunityJson
import com.gpstelemetry.core.Json
import com.gpstelemetry.core.SessionStatus
import com.gpstelemetry.core.WatchSync
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Invio dei giri dell'orologio alla classifica DIRETTAMENTE dall'orologio
 * (Wi-Fi, LTE o la connessione del telefono), in parallelo alla consegna
 * al telefono, che lo invierà anche lui: il server riconosce lo stesso giro
 * e non lo conta due volte. Se manca la rete riprova WorkManager.
 */
object ServerUpload {
    private const val TAG = "ServerUpload"
    private const val WORK = "watch-lap-upload"

    enum class Outcome { DONE, RETRY, SKIP }

    /** Programma l'invio dei giri in sospeso (appena c'è rete). */
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        if (pending(app).isEmpty()) return
        runCatching {
            val req = OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(app).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, req)
        }.onFailure { Log.w(TAG, "WorkManager non disponibile", it) }
    }

    private fun pending(ctx: Context) = WatchStore.sessions(ctx).filter { !it.server }

    /** Invia tutti i giri in sospeso; true se qualcuno va ritentato. */
    fun drain(ctx: Context): Boolean {
        var retry = false
        for (e in pending(ctx)) {
            when (upload(ctx, e.session.id)) {
                Outcome.RETRY -> retry = true
                else -> Unit
            }
        }
        return retry
    }

    /** Un giro: inviato, da ritentare o da non inviare (lo farà il telefono). */
    fun upload(ctx: Context, sessionId: String): Outcome {
        val e = WatchStore.session(ctx, sessionId) ?: return Outcome.SKIP
        val s = e.session
        if (e.server) return Outcome.DONE
        val cfg = WatchStore.config(ctx)
        val track = WatchStore.track(ctx, s.trackId)?.track
        val lap = track?.let { WatchSync.lapUpload(it, s) }
        if (s.status != SessionStatus.FINISHED || lap == null || !cfg.canUpload) {
            // Tracciato non collegato alla community, invio spento o nessun
            // account sull'orologio: decide il telefono quando riceve il giro.
            WatchStore.mark(ctx, sessionId, server = true)
            return Outcome.SKIP
        }
        val url = URL(cfg.serverUrl!!.trimEnd('/') + "/tracks/" + lap.publishedTrackId + "/laps")
        return try {
            val c = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer ${cfg.token}")
            }
            c.outputStream.use { it.write(CommunityJson.lap(lap).toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val body = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            c.disconnect()
            when {
                code in 200..299 -> {
                    // lapId nullo: più lento del record, il server tiene il record.
                    val lapId = runCatching { Json.optStr(JSONObject(body), "lapId") }.getOrNull()
                    WatchStore.mark(ctx, sessionId, server = true, remoteLapId = lapId)
                    // Il telefono saprà che il giro è già in classifica.
                    if (lapId != null) WatchStore.session(ctx, sessionId)?.let { PhoneSync.sendSession(ctx, it.session) }
                    Outcome.DONE
                }
                code == 429 || code >= 500 -> Outcome.RETRY
                else -> {
                    // Rifiutato (token scaduto, tracciato tolto…): ci riprova il telefono.
                    Log.w(TAG, "giro $sessionId rifiutato ($code): $body")
                    WatchStore.mark(ctx, sessionId, server = true)
                    Outcome.SKIP
                }
            }
        } catch (x: IOException) {
            Outcome.RETRY
        }
    }
}

/** Lavoro in background di [ServerUpload]. */
class UploadWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result =
        if (ServerUpload.drain(applicationContext)) Result.retry() else Result.success()
}
