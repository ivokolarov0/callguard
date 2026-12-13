package bg.callguard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.Collator
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Един екран: състояние, настройки, списъци, проверка на номер, статистика, последни и блокирани обаждания. */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var statusCard: View
    private lateinit var statusIcon: ImageView
    private lateinit var statusTitle: TextView
    private lateinit var statusText: TextView
    private lateinit var enableButton: Button
    private lateinit var pauseButton: Button
    private lateinit var blockedCount: TextView
    private lateinit var countryValue: TextView
    private lateinit var enabledDesc: TextView
    private lateinit var swEnabled: Switch
    private lateinit var swContacts: Switch
    private lateinit var swOnlyContacts: Switch
    private lateinit var swHidden: Switch
    private lateinit var contactsHint: TextView
    private lateinit var swShowCountry: Switch
    private lateinit var notifyHint: TextView
    private lateinit var notifyValue: TextView
    private lateinit var blockActionValue: TextView
    private lateinit var blockedNotifyHint: TextView
    private lateinit var listInput: EditText
    private lateinit var listDuration: Button
    private lateinit var addAllow: Button
    private lateinit var addBlock: Button
    /** Избраният ред от [DURATIONS] за новия запис в списъците; [DURATION_DATE] = до [durationDate]. */
    private var durationChoice = 0
    private var durationDate: LocalDate? = null
    /**
     * Опреснява списъците: когато се смени текст "Остават…" или изтече запис, и (отложено) след
     * промяна в настройките, за да не се влиза в refreshLists() отвътре.
     */
    private val listsTick = Runnable { refreshLists() }
    private lateinit var allowedTitle: TextView
    private lateinit var allowedBox: LinearLayout
    private lateinit var blockedTitle: TextView
    private lateinit var blockedBox: LinearLayout
    private lateinit var checkInput: EditText
    private lateinit var checkResult: TextView
    private lateinit var recentEmpty: TextView
    private lateinit var recentHint: TextView
    private lateinit var recentBox: LinearLayout
    private lateinit var clearRecent: View
    /** null, докато файлът не е прочетен във фонова нишка. */
    private var recent: List<Store.Entry>? = null
    private lateinit var logEmpty: TextView
    private lateinit var logHint: TextView
    private lateinit var logBox: LinearLayout
    private lateinit var logMore: TextView
    private lateinit var resetStats: View
    private lateinit var statsEmpty: TextView
    private lateinit var statsContent: View
    private lateinit var range7: TextView
    private lateinit var range30: TextView
    private lateinit var statsSummary: TextView
    private lateinit var statsChart: BarChartView
    private lateinit var statsReasons: LinearLayout
    private lateinit var statsCountriesTitle: View
    private lateinit var statsCountries: LinearLayout
    private lateinit var statsNumbersTitle: View
    private lateinit var statsNumbers: LinearLayout
    private lateinit var statsSince: TextView
    private var stats: Stats? = null
    private var statsDays = 7
    private var logListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var recentListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var listsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var pauseListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    /** Паузата за час свършва сама, без запис в настройките: тогава картата се опреснява оттук. */
    private val pauseEnded = Runnable { onPauseChanged() }
    private val dateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = showStats()
    }
    private val io = Executors.newSingleThreadExecutor()
    private var roleRequestedAt = 0L
    private var contactsAskedAt = 0L
    /** Превключвателят, заради който е поискан достъпът до контактите; null = от бележката. */
    private var contactsAskedBy: Switch? = null
    private var notifyAskedAt = 0L
    private var blockedNotifyAskedAt = 0L
    private var scrollToLogPending = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(Lang.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        setContentView(R.layout.activity_main)
        drawEdgeToEdge()

        statusCard = findViewById(R.id.statusCard)
        statusIcon = findViewById(R.id.statusIcon)
        statusTitle = findViewById(R.id.statusTitle)
        statusText = findViewById(R.id.statusText)
        enableButton = findViewById(R.id.enableButton)
        pauseButton = findViewById(R.id.pauseButton)
        blockedCount = findViewById(R.id.blockedCount)
        countryValue = findViewById(R.id.countryValue)
        enabledDesc = findViewById(R.id.enabledDesc)
        swEnabled = findViewById(R.id.swEnabled)
        swContacts = findViewById(R.id.swContacts)
        swOnlyContacts = findViewById(R.id.swOnlyContacts)
        swHidden = findViewById(R.id.swHidden)
        contactsHint = findViewById(R.id.contactsHint)
        swShowCountry = findViewById(R.id.swShowCountry)
        notifyHint = findViewById(R.id.notifyHint)
        notifyValue = findViewById(R.id.notifyValue)
        blockActionValue = findViewById(R.id.blockActionValue)
        blockedNotifyHint = findViewById(R.id.blockedNotifyHint)
        listInput = findViewById(R.id.listInput)
        listDuration = findViewById(R.id.listDuration)
        addAllow = findViewById(R.id.addAllow)
        addBlock = findViewById(R.id.addBlock)
        allowedTitle = findViewById(R.id.allowedTitle)
        allowedBox = findViewById(R.id.allowedBox)
        blockedTitle = findViewById(R.id.blockedTitle)
        blockedBox = findViewById(R.id.blockedBox)
        checkInput = findViewById(R.id.checkInput)
        checkResult = findViewById(R.id.checkResult)
        recentEmpty = findViewById(R.id.recentEmpty)
        recentHint = findViewById(R.id.recentHint)
        recentBox = findViewById(R.id.recentBox)
        clearRecent = findViewById(R.id.clearRecent)
        logEmpty = findViewById(R.id.logEmpty)
        logHint = findViewById(R.id.logHint)
        logBox = findViewById(R.id.logBox)
        logMore = findViewById(R.id.logMore)
        resetStats = findViewById(R.id.resetStats)
        statsEmpty = findViewById(R.id.statsEmpty)
        statsContent = findViewById(R.id.statsContent)
        range7 = findViewById(R.id.range7)
        range30 = findViewById(R.id.range30)
        statsSummary = findViewById(R.id.statsSummary)
        statsChart = findViewById(R.id.statsChart)
        statsReasons = findViewById(R.id.statsReasons)
        statsCountriesTitle = findViewById(R.id.statsCountriesTitle)
        statsCountries = findViewById(R.id.statsCountries)
        statsNumbersTitle = findViewById(R.id.statsNumbersTitle)
        statsNumbers = findViewById(R.id.statsNumbers)
        statsSince = findViewById(R.id.statsSince)
        statsDays = savedInstanceState?.getInt(STATE_STATS_DAYS, 7) ?: 7
        durationChoice = (savedInstanceState?.getInt(STATE_DURATION) ?: 0).coerceIn(0, DURATION_DATE)
        durationDate = savedInstanceState?.getLong(STATE_DURATION_DATE, Long.MIN_VALUE)
            ?.takeIf { it != Long.MIN_VALUE }?.let { LocalDate.ofEpochDay(it) }
        if (durationChoice == DURATION_DATE && durationDate == null) durationChoice = 0
        showDuration()
        // Диалогът за разрешението може да надживее екрана (завъртане, смяна на темата).
        contactsAskedAt = savedInstanceState?.getLong(STATE_CONTACTS_ASKED_AT) ?: 0L
        contactsAskedBy = savedInstanceState?.getInt(STATE_CONTACTS_ASKED_BY)?.let { id ->
            listOf(swContacts, swOnlyContacts).firstOrNull { it.id == id }
        }

        // Стойностите се задават преди слушателите, за да не се запишат обратно при старт.
        val s = store.settings
        swEnabled.isChecked = s.enabled
        swContacts.isChecked = s.allowContacts
        swOnlyContacts.isChecked = s.onlyContacts
        swHidden.isChecked = s.allowHidden
        swShowCountry.isChecked = s.showCountry
        swEnabled.setOnCheckedChangeListener { _, _ -> saveSettings() }
        swContacts.setOnCheckedChangeListener { _, checked ->
            saveSettings()
            if (checked) askContacts(swContacts)
        }
        swOnlyContacts.setOnCheckedChangeListener { _, checked ->
            saveSettings()
            if (checked) askContacts(swOnlyContacts)
        }
        swHidden.setOnCheckedChangeListener { _, _ -> saveSettings() }
        swShowCountry.setOnCheckedChangeListener { _, checked ->
            saveSettings()
            if (checked) askNotifications()
        }
        findViewById<View>(R.id.rowCountry).setOnClickListener { chooseHomeCountry() }
        findViewById<View>(R.id.rowEnabled).setOnClickListener { swEnabled.toggle() }
        findViewById<View>(R.id.rowContacts).setOnClickListener { swContacts.toggle() }
        findViewById<View>(R.id.rowOnlyContacts).setOnClickListener { swOnlyContacts.toggle() }
        findViewById<View>(R.id.rowHidden).setOnClickListener { swHidden.toggle() }
        findViewById<View>(R.id.rowShowCountry).setOnClickListener { swShowCountry.toggle() }
        contactsHint.setOnClickListener { askContacts(hintSwitch()) }
        notifyHint.setOnClickListener { askNotifications() }
        findViewById<View>(R.id.rowBlockAction).setOnClickListener { chooseBlockAction() }
        findViewById<View>(R.id.rowNotify).setOnClickListener { chooseNotifyMode() }
        blockedNotifyHint.setOnClickListener { askBlockedNotifications(fromHint = true) }

        // Без ролята бутонът я иска, а с нея (тогава се вижда само при пауза) включва защитата отново.
        enableButton.setOnClickListener { if (hasRole()) Protection.resume(this) else requestRole() }
        pauseButton.setOnClickListener { choosePause() }
        addAllow.setOnClickListener { addToList(white = true) }
        addBlock.setOnClickListener { addToList(white = false) }
        listDuration.setOnClickListener { chooseDuration() }
        findViewById<View>(R.id.addCountry).setOnClickListener { addCountry() }
        findViewById<View>(R.id.checkButton).setOnClickListener { checkNumber() }
        findViewById<View>(R.id.clearLog).setOnClickListener { confirmClear() }
        clearRecent.setOnClickListener { confirmClearRecent() }
        resetStats.setOnClickListener { confirmResetStats() }
        range7.setOnClickListener { setStatsRange(7) }
        range30.setOnClickListener { setStatsRange(30) }

        findViewById<TextView>(R.id.languageButton).apply {
            val lang = Lang.current(this@MainActivity)
            text = lang.uppercase(Locale.ROOT)
            // TalkBack чете описанието вместо "EN"/"BG", затова в него трябва да е и самият език.
            contentDescription = getString(
                R.string.language_current,
                getString(if (lang == Lang.BG) R.string.language_bg else R.string.language_en),
            )
            setOnClickListener { chooseLanguage() }
        }
        findViewById<TextView>(R.id.footer).text = getString(R.string.footer, versionName())
        if (savedInstanceState == null) showLogIfAsked(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showLogIfAsked(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        refreshCountry()
        refreshContactsHint()
        refreshNotifyHint()
        refreshBlockAction()
        refreshNotify()
        refreshLists()
        refreshLog()
        refreshRecent()
        logListener = store.onLogChanged { refreshLog() }
        recentListener = store.onRecentChanged { refreshRecent() }
        // Само отлага опресняването: store.lists() чисти изтеклите записи и слушателят се вика още докато
        // refreshLists() чете, а повторно влизане в нея би построило редовете два пъти.
        listsListener = store.onListsChanged {
            allowedBox.removeCallbacks(listsTick)
            allowedBox.post(listsTick)
        }
        pauseListener = store.onPauseChanged { onPauseChanged() }
        // Ролята може да е дадена или отнета от настройките на телефона: плочката и уиджетът я показват.
        Protection.changed(this)
        // Алармата се губи при принудително спиране на приложението: насрочваме я наново при всяко отваряне.
        Notifier.schedule(this)
        // В полунощ (или при смяна на часа) графиката трябва да се премести с един ден.
        registerReceiver(dateReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_STATS_DAYS, statsDays)
        outState.putLong(STATE_CONTACTS_ASKED_AT, contactsAskedAt)
        contactsAskedBy?.let { outState.putInt(STATE_CONTACTS_ASKED_BY, it.id) }
        outState.putInt(STATE_DURATION, durationChoice)
        durationDate?.let { outState.putLong(STATE_DURATION_DATE, it.toEpochDay()) }
    }

    override fun onPause() {
        super.onPause()
        logListener?.let { store.removeListener(it) }
        logListener = null
        recentListener?.let { store.removeListener(it) }
        recentListener = null
        listsListener?.let { store.removeListener(it) }
        listsListener = null
        pauseListener?.let { store.removeListener(it) }
        pauseListener = null
        statusCard.removeCallbacks(pauseEnded)
        allowedBox.removeCallbacks(listsTick)
        unregisterReceiver(dateReceiver)
    }

    override fun onDestroy() {
        super.onDestroy()
        io.shutdown()
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ROLE) {
            // Потребителят е натиснал "Включи защитата": стара пауза отпреди загубата на ролята не
            // бива да я държи изключена. resume() опреснява и плочката, и уиджета.
            if (hasRole() && store.pausedUntil != 0L) Protection.resume(this) else Protection.changed(this)
            refreshStatus()
            // След два отказа системата не показва диалога и връща отказ веднага. Само тогава
            // пращаме потребителя в настройките; ако е натиснал "Отказ" сам, оставаме тук.
            val dialogSkipped = SystemClock.elapsedRealtime() - roleRequestedAt < ROLE_DIALOG_SKIPPED_MS
            if (!hasRole() && dialogSkipped) {
                toast(getString(R.string.role_manual))
                tryStart(Intent(AndroidSettings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshContactsHint()
        refreshNotifyHint()
        refreshNotify()
        // Прекъсната заявка (напр. при пресъздаване на екрана) не е отказ: нищо не променяме.
        if (grantResults.isEmpty()) return
        if (requestCode == REQ_NOTIFY) {
            onNotificationsResult(permissions)
            return
        }
        if (requestCode == REQ_BLOCKED_NOTIFY) {
            onBlockedNotifyResult()
            return
        }
        if (requestCode != REQ_CONTACTS || Contacts.canRead(this)) return
        // След два отказа системата не показва диалога и връща отказ веднага. Тогава отваряме
        // настройките на приложението, където достъпът се дава на ръка, а превключвателят остава
        // включен с бележката под него. Ако потребителят е отказал сам в диалога, изключваме го:
        // достъпът до контактите не е задължителен.
        val dialogSkipped = SystemClock.elapsedRealtime() - contactsAskedAt < PERMISSION_DIALOG_SKIPPED_MS &&
            !shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)
        if (dialogSkipped) {
            toast(getString(R.string.contacts_manual))
            tryStart(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } else {
            // Изключваме само превключвателя, заради който е поискан достъпът (от бележката: този, за
            // който е текстът ѝ). Известието за държавата има своя бележка и не се пипа.
            contactsAskedBy?.isChecked = false
        }
    }

    // --- Състояние -------------------------------------------------------------------------

    private fun roleManager() = getSystemService(RoleManager::class.java)

    private fun hasRole(): Boolean = Protection.hasRole(this)

    private fun requestRole() {
        val rm = roleManager()
        if (rm == null || !rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
            toast(getString(R.string.role_unavailable))
            return
        }
        roleRequestedAt = SystemClock.elapsedRealtime()
        @Suppress("DEPRECATION")
        startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), REQ_ROLE)
    }

    private fun refreshStatus() {
        // Защитата работи, щом CallGuard има ролята: списъците и скритите номера не зависят от филтъра по държава.
        val role = hasRole()
        val until = if (role) store.pausedUntil else 0L
        val on = role && until == 0L
        val fg = getColor(if (on) R.color.on_primary_container else R.color.on_warning_container)
        statusCard.setBackgroundResource(if (on) R.drawable.bg_status_on else R.drawable.bg_status_off)
        statusIcon.setImageResource(if (on) R.drawable.ic_shield_check else R.drawable.ic_shield_alert)
        statusIcon.imageTintList = ColorStateList.valueOf(if (on) getColor(R.color.primary) else fg)
        statusTitle.setTextColor(fg)
        statusText.setTextColor(fg)
        blockedCount.setTextColor(fg)
        statusTitle.setText(
            when {
                !role -> R.string.status_off_title
                on -> R.string.status_on_title
                else -> R.string.status_paused_title
            },
        )
        statusText.text = when {
            !role -> getString(R.string.status_off_text)
            on -> getString(R.string.status_on_text)
            until == Protection.FOREVER -> getString(R.string.status_paused_text)
            else -> getString(R.string.status_paused_until, Protection.time(this, until))
        }
        enableButton.setText(if (role) R.string.resume else R.string.enable)
        enableButton.visibility = if (on) View.GONE else View.VISIBLE
        pauseButton.visibility = if (on) View.VISIBLE else View.GONE
        statusCard.removeCallbacks(pauseEnded)
        if (until != 0L && until != Protection.FOREVER) {
            statusCard.postDelayed(pauseEnded, (until - System.currentTimeMillis()).coerceAtLeast(0) + 500)
        }
    }

    /** Пауза или включване отвън (плочката, уиджетът) или краят на паузата: от нея зависи и "Провери номер". */
    private fun onPauseChanged() {
        refreshStatus()
        checkResult.visibility = View.GONE
    }

    private fun choosePause() {
        val labels = arrayOf(getString(R.string.pause_hour), getString(R.string.pause_forever))
        AlertDialog.Builder(this)
            .setTitle(R.string.pause_title)
            .setItems(labels) { _, which ->
                val until = if (which == 0) System.currentTimeMillis() + Protection.QUICK_PAUSE_MS else Protection.FOREVER
                // Екранът се опреснява от слушателя на паузата (onResume), както при "Включи отново".
                Protection.pause(this, until)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Настройки -------------------------------------------------------------------------

    private fun saveSettings() {
        store.settings = store.settings.copy(
            enabled = swEnabled.isChecked,
            allowContacts = swContacts.isChecked,
            onlyContacts = swOnlyContacts.isChecked,
            allowHidden = swHidden.isChecked,
            showCountry = swShowCountry.isChecked,
        )
        refreshStatus()
        refreshContactsHint()
        refreshNotifyHint()
    }

    private fun home(): Country = store.settings.home

    private fun refreshCountry() {
        val home = home()
        countryValue.text = countryLabel(home)
        enabledDesc.text = getString(R.string.setting_enabled_desc, countryName(home))
    }

    private fun chooseHomeCountry() {
        pickCountry(R.string.setting_country, selected = home()) { country ->
            store.settings = store.settings.copy(home = country)
            refreshCountry()
            refreshLists()
            refreshLog()
            checkResult.visibility = View.GONE
        }
    }

    // --- Държави ---------------------------------------------------------------------------

    private fun appLocale(): Locale = resources.configuration.locales[0]

    private fun countryName(c: Country, locale: Locale = appLocale()): String = Countries.name(c, locale)

    /** "🇧🇬 България · +359" */
    private fun countryLabel(c: Country): String = "${Countries.flag(c.iso)} ${countryName(c)} · +${c.code}"

    /** Диалог с всички държави и търсене по име (и на английски), ISO код или телефонен код. */
    private fun pickCountry(title: Int, selected: Country? = null, onPick: (Country) -> Unit) {
        val locale = appLocale()
        val collator = Collator.getInstance(locale)
        val all = Countries.ALL
            .map { CountryItem(it, countryName(it, locale), countryName(it, Locale.ENGLISH)) }
            .sortedWith { a, b -> collator.compare(a.name, b.name) }
        var shown = all

        val view = layoutInflater.inflate(R.layout.dialog_country, null)
        val search = view.findViewById<EditText>(R.id.search)
        val list = view.findViewById<ListView>(R.id.list)
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView ?: layoutInflater.inflate(R.layout.item_country, parent, false)
                val item = shown[position]
                row.findViewById<TextView>(R.id.flag).text = Countries.flag(item.country.iso)
                row.findViewById<TextView>(R.id.name).apply {
                    text = item.name
                    setTypeface(null, if (item.country == selected) Typeface.BOLD else Typeface.NORMAL)
                }
                row.findViewById<TextView>(R.id.code).text = "+${item.country.code}"
                return row
            }
        }
        list.adapter = adapter
        selected?.let { s -> list.setSelection(all.indexOfFirst { it.country == s }.coerceAtLeast(0)) }

        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(view)
            .setNegativeButton(R.string.cancel, null)
            .create()
        list.setOnItemClickListener { _, _, position, _ ->
            dialog.dismiss()
            onPick(shown[position].country)
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val query = s.toString().trim()
                shown = if (query.isEmpty()) all else all.filter { it.matches(query, locale) }
                adapter.notifyDataSetChanged()
                list.setSelection(0)
            }
        })
        dialog.show()
    }

    private class CountryItem(val country: Country, val name: String, val englishName: String) {
        fun matches(query: String, locale: Locale): Boolean {
            val digits = query.removePrefix("+").trim()
            if (digits.isNotEmpty() && digits.all { it in '0'..'9' }) return country.code.startsWith(digits)
            return name.lowercase(locale).contains(query.lowercase(locale)) ||
                englishName.lowercase(Locale.ENGLISH).contains(query.lowercase(Locale.ENGLISH)) ||
                country.iso.equals(query, ignoreCase = true)
        }
    }

    /** Пита за контактите само когато потребителят включи превключвателя или натисне бележката. */
    private fun askContacts(by: Switch?) {
        if (Contacts.canRead(this)) return
        contactsAskedAt = SystemClock.elapsedRealtime()
        contactsAskedBy = by
        requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
    }

    private fun refreshContactsHint() {
        // Контактите трябват на "Само контакти", на "Пускай чужди контакти" и на известието, за да не
        // се показва за контакт. Най-важното е "Само контакти": без достъп то не блокира нищо.
        val needed = swOnlyContacts.isChecked || swContacts.isChecked || swShowCountry.isChecked
        contactsHint.visibility = if (needed && !Contacts.canRead(this)) View.VISIBLE else View.GONE
        contactsHint.setText(
            when (hintSwitch()) {
                swOnlyContacts -> R.string.contacts_denied_only
                swContacts -> R.string.contacts_denied
                else -> R.string.contacts_denied_notice
            }
        )
    }

    /** За кой превключвател е бележката за контактите; null = само за известието за държавата. */
    private fun hintSwitch(): Switch? = when {
        swOnlyContacts.isChecked -> swOnlyContacts
        swContacts.isChecked -> swContacts
        else -> null
    }

    /**
     * Пита за известията (Android 13+), само когато потребителят включи "Показвай държавата". Пита и
     * за контактите: без тях контактите не могат да се различат и също получават известие. Те не са
     * задължителни: при отказ остава бележката под настройките.
     */
    private fun askNotifications() {
        val wanted = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
            if (!Contacts.canRead(this@MainActivity)) add(Manifest.permission.READ_CONTACTS)
        }
        if (wanted.isNotEmpty()) {
            notifyAskedAt = SystemClock.elapsedRealtime()
            requestPermissions(wanted.toTypedArray(), REQ_NOTIFY)
        } else if (!CallerNotifier.canPost(this)) {
            // Разрешението го има, но известията са спрени от настройките: там се пускат на ръка.
            openNotificationSettings()
        }
    }

    /** Същото като при контактите: отказ в диалога изключва превключвателя, пропуснат диалог отваря настройките. */
    private fun onNotificationsResult(permissions: Array<out String>) {
        if (CallerNotifier.canPost(this)) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Manifest.permission.POST_NOTIFICATIONS !in permissions) {
            // Питахме само за контактите, а известията са спрени от настройките.
            openNotificationSettings()
            return
        }
        val dialogSkipped = SystemClock.elapsedRealtime() - notifyAskedAt < PERMISSION_DIALOG_SKIPPED_MS &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        if (dialogSkipped) openNotificationSettings() else swShowCountry.isChecked = false
    }

    private fun openNotificationSettings() {
        toast(getString(R.string.notify_manual))
        tryStart(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, packageName)) ||
            tryStart(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private fun refreshNotifyHint() {
        notifyHint.visibility = if (swShowCountry.isChecked && !CallerNotifier.canPost(this)) View.VISIBLE else View.GONE
    }

    // --- Какво става с блокираното обаждане ------------------------------------------------

    private fun chooseBlockAction() {
        val actions = BlockAction.entries
        val labels = actions.map {
            when (it) {
                BlockAction.REJECT -> getString(R.string.block_reject)
                BlockAction.SILENCE -> getString(R.string.block_silence)
            }
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.setting_block_action)
            .setSingleChoiceItems(labels, actions.indexOf(store.blockAction)) { dialog, which ->
                dialog.dismiss()
                store.blockAction = actions[which]
                refreshBlockAction()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun refreshBlockAction() {
        blockActionValue.text = when (store.blockAction) {
            BlockAction.REJECT -> getString(R.string.block_reject_desc)
            BlockAction.SILENCE -> getString(R.string.block_silence_desc)
        }
    }

    // --- Известия --------------------------------------------------------------------------

    private fun chooseNotifyMode() {
        val modes = NotifyMode.entries
        val labels = arrayOf(getString(R.string.notify_off_choice), getString(R.string.notify_every), getString(R.string.notify_daily))
        AlertDialog.Builder(this)
            .setTitle(R.string.setting_notify)
            .setSingleChoiceItems(labels, modes.indexOf(store.notifyMode)) { dialog, which ->
                dialog.dismiss()
                val mode = modes[which]
                setNotifyMode(mode)
                when (mode) {
                    NotifyMode.OFF -> Unit
                    NotifyMode.EVERY_CALL -> askBlockedNotifications()
                    // Първо часът, после разрешението, за да не се появят два диалога един върху друг.
                    NotifyMode.DAILY -> pickSummaryTime { askBlockedNotifications() }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun pickSummaryTime(then: () -> Unit) {
        val minutes = store.summaryMinutes
        TimePickerDialog(
            this,
            { _, hour, minute ->
                store.summaryMinutes = hour * 60 + minute
                Notifier.schedule(this)
                refreshNotify()
            },
            minutes / 60,
            minutes % 60,
            DateFormat.is24HourFormat(this),
        ).apply {
            setTitle(R.string.notify_time_title)
            // Отказ оставя досегашния час (по подразбиране 20:00), обобщението остава включено.
            setOnDismissListener { then() }
            show()
        }
    }

    private fun setNotifyMode(mode: NotifyMode) {
        store.notifyMode = mode
        Notifier.schedule(this)
        refreshNotify()
    }

    /**
     * На Android 13+ иска разрешение за известия, само когато потребителят ги включи. Ако разрешението
     * е дадено, но известията са спрени от настройките (или на Android 10–12), отваря настройките им.
     */
    private fun askBlockedNotifications(fromHint: Boolean = false) {
        if (Notifier.canPost(this)) return
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            blockedNotifyAskedAt = SystemClock.elapsedRealtime()
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_BLOCKED_NOTIFY)
        } else if (fromHint) {
            openNotificationSettings()
        }
    }

    private fun onBlockedNotifyResult() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Notifier.canPost(this)) return
        // Като при контактите: след два отказа системата не показва диалога, тогава отваряме настройките.
        // Ако потребителят е отказал сам, изключваме известията.
        val dialogSkipped = SystemClock.elapsedRealtime() - blockedNotifyAskedAt < PERMISSION_DIALOG_SKIPPED_MS &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        if (dialogSkipped) {
            openNotificationSettings()
        } else if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            setNotifyMode(NotifyMode.OFF)
        }
    }

    private fun refreshNotify() {
        val mode = store.notifyMode
        notifyValue.text = when (mode) {
            NotifyMode.OFF -> getString(R.string.notify_off)
            NotifyMode.EVERY_CALL -> getString(R.string.notify_every_desc)
            NotifyMode.DAILY -> getString(R.string.notify_daily_desc, formatTime(store.summaryMinutes))
        }
        blockedNotifyHint.visibility = if (mode != NotifyMode.OFF && !Notifier.canPost(this)) View.VISIBLE else View.GONE
    }

    private fun formatTime(minutes: Int): String {
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
        }
        return DateFormat.getTimeFormat(this).format(c.time)
    }

    /**
     * Известието отваря приложението на списъка с блокирани обаждания. Превъртаме, след като
     * [showLog] го е попълнил (onResume винаги идва след това): иначе списъкът още е празен и
     * картата може да не стига до горния край. От Recents системата пак подава първоначалния
     * intent с extra-то, затова тогава не превъртаме.
     */
    private fun showLogIfAsked(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_SHOW_LOG, false) != true) return
        intent.removeExtra(EXTRA_SHOW_LOG)
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        scrollToLogPending = true
    }

    private fun scrollToLog() {
        val scroll = findViewById<ScrollView>(R.id.scroll)
        val card = findViewById<View>(R.id.logCard)
        // Редовете току-що са добавени: превъртаме след следващото подреждане, когато височината е вярна.
        scroll.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                scroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                scroll.smoothScrollTo(0, card.top)
            }
        })
        scroll.requestLayout()
    }

    // --- Бял и черен списък ----------------------------------------------------------------

    private fun addToList(white: Boolean) {
        val pattern = NumberRules.listPattern(listInput.text.toString(), home())
        if (pattern == null) {
            toast(getString(R.string.list_invalid))
            return
        }
        if (!addWithDuration(white, pattern)) return
        listInput.text.clear()
        // Изборът е за въведения номер: следващият временен запис се прави нарочно, а не защото
        // изборът е останал от предишния.
        durationChoice = 0
        durationDate = null
        showDuration()
    }

    /** Добавя записа за избраното време ([durationChoice]). false, ако избраната дата вече е минала. */
    private fun addWithDuration(white: Boolean, pattern: String): Boolean {
        val now = System.currentTimeMillis()
        val until = newEntryUntil(now)
        if (until != 0L && until <= now) {
            toast(getString(R.string.list_date_passed))
            return false
        }
        store.addToList(white, pattern, until)
        refreshLists()
        toast(Texts.addedToList(this, white, pattern, until))
        return true
    }

    /**
     * От "Последни обаждания", лога и статистиката: бутоните там казват "Винаги…", затова записът е
     * постоянен, дори ако преди е бил временен.
     */
    private fun addForever(white: Boolean, pattern: String) {
        store.addToList(white, pattern)
        refreshLists()
        toast(Texts.addedToList(this, white, pattern, 0))
    }

    /** Краят на нов запис според избора: 0 = завинаги, а "До дата…" важи до края на този ден. */
    private fun newEntryUntil(now: Long): Long {
        if (durationChoice == DURATION_DATE) {
            val date = durationDate ?: return 0
            return date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
        }
        val ms = DURATIONS.getOrNull(durationChoice)?.second ?: 0L
        return if (ms == 0L) 0 else now + ms
    }

    /** "Завинаги", "1 час" или "До 14 дек 2026": избраното време за нов запис. */
    private fun durationLabel(): String = if (durationChoice == DURATION_DATE) {
        val locale = appLocale()
        val date = durationDate?.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMyyyy"), locale))
        getString(R.string.duration_until_date, date)
    } else {
        getString(DURATIONS[durationChoice].first)
    }

    /** Бутонът "Да остане в списъка: …" и текстът на бутоните за добавяне ("Винаги…" само за завинаги). */
    private fun showDuration() {
        listDuration.text = getString(R.string.list_duration, durationLabel())
        val forever = durationChoice == 0
        addAllow.setText(if (forever) R.string.add_allow else R.string.add_allow_temp)
        addBlock.setText(if (forever) R.string.add_block else R.string.add_block_temp)
    }

    private fun chooseDuration() {
        val labels = (DURATIONS.map { getString(it.first) } + getString(R.string.duration_date)).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.duration_title)
            .setSingleChoiceItems(labels, durationChoice) { dialog, which ->
                dialog.dismiss()
                if (which == DURATION_DATE) {
                    pickDurationDate()
                } else {
                    durationChoice = which
                    durationDate = null
                    showDuration()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Датата, до чийто край да важи записът. Отказът оставя досегашния избор. */
    private fun pickDurationDate() {
        val today = LocalDate.now()
        val initial = durationDate ?: today.plusDays(1)
        DatePickerDialog(
            this,
            { _, year, month, day ->
                durationDate = LocalDate.of(year, month + 1, day)
                durationChoice = DURATION_DATE
                showDuration()
            },
            initial.year,
            initial.monthValue - 1,
            initial.dayOfMonth,
        ).apply {
            datePicker.minDate = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            show()
        }
    }

    /** Цяла държава като префикс (+44*): избор от списъка, после в кой списък да отиде. */
    private fun addCountry() {
        pickCountry(R.string.add_country_title) { country ->
            val pattern = "+${country.code}*"
            // Държавата получава избраното време, без да го нулира: то е за въведения номер. Затова
            // диалогът казва колко ще остане записът.
            val forever = durationChoice == 0
            var message = getString(R.string.add_country_text, pattern)
            if (!forever) message += "\n\n" + getString(R.string.list_duration, durationLabel())
            AlertDialog.Builder(this)
                .setTitle(countryLabel(country))
                .setMessage(message)
                .setPositiveButton(if (forever) R.string.add_block else R.string.add_block_temp) { _, _ ->
                    addWithDuration(white = false, pattern)
                }
                .setNeutralButton(if (forever) R.string.add_allow else R.string.add_allow_temp) { _, _ ->
                    addWithDuration(white = true, pattern)
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun refreshLists() {
        val now = System.currentTimeMillis()
        val lists = store.lists(now)
        allowedTitle.text = getString(R.string.list_allowed, lists.white.size)
        blockedTitle.text = getString(R.string.list_blocked, lists.black.size)
        fillList(allowedBox, lists.white, lists, now, white = true)
        fillList(blockedBox, lists.black, lists, now, white = false)
        // Номер, добавен в списък, излиза от "Последни обаждания", а с изтичането на записа се връща.
        showRecent()
        // Следващото опресняване: когато се смени някой текст "Остават…" (най-късно в края на записа).
        // Това маха и опресняването, поискано от слушателя заради чистенето в store.lists() по-горе.
        allowedBox.removeCallbacks(listsTick)
        lists.nextTimeLeftChange(now)?.let { next ->
            allowedBox.postDelayed(listsTick, (next - now).coerceAtLeast(1))
        }
    }

    private fun fillList(box: LinearLayout, entries: Set<String>, lists: NumberLists, now: Long, white: Boolean) {
        box.removeAllViews()
        if (entries.isEmpty()) {
            box.addView(TextView(this).apply {
                setTextAppearance(R.style.Text_Caption)
                setText(R.string.list_empty)
                setPadding(0, px(6), 0, px(6))
            })
            return
        }
        val home = home()
        for (pattern in entries.sorted()) {
            val row = layoutInflater.inflate(R.layout.item_list_entry, box, false)
            row.findViewById<View>(R.id.dot).setBackgroundResource(if (white) R.drawable.dot_allow else R.drawable.dot_block)
            row.findViewById<TextView>(R.id.number).text = pattern
            Countries.forNumber(pattern.removeSuffix("*"), preferred = home)?.let { country ->
                row.findViewById<TextView>(R.id.country).apply {
                    text = "${Countries.flag(country.iso)} ${countryName(country)}"
                    visibility = View.VISIBLE
                }
            }
            lists.expires[pattern]?.let { until ->
                row.findViewById<TextView>(R.id.expires).apply {
                    text = timeLeftText(TimeLeft.of(until, now))
                    visibility = View.VISIBLE
                }
            }
            row.findViewById<View>(R.id.remove).apply {
                contentDescription = getString(R.string.list_remove_title, pattern)
                setOnClickListener { confirmRemove(white, pattern) }
            }
            box.addView(row)
        }
    }

    private fun timeLeftText(left: TimeLeft): String {
        val res = when (left.unit) {
            TimeLeft.Unit.MINUTES -> R.plurals.list_left_minutes
            TimeLeft.Unit.HOURS -> R.plurals.list_left_hours
            TimeLeft.Unit.DAYS -> R.plurals.list_left_days
        }
        return resources.getQuantityString(res, left.amount, left.amount)
    }

    private fun confirmRemove(white: Boolean, pattern: String) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.list_remove_title, pattern))
            .setMessage(if (white) R.string.list_remove_allow_text else R.string.list_remove_block_text)
            .setPositiveButton(R.string.remove) { _, _ ->
                store.removeFromList(white, pattern)
                refreshLists()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Провери номер ---------------------------------------------------------------------

    private fun checkNumber() {
        val number = checkInput.text.toString()
        if (number.isBlank()) return
        val settings = store.settings
        val lists = store.lists()
        // Търсенето в контактите е I/O: правим го във фонова нишка, както при истинско обаждане.
        io.execute {
            val found = if (NumberRules.needsContactCheck(number, settings, lists)) Contacts.lookup(this, number) else false
            val v = NumberRules.decide(number, found == true, settings, lists, contactsReadable = found != null)
            runOnUiThread { if (!isDestroyed) showCheckResult(v, settings.home) }
        }
    }

    private fun showCheckResult(v: Verdict, home: Country) {
        checkResult.visibility = View.VISIBLE
        checkResult.setBackgroundResource(if (v.allow) R.drawable.bg_pill_allow else R.drawable.bg_pill_block)
        checkResult.setTextColor(getColor(if (v.allow) R.color.on_primary_container else R.color.on_danger_container))
        checkResult.text = getString(if (v.allow) R.string.check_allow else R.string.check_block) +
            " · " + reasonText(v.reason, home)
    }

    // --- Блокирани обаждания ---------------------------------------------------------------

    /** Файловете се четат във фонова нишка; на екрана се показват само последните [LOG_ROWS] записа. */
    private fun refreshLog() {
        io.execute {
            val entries = store.blocked()
            val total = store.totalBlocked()
            val stats = store.stats()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                showLog(entries, total)
                this.stats = stats
                showStats()
            }
        }
    }

    // --- Последни обаждания ---------------------------------------------------------------

    private fun refreshRecent() {
        io.execute {
            val recent = store.recent()
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                this.recent = recent
                showRecent()
            }
        }
    }

    /**
     * Пуснатите обаждания, по един ред на номер (последното му обаждане). Номерата, които вече са
     * в някой списък, не се показват: решават се от него, а не от правилото, което ги е пуснало.
     * Номерата са записани в международен вид, затова не зависят от текущо избраната държава.
     */
    private fun showRecent() {
        val entries = recent ?: return
        val home = home()
        val lists = store.lists()
        val rows = entries
            .mapNotNull { e -> NumberRules.listPattern(e.number, home)?.let { it to e } }
            .distinctBy { it.first }
            .filter { !NumberRules.isListed(it.first, home, lists) }
        recentEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        recentHint.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        // Скритите (вече в списък) записи не се виждат, затова без редове бутонът само би объркал.
        clearRecent.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE

        val locale = appLocale()
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMjmm"), locale)
        recentBox.removeAllViews()
        for ((pattern, e) in rows) {
            val row = layoutInflater.inflate(R.layout.item_recent, recentBox, false)
            row.findViewById<TextView>(R.id.number).text = e.number
            // "Номер от България" е държавата на самия номер, не на избраната сега.
            val country = Countries.forNumber(pattern, preferred = home) ?: home
            row.findViewById<TextView>(R.id.detail).text = "${logReasonText(e.reason, country)} · ${format.format(Date(e.time))}"
            row.findViewById<View>(R.id.block).apply {
                contentDescription = getString(R.string.recent_block_desc, e.number)
                setOnClickListener { addRecentToList(white = false, pattern) }
            }
            row.setOnClickListener { chooseRecentList(e.number, pattern) }
            recentBox.addView(row)
        }
    }

    private fun chooseRecentList(number: String, pattern: String) {
        AlertDialog.Builder(this)
            .setTitle(number)
            .setMessage(R.string.recent_choice_text)
            .setPositiveButton(R.string.add_block) { _, _ -> addRecentToList(white = false, pattern) }
            .setNeutralButton(R.string.add_allow) { _, _ -> addRecentToList(white = true, pattern) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun addRecentToList(white: Boolean, pattern: String) = addForever(white, pattern)

    private fun confirmClearRecent() {
        AlertDialog.Builder(this)
            .setTitle(R.string.recent_clear_title)
            .setMessage(R.string.recent_clear_text)
            .setPositiveButton(R.string.log_clear) { _, _ -> io.execute { store.clearRecent() } }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // --- Статистика ------------------------------------------------------------------------

    private fun setStatsRange(days: Int) {
        statsDays = days
        showStats()
    }

    private fun showStats() {
        val stats = stats ?: return
        val locale = appLocale()
        val home = home()
        statsEmpty.visibility = if (stats.isEmpty()) View.VISIBLE else View.GONE
        statsContent.visibility = if (stats.isEmpty()) View.GONE else View.VISIBLE
        resetStats.visibility = if (stats.isEmpty()) View.GONE else View.VISIBLE
        val sinceFormat = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMyyyy"), locale)
        statsSince.text = getString(R.string.stats_since, sinceFormat.format(Date(stats.since)))
        statsSince.visibility = statsContent.visibility
        if (stats.isEmpty()) return

        for ((chip, days) in listOf(range7 to 7, range30 to 30)) {
            val selected = days == statsDays
            chip.setBackgroundResource(if (selected) R.drawable.bg_chip_selected else R.drawable.bg_chip)
            chip.setTextColor(getColor(if (selected) R.color.on_primary_container else R.color.on_surface_variant))
            chip.isSelected = selected
        }

        val today = Store.day(System.currentTimeMillis())
        val values = stats.lastDays(today, statsDays)
        val sum = values.sum()
        statsSummary.text = resources.getQuantityString(R.plurals.stats_last_days, sum, sum, statsDays)
        // 7 дни: денят от седмицата под всеки стълб. 30 дни: датата под всеки седми, като последният е днес.
        val labelFormat = DateTimeFormatter.ofPattern(
            DateFormat.getBestDateTimePattern(locale, if (statsDays <= 7) "EEE" else "dMMM"), locale,
        )
        val labels = values.indices.map { i ->
            val daysAgo = values.size - 1 - i
            if (statsDays <= 7 || daysAgo % 7 == 0) LocalDate.ofEpochDay(today - daysAgo).format(labelFormat) else null
        }
        statsChart.setData(values, labels, showValues = statsDays <= 7)
        statsChart.contentDescription = statsSummary.text

        fillStats(statsReasons, stats.topReasons()) { code ->
            Reason.of(code)?.let { reasonText(it, home) } ?: code
        }
        val countries = stats.topCountries(TOP_ROWS)
        statsCountriesTitle.visibility = if (countries.isEmpty()) View.GONE else View.VISIBLE
        fillStats(statsCountries, countries) { iso ->
            Countries.byIso(iso)?.let { "${Countries.flag(it.iso)} ${countryName(it)}" }
                ?: getString(R.string.stats_unknown_country)
        }
        val numbers = stats.topNumbers(TOP_ROWS)
        statsNumbersTitle.visibility = if (numbers.isEmpty()) View.GONE else View.VISIBLE
        fillStats(statsNumbers, numbers, onClick = { confirmAllow(it) }) { it }
    }

    private fun fillStats(
        box: LinearLayout,
        rows: List<Pair<String, Int>>,
        onClick: ((String) -> Unit)? = null,
        label: (String) -> String,
    ) {
        box.removeAllViews()
        for ((key, count) in rows) {
            val row = layoutInflater.inflate(R.layout.item_stat, box, false)
            row.findViewById<TextView>(R.id.label).text = label(key)
            row.findViewById<TextView>(R.id.count).text = count.toString()
            if (onClick != null) row.setOnClickListener { onClick(key) } else row.background = null
            box.addView(row)
        }
    }

    private fun confirmResetStats() {
        AlertDialog.Builder(this)
            .setTitle(R.string.stats_reset_title)
            .setMessage(R.string.stats_reset_text)
            .setPositiveButton(R.string.stats_reset) { _, _ -> io.execute {
                store.resetStats()
                ProtectionWidget.update(this)
            } }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showLog(entries: List<Store.Entry>, total: Long) {
        blockedCount.text = if (total == 0L) {
            getString(R.string.log_empty)
        } else {
            val n = total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            resources.getQuantityString(R.plurals.blocked_count, n, n)
        }
        logEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        logHint.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        logMore.visibility = if (entries.size > LOG_ROWS) View.VISIBLE else View.GONE
        logMore.text = getString(R.string.log_more, LOG_ROWS, entries.size)

        val locale = appLocale()
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMjmm"), locale)
        val home = home()
        logBox.removeAllViews()
        for (e in entries.take(LOG_ROWS)) {
            val row = layoutInflater.inflate(R.layout.item_blocked, logBox, false)
            val hidden = Texts.isHidden(e.number)
            val time = format.format(Date(e.time))
            row.findViewById<TextView>(R.id.number).text = if (hidden) getString(R.string.hidden_number) else e.number
            // При скрит номер причината е същата като заглавието, затова показваме само часа.
            row.findViewById<TextView>(R.id.detail).text = if (hidden) time else "${logReasonText(e.reason, home)} · $time"
            val pattern = if (hidden) null else NumberRules.listPattern(e.number, home)
            if (pattern != null) row.setOnClickListener { confirmAllow(pattern) }
            logBox.addView(row)
        }
        if (scrollToLogPending) {
            scrollToLogPending = false
            scrollToLog()
        }
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.log_clear_title)
            .setMessage(R.string.log_clear_text)
            .setPositiveButton(R.string.log_clear) { _, _ -> io.execute { store.clear() } }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmAllow(pattern: String) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.log_allow_title, pattern))
            .setMessage(R.string.log_allow_text)
            .setPositiveButton(R.string.allow) { _, _ -> addForever(white = true, pattern) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun reasonText(r: Reason, home: Country): String = Texts.reason(this, r, home)

    private fun logReasonText(code: String, home: Country): String = Texts.logReason(this, code, home)

    // --- Език, запис, помощни --------------------------------------------------------------

    private fun chooseLanguage() {
        val labels = arrayOf(getString(R.string.language_en), getString(R.string.language_bg))
        AlertDialog.Builder(this)
            .setTitle(R.string.language_title)
            .setSingleChoiceItems(labels, Lang.ALL.indexOf(Lang.current(this))) { dialog, which ->
                dialog.dismiss()
                Lang.set(this, Lang.ALL[which])
            }
            .show()
    }

    private fun drawEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        // Горе съдържанието спира под лентата на часовника; долу минава под навигацията (clipToPadding=false).
        val scroll = findViewById<View>(R.id.scroll)
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { v, insets ->
            val (left, top, right, bottom) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                listOf(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                listOf(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
                )
            }
            v.setPadding(left, top, right, 0)
            scroll.setPadding(0, 0, 0, bottom)
            insets
        }
    }

    private fun versionName(): String =
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    private fun tryStart(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()

    companion object {
        /** С този extra известията отварят екрана на списъка с блокирани обаждания. */
        const val EXTRA_SHOW_LOG = "show_log"
        private const val REQ_ROLE = 1
        private const val REQ_CONTACTS = 2
        /** Известия за "Показвай държавата на обаждащия се". */
        private const val REQ_NOTIFY = 3
        /** Известия за блокираните обаждания. */
        private const val REQ_BLOCKED_NOTIFY = 4
        private const val LOG_ROWS = 50
        private const val ROLE_DIALOG_SKIPPED_MS = 500L
        private const val PERMISSION_DIALOG_SKIPPED_MS = 500L
        private const val TOP_ROWS = 5
        private const val STATE_STATS_DAYS = "stats_days"
        private const val STATE_CONTACTS_ASKED_AT = "contacts_asked_at"
        private const val STATE_CONTACTS_ASKED_BY = "contacts_asked_by"
        private const val STATE_DURATION = "list_duration"
        private const val STATE_DURATION_DATE = "list_duration_date"

        private const val HOUR_MS = 60 * 60 * 1000L
        private const val DAY_MS = 24 * HOUR_MS

        /** Изборът "За колко време" за нов запис: текст и продължителност (0 = завинаги). */
        private val DURATIONS = listOf(
            R.string.duration_forever to 0L,
            R.string.duration_hour to HOUR_MS,
            R.string.duration_day to DAY_MS,
            R.string.duration_week to 7 * DAY_MS,
            R.string.duration_month to 30 * DAY_MS,
        )

        /** Редът "До дата…" след [DURATIONS]. */
        private val DURATION_DATE = DURATIONS.size    }
}
