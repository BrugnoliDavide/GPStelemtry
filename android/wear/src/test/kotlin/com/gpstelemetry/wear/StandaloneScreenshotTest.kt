package com.gpstelemetry.wear

import android.app.Activity
import android.content.Intent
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
import com.gpstelemetry.core.Gate
import com.gpstelemetry.core.Sectors
import com.gpstelemetry.core.Session
import com.gpstelemetry.core.SessionResult
import com.gpstelemetry.core.SessionStatus
import com.gpstelemetry.core.SplitGate
import com.gpstelemetry.core.Track
import com.gpstelemetry.core.TrackType
import com.gpstelemetry.core.WatchLink
import com.gpstelemetry.core.WatchLink.Mark
import com.gpstelemetry.core.WatchSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Schermate dell'uso senza telefono (tracciati, AVVIA, dashboard con STOP)
 * su un quadrante rotondo da 454 px: PNG in wear/build/screenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w227dp-h227dp-round-xhdpi")
class StandaloneScreenshotTest {

    private val outDir = File("build/screenshots").apply { mkdirs() }
    private val ctx get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun track(id: String, name: String, type: TrackType, splits: Int, remote: String? = null) = Track(
        id = id, name = name, type = type, tolerance = 10.0, createdAt = 0,
        start = Gate(45.0, 9.0), finish = if (type == TrackType.OPEN) Gate(45.01, 9.0) else null,
        splits = MutableList(splits) { SplitGate("P${it + 1}", Gate(45.0 + it * 0.001, 9.0)) },
        remoteId = remote,
    )

    @Before
    fun seed() {
        ctx.filesDir.resolve("tracks").deleteRecursively()
        ctx.filesDir.resolve("sessions").deleteRecursively()
        LiveStore.clear()
        val bench = Sectors.Benchmark(listOf(Sectors.Stat(37_100, 38_000, 4), Sectors.Stat(36_900, 38_000, 4), Sectors.Stat(38_840, 40_000, 4)),
            Sectors.Stat(112_840, 116_000, 4))
        WatchStore.saveTrack(ctx, WatchSync.TrackPackage(track("mugello", "Autodromo del Mugello", TrackType.CIRCULAR, 2, "pub-1"), bench, 1))
        WatchStore.saveTrack(ctx, WatchSync.TrackPackage(track("passo", "Salita del Passo", TrackType.OPEN, 3), null, 1))
        WatchStore.saveTrack(ctx, WatchSync.TrackPackage(track("kart", "Kartodromo Sud", TrackType.CIRCULAR, 0), null, 1))
        fun lap(id: String, trackId: String, ms: Long, at: Long, lapId: String?) = Session(
            id = id, trackId = trackId, name = WatchSync.sessionName("x", at), startedAt = at,
            trackType = TrackType.CIRCULAR, trackStart = Gate(45.0, 9.0), trackFinish = null, trackSplits = emptyList(),
            result = SessionResult(SessionStatus.FINISHED, at, at + ms, ms, emptyList(), 0, 0),
            status = SessionStatus.FINISHED, remoteLapId = lapId,
        )
        WatchStore.saveSession(ctx, lap("a", "mugello", 111_960, 2_000, "L1"), phone = true, server = true)
        WatchStore.saveSession(ctx, lap("b", "passo", 245_300, 1_000, null), phone = false, server = true)
    }

    @Test
    fun elencoDeiTracciati() {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        a.render()
        shot(a, "w7-tracciati")
        // Scorrendo: ultimi giri e battito.
        val scroll = a.window.decorView.findViewById<View>(android.R.id.content).let { (it as android.view.ViewGroup).getChildAt(0) as android.widget.ScrollView }
        layout(a)
        scroll.scrollTo(0, scroll.getChildAt(0).height / 2)
        shot(a, "w8-ultimi-giri", relayout = false)
    }

    @Test
    fun avviaUnTracciato() {
        val a = Robolectric.buildActivity(TrackActivity::class.java,
            Intent(ctx, TrackActivity::class.java).putExtra(TrackActivity.EXTRA_TRACK_ID, "mugello")).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        shot(a, "w9-avvia")
        WatchStore.setTileTrack(ctx, "mugello")
        assertEquals("mugello", WatchStore.tilePackage(ctx)!!.track.id)
    }

    @Test
    fun sceltaDelRiquadro() {
        WatchStore.setTileTrack(ctx, "passo")
        val a = Robolectric.buildActivity(MainActivity::class.java,
            Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_PICK, true)).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        a.render()
        shot(a, "w10-scegli-riquadro")
    }

    @Test
    fun dashboardDelCronometroDellOrologio() {
        val l = WatchLink.Live(
            sessionId = "s1", track = "Autodromo del Mugello", phase = WatchLink.Phase.RUNNING, sentAt = 0,
            elapsedMs = 58_400, ticking = false, sectors = listOf(Mark.BEST, null, null), current = 1,
            inSectorMs = 21_000, sectorAvgMs = 38_000, lastLabel = "S1", lastDeltaMs = -310,
            lastMark = Mark.BEST, bestLapMs = 112_840, speed = 131.0, speedUnit = "km/h",
            neutral = false, offTrack = false,
        )
        LiveStore.update(l, SystemClock.elapsedRealtime(), local = true)
        val a = Robolectric.buildActivity(DashboardActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        a.render()
        val stop = a.findViewById<TextView>(R.id.btnStop)
        assertEquals(View.VISIBLE, stop.visibility)
        assertEquals("STOP", stop.text)
        shot(a, "w11-orologio-in-corsa")
        LiveStore.update(l.copy(phase = WatchLink.Phase.FINISHED, elapsedMs = 111_960, lastLabel = "GIRO", lastDeltaMs = -880,
            sectors = listOf(Mark.BEST, Mark.BETTER, Mark.BEST)), SystemClock.elapsedRealtime(), local = true)
        a.render()
        assertEquals("CHIUDI", stop.text)
        shot(a, "w12-orologio-fine")
        // Sessione del telefono: niente STOP sull'orologio.
        LiveStore.update(l, SystemClock.elapsedRealtime())
        a.render()
        assertEquals(View.GONE, stop.visibility)
    }

    private fun layout(activity: Activity) {
        val root: View = activity.window.decorView
        val w = activity.resources.displayMetrics.widthPixels
        val h = activity.resources.displayMetrics.heightPixels
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
    }

    /** Disegna l'activity e maschera il cerchio del quadrante. */
    private fun shot(activity: Activity, name: String, relayout: Boolean = true) {
        if (relayout) layout(activity)
        val root: View = activity.window.decorView
        val w = root.width
        val h = root.height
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
