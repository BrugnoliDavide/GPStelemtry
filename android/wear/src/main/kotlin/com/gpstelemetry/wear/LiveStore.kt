package com.gpstelemetry.wear

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.gpstelemetry.core.WatchLink
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Ultimo stato del cronometro ricevuto dal telefono. I tempi locali sono in
 * [SystemClock.elapsedRealtime] (non cambiano se si sposta l'ora dell'orologio).
 */
object LiveStore {
    /** Oltre questo silenzio il telefono si considera non raggiungibile. */
    const val STALE_MS = 5_000L

    @Volatile var live: WatchLink.Live? = null
        private set
    @Volatile var receivedAt: Long = 0L
        private set
    /** L'ultimo stato viene dal cronometro dell'orologio, non dal telefono. */
    @Volatile var local: Boolean = false
        private set
    /** Vero mentre la dashboard è in primo piano. */
    @Volatile var dashboardVisible = false

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun update(l: WatchLink.Live, now: Long = SystemClock.elapsedRealtime(), local: Boolean = false) {
        this.local = local
        live = l
        receivedAt = now
        main.post { listeners.forEach { it() } }
    }

    /** Nessuna sessione ricevuta (per i test). */
    internal fun clear() {
        live = null
        receivedAt = 0L
        local = false
    }

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    /** Sessione in corso sul telefono (aggiornata di recente). */
    fun sessionActive(now: Long = SystemClock.elapsedRealtime()): Boolean =
        live?.active == true && now - receivedAt < 30_000

    fun stale(now: Long = SystemClock.elapsedRealtime()): Boolean =
        live?.active == true && now - receivedAt > STALE_MS
}
