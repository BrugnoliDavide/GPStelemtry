package com.gpstelemetry.wear

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView

/**
 * Schermata iniziale dell'app Wear OS: misura della frequenza cardiaca da
 * inviare al telefono ([HrMonitor]) e accesso alla dashboard. Se sul
 * telefono c'è già un cronometraggio in corso apre subito la dashboard.
 *
 * Di norma non serve aprirla: quando parte il cronometro sul telefono la
 * dashboard si apre da sola e avvia anche il battito.
 */
class MainActivity : Activity() {

    companion object {
        private const val PERMISSION_REQUEST = 10
    }

    private lateinit var bpmText: TextView
    private lateinit var statusText: TextView
    private lateinit var btnToggle: Button
    private val onHr: () -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        bpmText = findViewById(R.id.bpmText)
        statusText = findViewById(R.id.statusText)
        btnToggle = findViewById(R.id.btnToggle)

        btnToggle.setOnClickListener {
            if (HrMonitor.running) HrMonitor.stop() else requestAndStart()
        }
        findViewById<Button>(R.id.btnDashboard).setOnClickListener { openDashboard() }

        // Al primo avvio chiede subito i permessi: così la dashboard, quando
        // si aprirà da sola, potrà misurare il battito e avvisare.
        if (savedInstanceState == null) requestMissing(startAfter = false)
    }

    override fun onResume() {
        super.onResume()
        if (LiveStore.sessionActive()) return openDashboard()
        HrMonitor.addListener(onHr)
        render()
    }

    override fun onPause() {
        HrMonitor.removeListener(onHr)
        super.onPause()
    }

    private fun openDashboard() {
        startActivity(Intent(this, DashboardActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private var startAfterPermission = false

    private fun requestAndStart() {
        if (HrMonitor.start(this)) return render()
        requestMissing(startAfter = true)
    }

    private fun requestMissing(startAfter: Boolean) {
        val missing = buildList {
            if (!HrMonitor.hasPermission(this@MainActivity)) add(Manifest.permission.BODY_SENSORS)
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isEmpty()) return
        startAfterPermission = startAfter
        requestPermissions(missing.toTypedArray(), PERMISSION_REQUEST)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != PERMISSION_REQUEST) return
        if (!HrMonitor.hasPermission(this)) {
            if (startAfterPermission) statusText.text = getString(R.string.no_permission)
            return
        }
        if (startAfterPermission) HrMonitor.start(this)
        render()
    }

    private fun render() {
        bpmText.text = HrMonitor.bpm?.toString() ?: "--"
        btnToggle.text = getString(if (HrMonitor.running) R.string.stop_hr else R.string.start_hr)
        statusText.text = getString(
            when {
                !HrMonitor.running -> R.string.idle
                HrMonitor.bpm != null && HrMonitor.connected -> R.string.sending
                else -> R.string.measuring
            }
        )
    }
}
