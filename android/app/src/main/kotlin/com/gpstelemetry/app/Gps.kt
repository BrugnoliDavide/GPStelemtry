package com.gpstelemetry.app

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.location.LocationManager
import android.provider.Settings as SystemSettings
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority

/** Stato della posizione del telefono (interruttore "Posizione"/GPS di sistema). */
object Gps {
    private const val REQUEST_ENABLE = 4711

    /** Per i test: forza lo stato senza toccare il sistema. */
    @Volatile internal var override: Boolean? = null

    fun enabled(ctx: Context): Boolean {
        override?.let { return it }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return LocationManagerCompat.isLocationEnabled(lm)
    }

    /** Filtro degli annunci di sistema quando la posizione si accende o si spegne. */
    val changes: IntentFilter
        get() = IntentFilter().apply {
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }

    /**
     * Chiede di accendere la posizione: con Google Play Services compare la
     * finestra di sistema "Attiva posizione" (un tocco), altrimenti si aprono
     * le impostazioni della posizione.
     */
    fun requestEnable(activity: Activity) {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L).build()
        val settings = LocationSettingsRequest.Builder().addLocationRequest(req).setAlwaysShow(true).build()
        runCatching {
            LocationServices.getSettingsClient(activity).checkLocationSettings(settings)
                .addOnFailureListener { e ->
                    val ok = (e as? ResolvableApiException)?.let {
                        runCatching { it.startResolutionForResult(activity, REQUEST_ENABLE) }.isSuccess
                    } ?: false
                    if (!ok) openSettings(activity)
                }
        }.onFailure { openSettings(activity) }
    }

    private fun openSettings(activity: Activity) {
        runCatching { activity.startActivity(Intent(SystemSettings.ACTION_LOCATION_SOURCE_SETTINGS)) }
    }
}

/**
 * Avviso "GPS disattivato": scheda ambra con il mirino GPS barrato che
 * pulsa e il pulsante Attiva. Compare e scompare da sola quando la
 * posizione del telefono si spegne o si accende (anche dalle impostazioni
 * rapide), con una breve animazione.
 */
class GpsOffBanner @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : LinearLayout(ctx, attrs) {

    private val pulse: View
    private var pulseAnim: ValueAnimator? = null
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = refresh(animate = true)
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundResource(R.drawable.bg_gps_banner)
        val d = resources.displayMetrics.density
        setPadding((12 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
        LayoutInflater.from(ctx).inflate(R.layout.view_gps_off, this, true)
        pulse = findViewById(R.id.gpsPulse)
        findViewById<View>(R.id.gpsOffEnable).setOnClickListener { activity()?.let { Gps.requestEnable(it) } }
        // In orizzontale lo spazio è poco: solo titolo e pulsante.
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            findViewById<View>(R.id.gpsOffText).visibility = GONE
        }
        visibility = GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!registered) {
            ContextCompat.registerReceiver(context, receiver, Gps.changes, ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }
        refresh(animate = false)
    }

    override fun onDetachedFromWindow() {
        if (registered) {
            runCatching { context.unregisterReceiver(receiver) }
            registered = false
        }
        stopPulse()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(v: Int) {
        super.onWindowVisibilityChanged(v)
        // Tornando nell'app (es. dalle impostazioni) lo stato potrebbe essere cambiato.
        if (v == VISIBLE) refresh(animate = true)
    }

    /** Mostra o nasconde l'avviso secondo lo stato attuale della posizione. */
    fun refresh(animate: Boolean) {
        val show = !Gps.enabled(context)
        val shown = visibility == VISIBLE
        if (show == shown) return
        if (show) {
            visibility = VISIBLE
            startPulse()
            if (animate) {
                alpha = 0f
                translationY = -12 * resources.displayMetrics.density
                animate().alpha(1f).translationY(0f).setDuration(220).start()
            }
        } else {
            stopPulse()
            if (animate) {
                animate().alpha(0f).setDuration(180).withEndAction { visibility = GONE; alpha = 1f }.start()
            } else {
                visibility = GONE
            }
        }
    }

    /** Richiama l'attenzione (es. tocco su Avvia con il GPS spento). */
    fun nudge() {
        val d = resources.displayMetrics.density
        ObjectAnimator.ofFloat(this, "translationX", 0f, 10 * d, -10 * d, 6 * d, -6 * d, 0f).setDuration(380).start()
    }

    private fun startPulse() {
        if (pulseAnim != null) return
        pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val f = it.animatedValue as Float
                pulse.scaleX = 0.75f + 0.35f * f
                pulse.scaleY = 0.75f + 0.35f * f
                pulse.alpha = 0.45f * (1 - f)
            }
            start()
        }
    }

    private fun stopPulse() {
        pulseAnim?.cancel()
        pulseAnim = null
    }

    private fun activity(): Activity? {
        var c = context
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}
