package bg.callguard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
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
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.Collator
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Един екран: състояние, настройки, списъци, проверка на номер, статистика, лог на блокираните. */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var statusCard: View
    private lateinit var statusIcon: ImageView
    private lateinit var statusTitle: TextView
    private lateinit var statusText: TextView
    private lateinit var enableButton: Button
    private lateinit var blockedCount: TextView
    private lateinit var countryValue: TextView
    private lateinit var enabledDesc: TextView
    private lateinit var swEnabled: Switch
    private lateinit var swContacts: Switch
    private lateinit var swHidden: Switch
    private lateinit var contactsHint: TextView
    private lateinit var listInput: EditText
    private lateinit var allowedTitle: TextView
    private lateinit var allowedBox: LinearLayout
    private lateinit var blockedTitle: TextView
    private lateinit var blockedBox: LinearLayout
    private lateinit var checkInput: EditText
    private lateinit var checkResult: TextView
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
    private val dateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = showStats()
    }
    private val io = Executors.newSingleThreadExecutor()
    private var roleRequestedAt = 0L
    private var contactsAskedAt = 0L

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
        blockedCount = findViewById(R.id.blockedCount)
        countryValue = findViewById(R.id.countryValue)
        enabledDesc = findViewById(R.id.enabledDesc)
        swEnabled = findViewById(R.id.swEnabled)
        swContacts = findViewById(R.id.swContacts)
        swHidden = findViewById(R.id.swHidden)
        contactsHint = findViewById(R.id.contactsHint)
        listInput = findViewById(R.id.listInput)
        allowedTitle = findViewById(R.id.allowedTitle)
        allowedBox = findViewById(R.id.allowedBox)
        blockedTitle = findViewById(R.id.blockedTitle)
        blockedBox = findViewById(R.id.blockedBox)
        checkInput = findViewById(R.id.checkInput)
        checkResult = findViewById(R.id.checkResult)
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

        // Стойностите се задават преди слушателите, за да не се запишат обратно при старт.
        val s = store.settings
        swEnabled.isChecked = s.enabled
        swContacts.isChecked = s.allowContacts
        swHidden.isChecked = s.allowHidden
        swEnabled.setOnCheckedChangeListener { _, _ -> saveSettings() }
        swContacts.setOnCheckedChangeListener { _, checked ->
            saveSettings()
            if (checked) askContacts()
        }
        swHidden.setOnCheckedChangeListener { _, _ -> saveSettings() }
        findViewById<View>(R.id.rowCountry).setOnClickListener { chooseHomeCountry() }
        findViewById<View>(R.id.rowEnabled).setOnClickListener { swEnabled.toggle() }
        findViewById<View>(R.id.rowContacts).setOnClickListener { swContacts.toggle() }
        findViewById<View>(R.id.rowHidden).setOnClickListener { swHidden.toggle() }
        contactsHint.setOnClickListener { askContacts() }

        enableButton.setOnClickListener { requestRole() }
        findViewById<View>(R.id.addAllow).setOnClickListener { addToList(white = true) }
        findViewById<View>(R.id.addBlock).setOnClickListener { addToList(white = false) }
        findViewById<View>(R.id.addCountry).setOnClickListener { addCountry() }
        findViewById<View>(R.id.checkButton).setOnClickListener { checkNumber() }
        findViewById<View>(R.id.clearLog).setOnClickListener { confirmClear() }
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
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        refreshCountry()
        refreshContactsHint()
        refreshLists()
        refreshLog()
        logListener = store.onLogChanged { refreshLog() }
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
    }

    override fun onPause() {
        super.onPause()
        logListener?.let { store.removeListener(it) }
        logListener = null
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
            swContacts.isChecked = false
        }
    }

    // --- Състояние -------------------------------------------------------------------------

    private fun roleManager() = getSystemService(RoleManager::class.java)

    private fun hasRole(): Boolean = roleManager()?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true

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
        val on = hasRole()
        val fg = getColor(if (on) R.color.on_primary_container else R.color.on_warning_container)
        statusCard.setBackgroundResource(if (on) R.drawable.bg_status_on else R.drawable.bg_status_off)
        statusIcon.setImageResource(if (on) R.drawable.ic_shield_check else R.drawable.ic_shield_alert)
        statusIcon.imageTintList = ColorStateList.valueOf(if (on) getColor(R.color.primary) else fg)
        statusTitle.setTextColor(fg)
        statusText.setTextColor(fg)
        blockedCount.setTextColor(fg)
        statusTitle.setText(if (on) R.string.status_on_title else R.string.status_off_title)
        statusText.setText(if (on) R.string.status_on_text else R.string.status_off_text)
        enableButton.visibility = if (on) View.GONE else View.VISIBLE
    }

    // --- Настройки -------------------------------------------------------------------------

    private fun saveSettings() {
        store.settings = store.settings.copy(
            enabled = swEnabled.isChecked,
            allowContacts = swContacts.isChecked,
            allowHidden = swHidden.isChecked,
        )
        refreshStatus()
        refreshContactsHint()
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

    private fun countryName(c: Country, locale: Locale = appLocale()): String =
        Locale.Builder().setRegion(c.iso).build().getDisplayCountry(locale).ifEmpty { c.iso }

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
    private fun askContacts() {
        if (Contacts.canRead(this)) return
        contactsAskedAt = SystemClock.elapsedRealtime()
        requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
    }

    private fun refreshContactsHint() {
        contactsHint.visibility = if (swContacts.isChecked && !Contacts.canRead(this)) View.VISIBLE else View.GONE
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
        val isContact = NumberRules.needsContactCheck(number, settings) && Contacts.contains(this, number)
        val v = NumberRules.decide(number, isContact, settings, store.lists())
        checkResult.visibility = View.VISIBLE
        checkResult.setBackgroundResource(if (v.allow) R.drawable.bg_pill_allow else R.drawable.bg_pill_block)
        checkResult.setTextColor(getColor(if (v.allow) R.color.on_primary_container else R.color.on_danger_container))
        checkResult.text = getString(if (v.allow) R.string.check_allow else R.string.check_block) +
            " · " + reasonText(v.reason, settings.home)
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
            .setPositiveButton(R.string.stats_reset) { _, _ -> io.execute { store.resetStats() } }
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
            val hidden = Store.isHidden(e.number)
            val time = format.format(Date(e.time))
            row.findViewById<TextView>(R.id.number).text = if (hidden) getString(R.string.hidden_number) else e.number
            // При скрит номер причината е същата като заглавието, затова показваме само часа.
            row.findViewById<TextView>(R.id.detail).text = if (hidden) time else "${logReasonText(e.reason, home)} · $time"
            val pattern = if (hidden) null else NumberRules.listPattern(e.number, home)
            if (pattern != null) row.setOnClickListener { confirmAllow(pattern) }
            logBox.addView(row)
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

    private fun reasonText(r: Reason, home: Country): String =
        if (r == Reason.HOME) getString(R.string.reason_home, countryName(home)) else getString(reasonRes(r))

    private fun reasonRes(r: Reason): Int = when (r) {
        Reason.FILTER_OFF -> R.string.reason_filter_off
        Reason.HOME -> R.string.reason_home
        Reason.LOCAL -> R.string.reason_local
        Reason.HIDDEN_ALLOWED -> R.string.reason_hidden_allowed
        Reason.HIDDEN -> R.string.reason_hidden
        Reason.WHITELIST -> R.string.reason_whitelist
        Reason.BLACKLIST -> R.string.reason_blacklist
        Reason.FOREIGN_CONTACT -> R.string.reason_foreign_contact
        Reason.FOREIGN -> R.string.reason_foreign
        Reason.ERROR -> R.string.reason_error
    }

    private fun logReasonText(code: String, home: Country): String =
        Reason.of(code)?.let { reasonText(it, home) } ?: code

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

    private companion object {
        const val REQ_ROLE = 1
        const val REQ_CONTACTS = 2
        const val LOG_ROWS = 50
        const val ROLE_DIALOG_SKIPPED_MS = 500L
        const val PERMISSION_DIALOG_SKIPPED_MS = 500L
        const val TOP_ROWS = 5
        const val STATE_STATS_DAYS = "stats_days"
    }
}
