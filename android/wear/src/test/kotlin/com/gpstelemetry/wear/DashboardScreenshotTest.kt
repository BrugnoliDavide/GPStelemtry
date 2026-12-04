package com.gpstelemetry.wear

import android.Manifest
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.gpstelemetry.core.WatchLink
import com.gpstelemetry.core.WatchLink.Mark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Dashboard dell'orologio su un quadrante rotondo da 454 px (Galaxy Watch,
 * Pixel Watch): salva i PNG in wear/build/screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w227dp-h227dp-round-xhdpi")
class DashboardScreenshotTest {

    private val outDir = File("build/screenshots").apply { mkdirs() }

    private fun live(
        phase: WatchLink.Phase,
        elapsed: Long,
        sectors: List<Mark?>,
        current: Int = 0,
        label: String? = null,
        delta: Long? = null,
        mark: Mark? = null,
        neutral: Boolean = false,
        gpsOff: Boolean = false,
        speed: Double? = 0.0,
    ) = WatchLink.Live(
        sessionId = "s1", track = "Autodromo del Mugello", phase = phase, sentAt = 0,
        elapsedMs = elapsed, ticking = false, sectors = sectors, current = current,
        inSectorMs = 21_000, sectorAvgMs = 34_000, lastLabel = label, lastDeltaMs = delta,
        lastMark = mark, bestLapMs = 112_840, speed = speed, speedUnit = "km/h",
        neutral = neutral, offTrack = false, gpsOff = gpsOff,
    )

    private fun withHr(bpm: Int?) {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        if (bpm != null) shadowOf(app).grantPermissions(Manifest.permission.BODY_SENSORS)
        else shadowOf(app).denyPermissions(Manifest.permission.BODY_SENSORS)
        val cls = HrMonitor::class.java
        // Misura "già in corso": la dashboard non avvia il sensore vero.
        cls.getDeclaredField("running").apply { isAccessible = true }.setBoolean(HrMonitor, bpm != null)
        cls.getDeclaredField("bpm").apply { isAccessible = true }.set(HrMonitor, bpm)
    }

    private fun shoot(name: String, l: WatchLink.Live?, bpm: Int? = 142): DashboardActivity {
        withHr(bpm)
        if (l != null) LiveStore.update(l, SystemClock.elapsedRealtime()) else LiveStore.clear()
        val a = Robolectric.buildActivity(DashboardActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        a.render()
        shot(a, name)
        return a
    }

    @Test
    fun inAttesaDelTelefono() {
        val a = shoot("w1-attesa-telefono", null, bpm = null)
        assertEquals("IN ATTESA DEL TELEFONO", a.findViewById<TextView>(R.id.tvStatus).text)
    }

    @Test
    fun prontoAlVia() {
        shoot("w2-pronto", live(WatchLink.Phase.ARMED, 0, listOf(null, null, null)))
    }

    @Test
    fun inCorsaSettore2() {
        val a = shoot("w3-settore", live(WatchLink.Phase.RUNNING, 58_400, listOf(Mark.BETTER, null, null),
            current = 1, label = "S1", delta = -420, mark = Mark.BETTER, speed = 143.0))
        assertEquals("00:58.4", a.findViewById<TextView>(R.id.tvClock).text)
        assertEquals("SETTORE 2 / 3", a.findViewById<TextView>(R.id.tvStatus).text)
        assertEquals("S1  −0.42", a.findViewById<TextView>(R.id.tvDelta).text)
    }

    @Test
    fun neutralizzazione() {
        shoot("w4-neutralizzazione", live(WatchLink.Phase.RUNNING, 75_100, listOf(Mark.WORSE, Mark.NEUTRAL, null, null),
            current = 1, label = "S1", delta = 1_310, mark = Mark.WORSE, neutral = true, speed = 48.0))
    }

    @Test
    fun nuovoRecord() {
        val a = shoot("w5-record", live(WatchLink.Phase.FINISHED, 111_960, listOf(Mark.BEST, Mark.BETTER, Mark.BEST),
            current = 2, label = "GIRO", delta = -880, mark = Mark.BEST, speed = null))
        assertEquals("NUOVO RECORD", a.findViewById<TextView>(R.id.tvStatus).text)
        assertEquals("Giro  −0.88", a.findViewById<TextView>(R.id.tvDelta).text)
    }

    @Test
    fun gpsDelTelefonoSpento() {
        val a = shoot("w6-gps-spento", live(WatchLink.Phase.RUNNING, 64_200, listOf(Mark.BETTER, null, null),
            current = 1, label = "S1", delta = -420, mark = Mark.BETTER, speed = null, gpsOff = true))
        assertEquals("GPS SPENTO", a.findViewById<TextView>(R.id.tvStatus).text)
        assertEquals(View.VISIBLE, a.findViewById<TextView>(R.id.tvHint).visibility)
    }

    /** Disegna l'activity e maschera il cerchio del quadrante. */
    private fun shot(activity: Activity, name: String) {
        val root: View = activity.window.decorView
        val w = activity.resources.displayMetrics.widthPixels
        val h = activity.resources.displayMetrics.heightPixels
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        root.draw(c)
        val outside = Path().apply {
            fillType = Path.FillType.INVERSE_EVEN_ODD
            addCircle(w / 2f, h / 2f, minOf(w, h) / 2f, Path.Direction.CW)
        }
        c.drawPath(outside, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(40, 40, 40) })
        val f = File(outDir, "$name.png")
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(f.length() > 0)
    }
}
