package com.gpstelemetry.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.health.services.client.HealthServices
import androidx.health.services.client.MeasureCallback
import androidx.health.services.client.MeasureClient
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DeltaDataType
import com.google.android.gms.wearable.Wearable
import com.gpstelemetry.core.HrSample
import com.gpstelemetry.core.WatchLink
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToInt

/**
 * Frequenza cardiaca dal sensore dell'orologio (Health Services, anche sui
 * Samsung Galaxy Watch 4 e successivi), inviata al telefono via Data Layer
 * (percorso [WatchLink.PATH_HR], payload "timestampMillis;bpm", ~1 Hz).
 * Unica per tutta l'app: la usano sia la schermata iniziale sia la dashboard.
 */
object HrMonitor {
    @Volatile var bpm: Int? = null
        private set
    var running = false
        private set

    private var app: Context? = null
    private var client: MeasureClient? = null
    private var nodeIds: List<String> = emptyList()
    private var lastSentT = 0L
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    /** Ogni misura con il suo istante (per il cronometro dell'orologio). */
    private val sampleListeners = CopyOnWriteArraySet<(HrSample) -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)
    fun addSampleListener(l: (HrSample) -> Unit) = sampleListeners.add(l)
    fun removeSampleListener(l: (HrSample) -> Unit) = sampleListeners.remove(l)

    fun hasPermission(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED

    private val callback = object : MeasureCallback {
        override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) = Unit

        override fun onDataReceived(data: DataPointContainer) {
            val v = data.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value?.roundToInt() ?: return
            if (v <= 0) return
            bpm = v
            val sample = HrSample(System.currentTimeMillis(), v)
            sampleListeners.forEach { it(sample) }
            main.post { listeners.forEach { it() } }
            sendToPhone(v)
        }
    }

    /** Avvia la misura (serve il permesso dei sensori). */
    fun start(ctx: Context): Boolean {
        if (running) return true
        if (!hasPermission(ctx)) return false
        val a = ctx.applicationContext
        app = a
        val c = client ?: HealthServices.getClient(a).measureClient.also { client = it }
        running = true
        refreshNodes()
        c.registerMeasureCallback(DataType.HEART_RATE_BPM, callback)
        main.post { listeners.forEach { it() } }
        return true
    }

    fun stop() {
        if (!running) return
        running = false
        bpm = null
        client?.unregisterMeasureCallbackAsync(DataType.HEART_RATE_BPM, callback)
        main.post { listeners.forEach { it() } }
    }

    /** Vero se il telefono è collegato (ultimo controllo). */
    val connected: Boolean get() = nodeIds.isNotEmpty()

    private fun refreshNodes() {
        val a = app ?: return
        Wearable.getNodeClient(a).connectedNodes.addOnSuccessListener { nodes -> nodeIds = nodes.map { it.id } }
    }

    private fun sendToPhone(v: Int) {
        val a = app ?: return
        val now = System.currentTimeMillis()
        if (now - lastSentT < 1000) return
        lastSentT = now
        if (nodeIds.isEmpty()) return refreshNodes()
        val payload = "$now;$v".toByteArray(Charsets.UTF_8)
        val mc = Wearable.getMessageClient(a)
        nodeIds.forEach { mc.sendMessage(it, WatchLink.PATH_HR, payload) }
    }
}
