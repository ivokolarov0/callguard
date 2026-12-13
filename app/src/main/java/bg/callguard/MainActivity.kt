package bg.callguard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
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
import android.view.Gravity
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
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.Collator
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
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
    private lateinit var schedulesBox: LinearLayout
    private lateinit var listInput: EditText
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
    /** Графиците почват и свършват без запис в настройките: докато екранът е отворен, проверяваме всяка минута. */
    private val scheduleTick = Runnable { onScheduleTick() }
    /** Активните режими при последната проверка; при смяна "Провери номер" вече не важи. */
    private var shownModes: Set<ScheduleMode>? = null
    private val dateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            showStats()
            // Смяна на часа или часовата зона може да включи или изключи график.
            onScheduleTick()
        }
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
        schedulesBox = findViewById(R.id.schedulesBox)
        listInput = findViewById(R.id.listInput)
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
        findViewById<View>(R.id.addSchedule).setOnClickListener { editSchedule(null) }
        findViewById<View>(R.id.addAllow).setOnClickListener { addToList(white = true) }
        findViewById<View>(R.id.addBlock).setOnClickListener { addToList(white = false) }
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
        refreshSchedules()
        refreshLists()
        refreshLog()
        refreshRecent()
        logListener = store.onLogChanged { refreshLog() }
        recentListener = store.onRecentChanged { refreshRecent() }
        listsListener = store.onListsChanged { refreshLists() }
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
        statusCard.removeCallbacks(scheduleTick)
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
        val schedules = store.schedules
        val schedule = if (on) Schedules.shown(Schedules.active(schedules, LocalDateTime.now())) else null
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
                schedule != null -> R.string.status_schedule_title
                on -> R.string.status_on_title
                else -> R.string.status_paused_title
            },
        )
        statusText.text = when {
            !role -> getString(R.string.status_off_text)
            schedule != null -> scheduleStatus(schedules, schedule.mode)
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
        statusCard.removeCallbacks(scheduleTick)
        if (schedules.isNotEmpty()) {
            // Малко след началото на следващата минута: графиците са с точност до минута.
            val now = System.currentTimeMillis()
            statusCard.postDelayed(scheduleTick, MINUTE_MS - now % MINUTE_MS + 500)
        }
    }

    /**
     * "До 07:00 звънят само…" с истинския край на режима: при цял ден или графици един след друг той
     * не е краят на един график. Ако е друг ден, с деня ("До пн 00:00"); ако не свършва, без час.
     */
    private fun scheduleStatus(schedules: List<Schedule>, mode: ScheduleMode): String {
        val now = LocalDateTime.now()
        val until = Schedules.activeUntil(schedules, mode, now)
            ?: return getString(
                when (mode) {
                    ScheduleMode.LIST_AND_CONTACTS -> R.string.status_schedule_contacts_always
                    ScheduleMode.ALLOWED_LIST -> R.string.status_schedule_allowed_always
                    ScheduleMode.SILENCE_ALL -> R.string.status_schedule_silence_always
                },
            )
        val time = if (until.toLocalDate() == now.toLocalDate()) {
            formatTime(until.hour * 60 + until.minute)
        } else {
            until.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(appLocale(), timeSkeleton("EEE")), appLocale()))
        }
        return getString(
            when (mode) {
                ScheduleMode.LIST_AND_CONTACTS -> R.string.status_schedule_contacts
                ScheduleMode.ALLOWED_LIST -> R.string.status_schedule_allowed
                ScheduleMode.SILENCE_ALL -> R.string.status_schedule_silence
            },
            time,
        )
    }

    /** Скелет за час по формата на телефона (12/24 часа), с [prefix] пред него. */
    private fun timeSkeleton(prefix: String): String = prefix + if (DateFormat.is24HourFormat(this)) "Hmm" else "hmm"

    /** Всяка минута, докато има графици: картата, "Активен сега" в списъка и резултатът от проверката. */
    private fun onScheduleTick() {
        refreshStatus()
        showSchedules()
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
        // Контактите трябват на "Само контакти", на графика "белият списък и контактите", на "Пускай
        // чужди контакти" и на известието, за да не се показва за контакт. Най-важни са първите две:
        // без достъп те не блокират нищо.
        val schedule = scheduleNeedsContacts()
        val needed = swOnlyContacts.isChecked || schedule || swContacts.isChecked || swShowCountry.isChecked
        contactsHint.visibility = if (needed && !Contacts.canRead(this)) View.VISIBLE else View.GONE
        contactsHint.setText(
            when {
                swOnlyContacts.isChecked -> R.string.contacts_denied_only
                schedule -> R.string.contacts_denied_schedule
                swContacts.isChecked -> R.string.contacts_denied
                else -> R.string.contacts_denied_notice
            }
        )
    }

    /**
     * Кой превключвател да се изключи при отказ от бележката за контактите; null = никой (графикът
     * не е превключвател, а известието за държавата има своя бележка).
     */
    private fun hintSwitch(): Switch? = when {
        swOnlyContacts.isChecked -> swOnlyContacts
        swContacts.isChecked -> swContacts
        else -> null
    }

    private fun scheduleNeedsContacts(): Boolean = store.schedules.any { it.mode == ScheduleMode.LIST_AND_CONTACTS }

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

    // --- Графици ---------------------------------------------------------------------------

    private fun refreshSchedules() {
        showSchedules()
        refreshContactsHint()
    }

    private fun showSchedules() {
        val schedules = store.schedules
        val now = LocalDateTime.now()
        // Графикът е почнал или свършил: резултатът от "Провери номер" може вече да не е верен.
        val modes = Schedules.modes(schedules, now)
        if (shownModes != null && shownModes != modes) checkResult.visibility = View.GONE
        shownModes = modes

        schedulesBox.removeAllViews()
        for (s in schedules) {
            val row = layoutInflater.inflate(R.layout.item_schedule, schedulesBox, false)
            row.findViewById<TextView>(R.id.label).text = scheduleLabel(s)
            val mode = getString(modeRes(s.mode))
            row.findViewById<TextView>(R.id.mode).text =
                if (s.isActive(now)) getString(R.string.schedule_active_now, mode) else mode
            row.setOnClickListener { editSchedule(s) }
            row.findViewById<View>(R.id.remove).apply {
                contentDescription = getString(R.string.schedule_remove_title)
                setOnClickListener { confirmRemoveSchedule(s) }
            }
            schedulesBox.addView(row)
        }
    }

    private fun modeRes(mode: ScheduleMode): Int = when (mode) {
        ScheduleMode.LIST_AND_CONTACTS -> R.string.schedule_mode_contacts
        ScheduleMode.ALLOWED_LIST -> R.string.schedule_mode_allowed
        ScheduleMode.SILENCE_ALL -> R.string.schedule_mode_silence
    }

    /** "22:00–07:00 · Всеки ден" или "Цял ден · Събота и неделя". */
    private fun scheduleLabel(s: Schedule): String {
        val time = if (s.allDay) getString(R.string.schedule_all_day)
        else getString(R.string.schedule_range, formatTime(s.start), formatTime(s.end))
        return getString(R.string.schedule_when, time, daysText(s.days))
    }

    /** Дните от седмицата в реда за региона на телефона (в САЩ от неделя, в Европа от понеделник). */
    private fun weekDays(): List<DayOfWeek> {
        val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        return (0L..6L).map { first.plus(it) }
    }

    private fun daysText(days: Set<DayOfWeek>): String = when {
        days.size == 7 -> getString(R.string.schedule_every_day)
        days == WEEKDAYS -> getString(R.string.schedule_weekdays)
        days == WEEKEND -> getString(R.string.schedule_weekends)
        else -> weekDays().filter { it in days }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, appLocale()) }
    }

    /** Нов график ([existing] = null) или промяна. По подразбиране: нощем, всеки ден, пускай само списъка и контактите. */
    private fun editSchedule(existing: Schedule?) {
        val view = layoutInflater.inflate(R.layout.dialog_schedule, null)
        var start = existing?.start ?: DEFAULT_SCHEDULE_START
        var end = existing?.end ?: DEFAULT_SCHEDULE_END
        val days = existing?.days?.toMutableSet() ?: DayOfWeek.entries.toMutableSet()

        val startValue = view.findViewById<TextView>(R.id.startValue)
        val endValue = view.findViewById<TextView>(R.id.endValue)
        val spanNote = view.findViewById<TextView>(R.id.spanNote)
        fun showTimes() {
            startValue.text = formatTime(start)
            endValue.text = formatTime(end)
            spanNote.visibility = if (start >= end) View.VISIBLE else View.GONE
            spanNote.text = if (start == end) getString(R.string.schedule_whole_day)
            else getString(R.string.schedule_next_day, formatTime(end))
        }
        showTimes()
        view.findViewById<View>(R.id.rowStart).setOnClickListener {
            pickTime(R.string.schedule_start, start) { start = it; showTimes() }
        }
        view.findViewById<View>(R.id.rowEnd).setOnClickListener {
            pickTime(R.string.schedule_end, end) { end = it; showTimes() }
        }

        val dayBox = view.findViewById<LinearLayout>(R.id.days)
        for ((i, day) in weekDays().withIndex()) {
            dayBox.addView(TextView(this).apply {
                setTextAppearance(R.style.Text_Label)
                gravity = Gravity.CENTER
                text = day.getDisplayName(TextStyle.SHORT, appLocale())
                contentDescription = day.getDisplayName(TextStyle.FULL, appLocale())
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, px(36), 1f).apply { if (i > 0) marginStart = px(4) }
                fun show() {
                    val on = day in days
                    isSelected = on
                    setBackgroundResource(if (on) R.drawable.bg_chip_selected else R.drawable.bg_chip)
                    setTextColor(getColor(if (on) R.color.on_primary_container else R.color.on_surface_variant))
                }
                show()
                setOnClickListener {
                    if (!days.remove(day)) days.add(day)
                    show()
                }
            })
        }

        val modeIds = mapOf(
            ScheduleMode.LIST_AND_CONTACTS to R.id.modeContacts,
            ScheduleMode.ALLOWED_LIST to R.id.modeAllowed,
            ScheduleMode.SILENCE_ALL to R.id.modeSilence,
        )
        val modeGroup = view.findViewById<RadioGroup>(R.id.modes)
        modeGroup.check(modeIds.getValue(existing?.mode ?: ScheduleMode.LIST_AND_CONTACTS))

        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) R.string.schedule_add_title else R.string.schedule_edit_title)
            .setView(view)
            .setPositiveButton(R.string.schedule_save, null)
            .setNegativeButton(R.string.cancel, null)
        if (existing != null) builder.setNeutralButton(R.string.remove) { _, _ -> confirmRemoveSchedule(existing) }
        val dialog = builder.create()
        dialog.setOnShowListener {
            // Без дни графикът не важи никога: диалогът остава отворен.
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (days.isEmpty()) {
                    toast(getString(R.string.schedule_no_days))
                    return@setOnClickListener
                }
                val mode = modeIds.entries.first { it.value == modeGroup.checkedRadioButtonId }.key
                dialog.dismiss()
                saveSchedule(Schedule(existing?.id ?: System.currentTimeMillis(), start, end, days.toSet(), mode), existing?.mode)
            }
        }
        dialog.show()
    }

    private fun pickTime(title: Int, minutes: Int, onPick: (Int) -> Unit) {
        TimePickerDialog(
            this,
            { _, hour, minute -> onPick(hour * 60 + minute) },
            minutes / 60,
            minutes % 60,
            DateFormat.is24HourFormat(this),
        ).apply {
            setTitle(title)
            show()
        }
    }

    /** Нов график отива накрая, промененият остава на мястото си. */
    private fun saveSchedule(schedule: Schedule, oldMode: ScheduleMode?) {
        val old = store.schedules
        store.schedules = if (old.any { it.id == schedule.id }) {
            old.map { if (it.id == schedule.id) schedule else it }
        } else {
            old + schedule
        }
        onSchedulesChanged()
        // Без достъп до контактите този режим не блокира никого: питаме, щом бъде избран. При промяна
        // само на часовете не питаме пак: след два отказа това би отваряло настройките при всеки запис,
        // а бележката под настройките остава.
        if (schedule.mode == ScheduleMode.LIST_AND_CONTACTS && oldMode != ScheduleMode.LIST_AND_CONTACTS) askContacts(null)
    }

    private fun confirmRemoveSchedule(schedule: Schedule) {
        AlertDialog.Builder(this)
            .setTitle(R.string.schedule_remove_title)
            .setMessage(getString(R.string.schedule_remove_text, scheduleLabel(schedule)))
            .setPositiveButton(R.string.remove) { _, _ ->
                store.schedules = store.schedules.filter { it.id != schedule.id }
                onSchedulesChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun onSchedulesChanged() {
        checkResult.visibility = View.GONE
        refreshSchedules()
        refreshStatus()
    }

    // --- Бял и черен списък ----------------------------------------------------------------

    private fun addToList(white: Boolean) {
        val pattern = NumberRules.listPattern(listInput.text.toString(), home())
        if (pattern == null) {
            toast(getString(R.string.list_invalid))
            return
        }
        store.addToList(white, pattern)
        listInput.text.clear()
        refreshLists()
        toast(getString(if (white) R.string.list_added_allow else R.string.list_added_block, pattern))
    }

    /** Цяла държава като префикс (+44*): избор от списъка, после в кой списък да отиде. */
    private fun addCountry() {
        pickCountry(R.string.add_country_title) { country ->
            val pattern = "+${country.code}*"
            fun add(white: Boolean) {
                store.addToList(white, pattern)
                refreshLists()
                toast(getString(if (white) R.string.list_added_allow else R.string.list_added_block, pattern))
            }
            AlertDialog.Builder(this)
                .setTitle(countryLabel(country))
                .setMessage(getString(R.string.add_country_text, pattern))
                .setPositiveButton(R.string.add_block) { _, _ -> add(white = false) }
                .setNeutralButton(R.string.add_allow) { _, _ -> add(white = true) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun refreshLists() {
        val lists = store.lists()
        allowedTitle.text = getString(R.string.list_allowed, lists.white.size)
        blockedTitle.text = getString(R.string.list_blocked, lists.black.size)
        fillList(allowedBox, lists.white, white = true)
        fillList(blockedBox, lists.black, white = false)
        // Номер, добавен в списък, излиза от "Последни обаждания".
        showRecent()
    }

    private fun fillList(box: LinearLayout, entries: Set<String>, white: Boolean) {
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
            row.findViewById<View>(R.id.remove).apply {
                contentDescription = getString(R.string.list_remove_title, pattern)
                setOnClickListener { confirmRemove(white, pattern) }
            }
            box.addView(row)
        }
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
            val checked = NumberRules.needsContactCheck(number, settings, lists)
            val found = if (checked) Contacts.lookup(this, number) else false
            val readable = if (checked) found != null else Contacts.canRead(this)
            val v = NumberRules.decide(number, found == true, settings, lists, contactsReadable = readable)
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

    private fun addRecentToList(white: Boolean, pattern: String) {
        store.addToList(white, pattern)
        refreshLists()
        toast(getString(if (white) R.string.list_added_allow else R.string.list_added_block, pattern))
    }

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
            // Заглушен от графика номер не би звъннал и от белия списък: "Винаги пускай" само би объркало.
            val silenced = e.reason == Reason.SCHEDULE_SILENCED.name
            val pattern = if (hidden || silenced) null else NumberRules.listPattern(e.number, home)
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
            .setPositiveButton(R.string.allow) { _, _ ->
                store.addToList(true, pattern)
                refreshLists()
                toast(getString(R.string.list_added_allow, pattern))
            }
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
        private const val MINUTE_MS = 60_000L
        private const val DEFAULT_SCHEDULE_START = 22 * 60
        private const val DEFAULT_SCHEDULE_END = 7 * 60
        private val WEEKDAYS = setOf(
            DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY,
        )
        private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        private const val STATE_STATS_DAYS = "stats_days"
        private const val STATE_CONTACTS_ASKED_AT = "contacts_asked_at"
        private const val STATE_CONTACTS_ASKED_BY = "contacts_asked_by"
    }
}
