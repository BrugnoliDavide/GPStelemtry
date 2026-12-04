package com.gpstelemetry.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.gpstelemetry.core.TimeReference
import com.gpstelemetry.core.Feed
import com.gpstelemetry.core.Nickname
import com.gpstelemetry.core.NicknameCheck
import com.gpstelemetry.core.ProfileVisibility
import kotlin.concurrent.thread

/**
 * Profilo utente:
 *  - foto profilo (galleria → ritaglio quadrato → caricamento sul server);
 *  - nickname: verifica di disponibilità sul server mentre si scrive
 *    (con suggerimenti se è preso) e registrazione;
 *  - community: profilo pubblico/privato, invio automatico dei risultati;
 *  - aspetto: tema scuro / chiaro / di sistema;
 *  - spazio per le impostazioni future.
 */
class ProfileActivity : AppCompatActivity() {

    private lateinit var avatar: AvatarView
    private lateinit var edNick: EditText
    private lateinit var nickStatus: TextView
    private lateinit var suggestions: ChipGroup
    private lateinit var btnSave: MaterialButton
    private lateinit var registeredAs: TextView
    private lateinit var swPublic: MaterialSwitch
    private lateinit var swAuto: MaterialSwitch

    private val api get() = Community.api
    private val handler = Handler(Looper.getMainLooper())
    private var checkSeq = 0
    private var lastCheck: NicknameCheck? = null
    private var busy = false

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { onPhotoPicked(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile)

        avatar = findViewById(R.id.avatar)
        edNick = findViewById(R.id.edNickname)
        nickStatus = findViewById(R.id.nickStatus)
        suggestions = findViewById(R.id.nickSuggestions)
        btnSave = findViewById(R.id.btnSaveNick)
        registeredAs = findViewById(R.id.registeredAs)
        swPublic = findViewById(R.id.swPublicProfile)
        swAuto = findViewById(R.id.swAutoPublish)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener { finish() }
        if (api.isMock) {
            findViewById<View>(R.id.mockBadge).visibility = View.VISIBLE
            findViewById<View>(R.id.serverNote).visibility = View.VISIBLE
        }

        val choosePhoto = View.OnClickListener {
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        avatar.setOnClickListener(choosePhoto)
        findViewById<View>(R.id.btnPhoto).setOnClickListener(choosePhoto)

        val account = Profile.account(this)
        account?.let { edNick.setText(it.nickname) }
        edNick.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = scheduleCheck()
        })
        btnSave.setOnClickListener { saveNickname() }

        swPublic.isChecked = (account?.visibility ?: ProfileVisibility.PUBLIC) == ProfileVisibility.PUBLIC
        swPublic.setOnCheckedChangeListener { _, checked -> onVisibilityChanged(checked) }
        swAuto.isChecked = Profile.autoPublishResults(this)
        swAuto.setOnCheckedChangeListener { _, checked -> Profile.setAutoPublishResults(this, checked) }

        setupTheme()
        setupUnits()
        setupVoice()
        findViewById<MaterialSwitch>(R.id.swWatchDashboard).apply {
            isChecked = Settings.watchDashboard(this@ProfileActivity)
            setOnCheckedChangeListener { _, c -> Settings.setWatchDashboard(this@ProfileActivity, c) }
        }
        findViewById<View>(R.id.rowWatchTracks).setOnClickListener {
            startActivity(android.content.Intent(this, WatchTracksActivity::class.java))
        }
        setupTimeReference()
        setupDefaultVehicle()
        setupUpcomingSettings()
        setupNotifications()
        setupFriends()
        refreshHeader()
    }

    /* --------------------------- Voce al pilota -------------------------- */

    private var voice: VoiceCoach? = null
    private var downloadCancel: java.util.concurrent.atomic.AtomicBoolean? = null

    private fun setupVoice() {
        val sw = findViewById<MaterialSwitch>(R.id.swVoice)
        val choice = findViewById<MaterialAutoCompleteTextView>(R.id.voiceChoice)
        val status = findViewById<TextView>(R.id.voiceStatus)
        val test = findViewById<View>(R.id.btnVoiceTest)
        val engineGroup = findViewById<MaterialButtonToggleGroup>(R.id.voiceEngineGroup)
        sw.isChecked = Settings.voiceEnabled(this)
        val swNotes = findViewById<MaterialSwitch>(R.id.swVoiceNotes)
        swNotes.isChecked = Settings.voiceNotes(this)
        swNotes.setOnCheckedChangeListener { _, c -> Settings.setVoiceNotes(this, c) }
        fun enable(on: Boolean) {
            listOf(findViewById<View>(R.id.voiceChoiceLayout), choice, test, engineGroup, swNotes,
                findViewById<View>(R.id.btnNeuralDownload)).forEach {
                it.isEnabled = on
                it.alpha = if (on) 1f else 0.5f
            }
        }
        enable(sw.isChecked)
        sw.setOnCheckedChangeListener { _, c ->
            Settings.setVoiceEnabled(this, c)
            enable(c)
        }

        // Motore: neurale (Paola) o sistema.
        engineGroup.check(
            if (Settings.voiceEngine(this) == Settings.VoiceEngine.NEURAL) R.id.voiceEngineNeural else R.id.voiceEngineSystem
        )
        engineGroup.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            Settings.setVoiceEngine(
                this, if (id == R.id.voiceEngineNeural) Settings.VoiceEngine.NEURAL else Settings.VoiceEngine.SYSTEM,
            )
            bindNeural()
        }
        findViewById<View>(R.id.btnNeuralDownload).setOnClickListener { onNeuralButton() }
        bindNeural()
        status.setText(R.string.settings_voice_loading)
        choice.setText(getString(R.string.settings_voice_auto), false)

        voice = VoiceCoach(this) { coach ->
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (coach.missingLanguage) {
                    status.setText(R.string.settings_voice_missing)
                    return@runOnUiThread
                }
                val voices = coach.italianVoices()
                val labels = listOf(getString(R.string.settings_voice_auto)) +
                    voices.mapIndexed { i, v -> VoiceCoach.label(v, i) }
                choice.setSimpleItems(labels.toTypedArray())
                val idx = voices.indexOfFirst { it.name == Settings.voiceName(this) }
                choice.setText(labels[idx + 1], false)
                fun showCurrent() {
                    status.text = getString(R.string.settings_voice_current, coach.currentVoice ?: "—")
                }
                showCurrent()
                choice.setOnItemClickListener { _, _, position, _ ->
                    val name = if (position == 0) null else voices[position - 1].name
                    Settings.setVoiceName(this, name)
                    coach.chooseVoice(name)
                    VoiceCoach.refreshShared(this)
                    showCurrent()
                    coach.speakImmediately(com.gpstelemetry.core.Speech.SAMPLE)
                }
            }
        }
        test.setOnClickListener {
            val coach = voice ?: return@setOnClickListener
            if (!coach.usesNeural() && coach.missingLanguage) {
                // Apre il download della voce italiana del motore di sintesi.
                runCatching {
                    startActivity(android.content.Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
                }
            } else {
                coach.speakImmediately(com.gpstelemetry.core.Speech.SAMPLE)
            }
        }
    }

    /** Aggiorna stato e pulsanti della voce neurale. */
    private fun bindNeural() {
        val neural = Settings.voiceEngine(this) == Settings.VoiceEngine.NEURAL
        findViewById<View>(R.id.neuralBox).visibility = if (neural) View.VISIBLE else View.GONE
        findViewById<View>(R.id.voiceChoiceLayout).visibility = if (neural) View.GONE else View.VISIBLE
        val st = findViewById<TextView>(R.id.neuralStatus)
        val btn = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnNeuralDownload)
        val bar = findViewById<View>(R.id.neuralProgress)
        when {
            downloadCancel != null -> {
                btn.setText(R.string.settings_voice_cancel)
                bar.visibility = View.VISIBLE
            }
            PiperModel.isInstalled(this) -> {
                st.text = getString(R.string.settings_voice_neural_ready, mb(PiperModel.installedBytes(this)))
                btn.setText(R.string.settings_voice_delete)
                bar.visibility = View.GONE
            }
            else -> {
                st.text = getString(R.string.settings_voice_neural_missing, mb(PiperModel.DOWNLOAD_BYTES))
                btn.setText(R.string.settings_voice_download)
                bar.visibility = View.GONE
            }
        }
    }

    private fun mb(bytes: Long) = String.format(java.util.Locale.ITALY, "%.0f MB", bytes / 1_000_000.0)

    private fun onNeuralButton() {
        downloadCancel?.let {
            it.set(true)
            return
        }
        if (PiperModel.isInstalled(this)) {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setMessage(R.string.settings_voice_delete_confirm)
                .setPositiveButton(R.string.action_delete) { _, _ ->
                    PiperModel.delete(this)
                    bindNeural()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }
        val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
        downloadCancel = cancel
        val st = findViewById<TextView>(R.id.neuralStatus)
        val bar = findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.neuralProgress)
        bar.isIndeterminate = false
        bar.max = 1000
        bar.progress = 0
        bindNeural()
        val appCtx = applicationContext
        Thread({
            val result = runCatching {
                PiperModel.download(appCtx, cancel) { done, total ->
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        bar.setProgressCompat((done * 1000 / total).toInt(), true)
                        st.text = if (done >= total) getString(R.string.settings_voice_neural_installing)
                        else getString(R.string.settings_voice_neural_progress, mb(done), mb(total))
                    }
                }
            }
            runOnUiThread {
                downloadCancel = null
                if (isDestroyed) return@runOnUiThread
                bindNeural()
                result.onSuccess {
                    voice?.speakImmediately(com.gpstelemetry.core.Speech.SAMPLE)
                }.onFailure { e ->
                    if (!cancel.get()) {
                        st.text = getString(R.string.settings_voice_neural_failed, e.message ?: e.javaClass.simpleName)
                    }
                }
            }
        }, "voice-download").start()
    }

    /* ------------------------ Veicolo predefinito ------------------------ */

    private var defaultType: com.gpstelemetry.core.VehicleType? = null

    private fun setupDefaultVehicle() {
        val typeField = findViewById<MaterialAutoCompleteTextView>(R.id.defaultVehicleType)
        val modelField = findViewById<MaterialAutoCompleteTextView>(R.id.defaultVehicleModel)
        val modelLayout = findViewById<View>(R.id.defaultVehicleModelLayout)
        val types = com.gpstelemetry.core.VehicleType.entries
        // Prima voce: nessun predefinito (si usa l'ultimo veicolo usato).
        val options = listOf(getString(R.string.settings_default_vehicle_none)) + types.map { it.label }
        typeField.setSimpleItems(options.toTypedArray())

        val current = Profile.defaultVehicle(this)
        defaultType = current?.first
        typeField.setText(defaultType?.label ?: options[0], false)
        modelField.setText(current?.second ?: "")

        fun refreshModel() {
            modelLayout.isEnabled = defaultType != null
            modelField.isEnabled = defaultType != null
            modelField.alpha = if (defaultType != null) 1f else 0.5f
            modelField.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, Profile.models(this, defaultType)))
            if (defaultType == null) modelField.setText("")
        }
        refreshModel()

        fun save() {
            Profile.setDefaultVehicle(this, defaultType, modelField.text.toString().trim().ifBlank { null })
        }

        typeField.setOnItemClickListener { _, _, position, _ ->
            defaultType = if (position == 0) null else types[position - 1]
            refreshModel()
            save()
        }
        modelField.setOnItemClickListener { _, _, _, _ -> save() }
        modelField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                save()
                modelField.clearFocus()
            }
            false
        }
        modelField.setOnFocusChangeListener { _, has -> if (!has) save() }
    }

    /* ------------------------- Unità di misura --------------------------- */

    private fun setupUnits() {
        val group = findViewById<MaterialButtonToggleGroup>(R.id.unitsGroup)
        group.check(if (Settings.units(this) == UnitSystem.IMPERIAL) R.id.unitsImperial else R.id.unitsMetric)
        updateUnitsExample()
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            Settings.setUnits(this, if (id == R.id.unitsImperial) UnitSystem.IMPERIAL else UnitSystem.METRIC)
            updateUnitsExample()
        }
    }

    /** Riferimento dei tempi del cronometro dal vivo (personali, community, entrambi). */
    private fun setupTimeReference() {
        val group = findViewById<MaterialButtonToggleGroup>(R.id.timeRefGroup)
        val ids = mapOf(
            TimeReference.Mode.PERSONAL to R.id.timeRefPersonal,
            TimeReference.Mode.COMMUNITY to R.id.timeRefCommunity,
            TimeReference.Mode.BOTH to R.id.timeRefBoth,
        )
        val hint = findViewById<TextView>(R.id.timeRefHint)
        fun show(m: TimeReference.Mode) {
            hint.text = getString(when (m) {
                TimeReference.Mode.PERSONAL -> R.string.settings_timeref_personal_hint
                TimeReference.Mode.COMMUNITY -> R.string.settings_timeref_community_hint
                TimeReference.Mode.BOTH -> R.string.settings_timeref_both_hint
            })
        }
        val current = Settings.timeReference(this)
        group.check(ids.getValue(current))
        show(current)
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val m = ids.entries.first { it.value == id }.key
            Settings.setTimeReference(this, m)
            show(m)
        }
    }

    /** Anteprima del formato scelto (velocità, distanza, quota). */
    private fun updateUnitsExample() {
        findViewById<TextView>(R.id.unitsExample).text =
            getString(R.string.settings_units_example, Units.speed(150.0), Units.dist(2080.0), Units.length(212.0))
    }

    /* ------------------- Impostazioni predisposte ------------------------ */

    /** Amici: lista solo locale (vedi [FriendsStore]). */
    private fun setupFriends() {
        val btn = findViewById<TextView>(R.id.btnFriends)
        fun label() {
            val n = FriendsStore.list(this).size
            btn.text = if (n == 0) getString(R.string.friends_manage) else getString(R.string.friends_manage_count, n)
        }
        label()
        btn.setOnClickListener { FriendsUi.manage(this) { label() } }

        // Server vero o di prova: si ricollega subito e la schermata si aggiorna.
        findViewById<MaterialSwitch>(R.id.swTestServer).apply {
            isChecked = Settings.useTestServer(this@ProfileActivity)
            setOnCheckedChangeListener { _, checked ->
                Settings.setUseTestServer(this@ProfileActivity, checked)
                Community.connect(applicationContext)
                recreate()
            }
        }
    }

    /* ------------------------------ Notifiche ----------------------------- */

    private val notifyPermission =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {
            // Rifiutato per sempre: restano le impostazioni di sistema.
            if (!Notifier.canPost(this)) openSystemNotificationSettings()
            refreshNotifyState()
        }

    override fun onResume() {
        super.onResume()
        // Di ritorno dalle impostazioni di sistema le notifiche potrebbero essere state consentite.
        if (findViewById<View>(R.id.notifyRows) != null) refreshNotifyState()
        val onWatch = WatchTracks.ids(this).size
        findViewById<TextView>(R.id.tvWatchTracks)?.text =
            if (onWatch == 0) getString(R.string.settings_watch_tracks_hint) else getString(R.string.settings_watch_tracks_count, onWatch)
    }

    override fun onPause() {
        // Veicolo, invio automatico o account cambiati: l'orologio li usa per i suoi giri.
        WatchTracks.pushConfig(this)
        super.onPause()
    }

    private fun setupNotifications() {
        val rows = findViewById<android.widget.LinearLayout>(R.id.notifyRows)
        rows.removeAllViews()
        val spec = listOf(
            Triple(Feed.Type.RECORD_BEATEN, R.drawable.ic_timer, R.string.settings_notify_record to R.string.settings_notify_record_hint),
            Triple(Feed.Type.NEARBY_TRACK, R.drawable.ic_map, R.string.settings_notify_nearby to R.string.settings_notify_nearby_hint),
            Triple(Feed.Type.FRIEND_TRACK, R.drawable.ic_group, R.string.settings_notify_friend_tracks to R.string.settings_notify_friend_tracks_hint),
            Triple(Feed.Type.FRIEND_RECORD, R.drawable.ic_trophy, R.string.settings_notify_friend_records to R.string.settings_notify_friend_records_hint),
        )
        spec.forEach { (type, icon, texts) ->
            val row = layoutInflater.inflate(R.layout.item_notify_setting, rows, false)
            row.findViewById<android.widget.ImageView>(R.id.notifyIcon).setImageResource(icon)
            row.findViewById<TextView>(R.id.notifyTitle).setText(texts.first)
            row.findViewById<TextView>(R.id.notifyHint).setText(texts.second)
            val sw = row.findViewById<MaterialSwitch>(R.id.notifySwitch)
            sw.isChecked = Settings.notify(this, type)
            sw.setOnCheckedChangeListener { _, c ->
                Settings.setNotify(this, type, c)
                if (c && !Notifier.canPost(this)) askNotifyPermission()
                refreshNotifyState()
            }
            row.setOnClickListener { sw.toggle() }
            rows.addView(row)
        }

        val radius = findViewById<MaterialButtonToggleGroup>(R.id.notifyRadius)
        val ids = mapOf(10 to R.id.radius10, 25 to R.id.radius25, 50 to R.id.radius50, 100 to R.id.radius100)
        radius.check(ids[Settings.nearbyRadiusKm(this)] ?: R.id.radius25)
        radius.addOnButtonCheckedListener { _, id, checked ->
            if (checked) ids.entries.firstOrNull { it.value == id }?.let { Settings.setNearbyRadiusKm(this, it.key) }
        }
        findViewById<View>(R.id.btnNotifyAllow).setOnClickListener { askNotifyPermission() }
        findViewById<View>(R.id.btnNotifyTest).setOnClickListener {
            when {
                !Notifier.canPost(this) -> askNotifyPermission()
                !Notifier.sample(this) -> Toast.makeText(this, R.string.settings_notify_test_none, Toast.LENGTH_SHORT).show()
            }
        }
        refreshNotifyState()
    }

    /** Avvisi di stato (notifiche bloccate, profilo mancante) e raggio attivo solo per la zona. */
    private fun refreshNotifyState() {
        val any = Settings.notifyTypes(this).isNotEmpty()
        findViewById<View>(R.id.notifyBlocked).visibility = if (any && !Notifier.canPost(this)) View.VISIBLE else View.GONE
        findViewById<View>(R.id.notifyNoAccount).visibility = if (any && Profile.account(this) == null) View.VISIBLE else View.GONE
        val nearby = Settings.notify(this, Feed.Type.NEARBY_TRACK)
        listOf(R.id.notifyRadiusLabel, R.id.notifyRadius).forEach { findViewById<View>(it).alpha = if (nearby) 1f else 0.45f }
        val group = findViewById<MaterialButtonToggleGroup>(R.id.notifyRadius)
        for (i in 0 until group.childCount) group.getChildAt(i).isEnabled = nearby
    }

    private fun askNotifyPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openSystemNotificationSettings()
        }
    }

    private fun openSystemNotificationSettings() {
        runCatching {
            startActivity(
                android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
    }

    private fun setupUpcomingSettings() {
        val lb = findViewById<MaterialButtonToggleGroup>(R.id.leaderboardGroup)
        lb.check(if (Settings.leaderboardMode(this) == Settings.LeaderboardMode.ALL_LAPS) R.id.lbAll else R.id.lbBest)
        lb.addOnButtonCheckedListener { _, id, checked ->
            if (checked) {
                Settings.setLeaderboardMode(
                    this,
                    if (id == R.id.lbAll) Settings.LeaderboardMode.ALL_LAPS else Settings.LeaderboardMode.BEST_ONLY,
                )
            }
        }
        findViewById<View>(R.id.btnReplayTutorial).setOnClickListener {
            startActivity(
                android.content.Intent(this, TutorialActivity::class.java)
                    .putExtra(TutorialActivity.EXTRA_REPLAY, true)
            )
        }
        val accepted = Settings.disclaimerAcceptedAt(this)
        findViewById<TextView>(R.id.disclaimerAccepted).apply {
            visibility = if (accepted > 0) View.VISIBLE else View.GONE
            text = getString(
                R.string.settings_disclaimer_accepted,
                java.text.SimpleDateFormat("d MMMM yyyy, HH:mm", java.util.Locale.ITALY).format(java.util.Date(accepted)),
            )
        }
        findViewById<View>(R.id.btnDeleteTimes).setOnClickListener { confirmDeleteTimes() }
        findViewById<View>(R.id.btnDeleteProfile).setOnClickListener { confirmDeleteProfile() }
    }

    private fun accountOrWarn(): com.gpstelemetry.core.UserAccount? =
        Profile.account(this).also {
            if (it == null) Toast.makeText(this, R.string.publish_block_no_nickname, Toast.LENGTH_LONG).show()
        }

    private fun confirmDeleteTimes() {
        val acc = accountOrWarn() ?: return
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_delete_times)
            .setMessage(R.string.settings_delete_times_confirm)
            .setPositiveButton(R.string.settings_delete_confirm_button) { _, _ ->
                api.deleteAllLaps(acc) { r -> runOnUiThread { showResult(r.exceptionOrNull()) } }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Conferma rafforzata: bisogna riscrivere il proprio nickname. */
    private fun confirmDeleteProfile() {
        val acc = accountOrWarn() ?: return
        val input = EditText(this).apply {
            hint = acc.nickname
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        val box = android.widget.LinearLayout(this).apply {
            val p = (22 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 3, p, 0)
            addView(input)
        }
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_delete_profile)
            .setMessage(getString(R.string.settings_delete_profile_confirm, acc.nickname))
            .setView(box)
            .setPositiveButton(R.string.settings_delete_confirm_button) { _, _ ->
                api.deleteAccount(acc) { r -> runOnUiThread { showResult(r.exceptionOrNull()) } }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
        val ok = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        ok.isEnabled = false
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                ok.isEnabled = s.toString().trim() == acc.nickname
            }
        })
    }

    private fun showResult(error: Throwable?) {
        if (isDestroyed) return
        Toast.makeText(this, error?.message ?: getString(R.string.settings_done), Toast.LENGTH_LONG).show()
    }

    private fun refreshHeader() {
        val a = Profile.account(this)
        avatar.set(Profile.avatar(this), a?.nickname ?: edNick.text.toString())
        registeredAs.text = a?.let { getString(R.string.profile_registered_as, it.nickname) }
            ?: getString(R.string.profile_not_registered)
        updateSaveButton()
    }

    /* ------------------------------ Nickname ----------------------------- */

    private fun color(res: Int) = ContextCompat.getColor(this, res)

    private fun setStatus(text: String, colorRes: Int) {
        nickStatus.text = text
        nickStatus.setTextColor(color(colorRes))
    }

    /** Verifica dopo una breve pausa di scrittura (debounce). */
    private fun scheduleCheck() {
        handler.removeCallbacksAndMessages(null)
        lastCheck = null
        suggestions.removeAllViews()
        updateSaveButton()
        val nick = edNick.text.toString().trim()
        val mine = Profile.account(this)?.nickname
        when {
            nick.isEmpty() -> setStatus(getString(R.string.profile_nickname_rules), R.color.text_secondary)
            mine != null && Nickname.key(nick) == Nickname.key(mine) && nick == mine ->
                setStatus(getString(R.string.profile_nickname_current), R.color.text_secondary)
            Nickname.validate(nick) != null -> setStatus("✗ " + Nickname.validate(nick), R.color.sector_worse)
            else -> {
                setStatus(getString(R.string.profile_nickname_checking), R.color.text_secondary)
                handler.postDelayed({ check(nick) }, 600)
            }
        }
    }

    private fun check(nick: String) {
        val seq = ++checkSeq
        api.checkNickname(nick) { result ->
            runOnUiThread {
                if (seq != checkSeq || isDestroyed) return@runOnUiThread
                result.onSuccess { c ->
                    lastCheck = c
                    if (c.available) {
                        setStatus(getString(R.string.profile_nickname_available, c.nickname), R.color.sector_better)
                    } else {
                        setStatus(getString(R.string.profile_nickname_taken, c.reason ?: ""), R.color.sector_worse)
                        showSuggestions(c.suggestions)
                    }
                }.onFailure {
                    setStatus(getString(R.string.server_error, it.message ?: ""), R.color.warn)
                }
                updateSaveButton()
            }
        }
    }

    private fun showSuggestions(list: List<String>) {
        suggestions.removeAllViews()
        list.forEach { s ->
            suggestions.addView(Chip(this).glass().apply {
                text = s
                setOnClickListener {
                    edNick.setText(s)
                    edNick.setSelection(s.length)
                }
            })
        }
    }

    private fun updateSaveButton() {
        val c = lastCheck
        btnSave.isEnabled = !busy && c != null && c.available && c.nickname == edNick.text.toString().trim()
    }

    private fun saveNickname() {
        val nick = edNick.text.toString().trim()
        busy = true
        updateSaveButton()
        api.registerNickname(nick, Profile.account(this)) { result ->
            runOnUiThread {
                busy = false
                result.onSuccess { acc ->
                    Profile.saveAccount(this, acc)
                    Toast.makeText(this, getString(R.string.profile_nickname_saved, acc.nickname), Toast.LENGTH_SHORT).show()
                    lastCheck = null
                    setStatus(getString(R.string.profile_nickname_current), R.color.text_secondary)
                    // Foto già scelta prima della registrazione: la carica ora.
                    Profile.avatarFile(this).takeIf { it.exists() }?.readBytes()?.let { uploadAvatar(it) }
                    if (!swPublic.isChecked) onVisibilityChanged(false)
                }.onFailure {
                    setStatus("✗ " + (it.message ?: getString(R.string.server_error, "")), R.color.sector_worse)
                }
                refreshHeader()
            }
        }
    }

    /* ------------------------------ Community ---------------------------- */

    private fun onVisibilityChanged(public: Boolean) {
        val acc = Profile.account(this) ?: return // applicata alla registrazione
        val vis = if (public) ProfileVisibility.PUBLIC else ProfileVisibility.PRIVATE
        api.updateProfile(acc, vis) { result ->
            runOnUiThread {
                result.onSuccess { Profile.saveAccount(this, it) }
                    .onFailure {
                        Toast.makeText(this, getString(R.string.server_error, it.message ?: ""), Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    /* -------------------------------- Foto ------------------------------- */

    private fun onPhotoPicked(uri: Uri) {
        val appCtx = applicationContext
        thread(name = "avatar") {
            val bmp = decodeScaled(uri, 1024) ?: return@thread
            val bytes = Profile.saveAvatar(appCtx, bmp)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                refreshHeader()
                uploadAvatar(bytes)
            }
        }
    }

    private fun uploadAvatar(bytes: ByteArray) {
        val acc = Profile.account(this) ?: return
        api.uploadAvatar(acc, bytes) { result ->
            result.onSuccess { url -> Profile.saveAccount(applicationContext, acc.copy(avatarUrl = url)) }
        }
    }

    /** Decodifica ridotta (evita immagini enormi in memoria). */
    private fun decodeScaled(uri: Uri, maxSide: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }.getOrNull()

    /* ------------------------------- Tema -------------------------------- */

    private fun setupTheme() {
        val group = findViewById<MaterialButtonToggleGroup>(R.id.themeGroup)
        group.check(
            when (ThemePrefs.get(this)) {
                ThemePrefs.Mode.DARK -> R.id.themeDark
                ThemePrefs.Mode.LIGHT -> R.id.themeLight
                ThemePrefs.Mode.SYSTEM -> R.id.themeSystem
            }
        )
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val mode = when (id) {
                R.id.themeLight -> ThemePrefs.Mode.LIGHT
                R.id.themeSystem -> ThemePrefs.Mode.SYSTEM
                else -> ThemePrefs.Mode.DARK
            }
            if (mode != ThemePrefs.get(this)) ThemePrefs.set(this, mode)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        voice?.shutdown()
        voice = null
        downloadCancel?.set(true)
        super.onDestroy()
    }
}
