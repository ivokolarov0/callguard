package bg.callguard

import android.Manifest
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Calendar
import java.util.Locale

/** Раздел "Настройки": настройките, графиците, белият и черният списък и "Провери номер". */
class SettingsTab(private val a: MainActivity, savedInstanceState: Bundle?) {

    private val store = a.store
    private val countryValue: TextView = a.findViewById(R.id.countryValue)
    private val enabledDesc: TextView = a.findViewById(R.id.enabledDesc)
    private val swEnabled: Switch = a.findViewById(R.id.swEnabled)
    private val swContacts: Switch = a.findViewById(R.id.swContacts)
    private val swOnlyContacts: Switch = a.findViewById(R.id.swOnlyContacts)
    private val swHidden: Switch = a.findViewById(R.id.swHidden)
    private val contactsHint: TextView = a.findViewById(R.id.contactsHint)
    private val swShowCountry: Switch = a.findViewById(R.id.swShowCountry)
    private val notifyHint: TextView = a.findViewById(R.id.notifyHint)
    private val notifyValue: TextView = a.findViewById(R.id.notifyValue)
    private val blockActionValue: TextView = a.findViewById(R.id.blockActionValue)
    private val blockedNotifyHint: TextView = a.findViewById(R.id.blockedNotifyHint)
    private val schedulesBox: LinearLayout = a.findViewById(R.id.schedulesBox)
    /** Активните режими при последната проверка; при смяна "Провери номер" вече не важи. */
    private var shownModes: Set<ScheduleMode>? = null
    private val listInput: EditText = a.findViewById(R.id.listInput)
    private val listNote: EditText = a.findViewById(R.id.listNote)
    private val listSearch: EditText = a.findViewById(R.id.listSearch)
    /** true, докато търсенето се сменя от кода ([setSearch]): тогава слушателят му не опреснява списъците. */
    private var searchQuiet = false
    private val listDuration: Button = a.findViewById(R.id.listDuration)
    private val addAllow: Button = a.findViewById(R.id.addAllow)
    private val addBlock: Button = a.findViewById(R.id.addBlock)
    /** Избраният ред от [DURATIONS] за новия запис в списъците; [DURATION_DATE] = до [durationDate]. */
    private var durationChoice = (savedInstanceState?.getInt(STATE_DURATION) ?: 0).coerceIn(0, DURATION_DATE)
    private var durationDate: LocalDate? = savedInstanceState?.getLong(STATE_DURATION_DATE, Long.MIN_VALUE)
        ?.takeIf { it != Long.MIN_VALUE }?.let { LocalDate.ofEpochDay(it) }
    private val allowedTitle: TextView = a.findViewById(R.id.allowedTitle)
    private val allowedBox: LinearLayout = a.findViewById(R.id.allowedBox)
    private val blockedTitle: TextView = a.findViewById(R.id.blockedTitle)
    private val blockedBox: LinearLayout = a.findViewById(R.id.blockedBox)
    private val checkInput: EditText = a.findViewById(R.id.checkInput)
    private val checkResult: TextView = a.findViewById(R.id.checkResult)
    // Диалогът за разрешението може да надживее екрана (завъртане, смяна на темата).
    private var contactsAskedAt = savedInstanceState?.getLong(STATE_CONTACTS_ASKED_AT) ?: 0L
    /** Превключвателят, заради който е поискан достъпът до контактите; null = от бележката. */
    private var contactsAskedBy: Switch? = savedInstanceState?.getInt(STATE_CONTACTS_ASKED_BY)?.let { id ->
        listOf(swContacts, swOnlyContacts).firstOrNull { it.id == id }
    }
    private var notifyAskedAt = 0L
    private var blockedNotifyAskedAt = 0L

    init {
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
        a.findViewById<View>(R.id.rowCountry).setOnClickListener { chooseHomeCountry() }
        a.findViewById<View>(R.id.rowEnabled).setOnClickListener { swEnabled.toggle() }
        a.findViewById<View>(R.id.rowContacts).setOnClickListener { swContacts.toggle() }
        a.findViewById<View>(R.id.rowOnlyContacts).setOnClickListener { swOnlyContacts.toggle() }
        a.findViewById<View>(R.id.rowHidden).setOnClickListener { swHidden.toggle() }
        a.findViewById<View>(R.id.rowShowCountry).setOnClickListener { swShowCountry.toggle() }
        contactsHint.setOnClickListener { askContacts(hintSwitch()) }
        notifyHint.setOnClickListener { askNotifications() }
        a.findViewById<View>(R.id.rowBlockAction).setOnClickListener { chooseBlockAction() }
        a.findViewById<View>(R.id.rowNotify).setOnClickListener { chooseNotifyMode() }
        blockedNotifyHint.setOnClickListener { askBlockedNotifications(fromHint = true) }

        a.findViewById<View>(R.id.addSchedule).setOnClickListener { editSchedule(null) }
        addAllow.setOnClickListener { addToList(white = true) }
        addBlock.setOnClickListener { addToList(white = false) }
        listDuration.setOnClickListener { chooseDuration() }
        if (durationChoice == DURATION_DATE && durationDate == null) durationChoice = 0
        showDuration()
        a.findViewById<View>(R.id.addCountry).setOnClickListener { addCountry() }
        listSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!searchQuiet) refreshLists()
            }
        })
        a.findViewById<View>(R.id.checkButton).setOnClickListener { checkNumber() }
        a.findViewById<TextView>(R.id.footer).text = a.getString(R.string.footer, a.versionName())
    }

    fun onResume() {
        refreshCountry()
        refreshContactsHint()
        refreshNotifyHint()
        refreshBlockAction()
        refreshNotify()
        showSchedules()
        refreshLists()
    }

    fun onSaveInstanceState(out: Bundle) {
        out.putLong(STATE_CONTACTS_ASKED_AT, contactsAskedAt)
        contactsAskedBy?.let { out.putInt(STATE_CONTACTS_ASKED_BY, it.id) }
        out.putInt(STATE_DURATION, durationChoice)
        durationDate?.let { out.putLong(STATE_DURATION_DATE, it.toEpochDay()) }
    }

    fun onPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        refreshContactsHint()
        refreshNotifyHint()
        refreshNotify()
        // Прекъсната заявка (напр. при пресъздаване на екрана) не е отказ: нищо не променяме.
        if (grantResults.isEmpty()) return
        when (requestCode) {
            REQ_CONTACTS -> onContactsResult()
            REQ_NOTIFY -> onNotificationsResult(permissions)
            REQ_BLOCKED_NOTIFY -> onBlockedNotifyResult()
        }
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
        refreshContactsHint()
        refreshNotifyHint()
    }

    fun refreshCountry() {
        val home = a.home()
        countryValue.text = a.countryLabel(home)
        enabledDesc.text = a.getString(R.string.setting_enabled_desc, a.countryName(home))
    }

    private fun chooseHomeCountry() {
        CountryPicker.show(a, R.string.setting_country, selected = a.home()) { country ->
            store.settings = store.settings.copy(home = country)
            a.homeCountryChanged()
        }
    }

    /** Пита за контактите само когато потребителят включи превключвателя или натисне бележката. */
    private fun askContacts(by: Switch?) {
        if (Contacts.canRead(a)) return
        contactsAskedAt = SystemClock.elapsedRealtime()
        contactsAskedBy = by
        a.requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
    }

    private fun onContactsResult() {
        if (Contacts.canRead(a)) return
        // След два отказа системата не показва диалога и връща отказ веднага. Тогава отваряме
        // настройките на приложението, където достъпът се дава на ръка, а превключвателят остава
        // включен с бележката под него. Ако потребителят е отказал сам в диалога, изключваме го:
        // достъпът до контактите не е задължителен.
        val dialogSkipped = SystemClock.elapsedRealtime() - contactsAskedAt < PERMISSION_DIALOG_SKIPPED_MS &&
            !a.shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)
        if (dialogSkipped) {
            a.toast(a.getString(R.string.contacts_manual))
            a.tryStart(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.packageName, null)))
        } else {
            // Изключваме само превключвателя, заради който е поискан достъпът (от бележката: този, за
            // който е текстът ѝ). Известието за държавата има своя бележка и не се пипа.
            contactsAskedBy?.isChecked = false
        }
    }

    private fun refreshContactsHint() {
        // Контактите трябват на "Само контакти", на графика "белият списък и контактите", на "Пускай
        // чужди контакти" и на известието, за да не се показва за контакт. Най-важни са първите две:
        // без достъп те не блокират нищо.
        val schedule = scheduleNeedsContacts()
        val needed = swOnlyContacts.isChecked || schedule || swContacts.isChecked || swShowCountry.isChecked
        contactsHint.visibility = if (needed && !Contacts.canRead(a)) View.VISIBLE else View.GONE
        contactsHint.setText(
            when {
                swOnlyContacts.isChecked -> R.string.contacts_denied_only
                schedule -> R.string.contacts_denied_schedule
                swContacts.isChecked -> R.string.contacts_denied
                else -> R.string.contacts_denied_notice
            }
        )
    }

    private fun scheduleNeedsContacts(): Boolean = store.schedules.any { it.mode == ScheduleMode.LIST_AND_CONTACTS }

    /**
     * Кой превключвател да се изключи при отказ от бележката за контактите; null = никой (графикът
     * не е превключвател, а известието за държавата има своя бележка).
     */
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
                a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
            if (!Contacts.canRead(a)) add(Manifest.permission.READ_CONTACTS)
        }
        if (wanted.isNotEmpty()) {
            notifyAskedAt = SystemClock.elapsedRealtime()
            a.requestPermissions(wanted.toTypedArray(), REQ_NOTIFY)
        } else if (!CallerNotifier.canPost(a)) {
            // Разрешението го има, но известията са спрени от настройките: там се пускат на ръка.
            openNotificationSettings()
        }
    }

    /** Същото като при контактите: отказ в диалога изключва превключвателя, пропуснат диалог отваря настройките. */
    private fun onNotificationsResult(permissions: Array<out String>) {
        if (CallerNotifier.canPost(a)) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Manifest.permission.POST_NOTIFICATIONS !in permissions) {
            // Питахме само за контактите, а известията са спрени от настройките.
            openNotificationSettings()
            return
        }
        val dialogSkipped = SystemClock.elapsedRealtime() - notifyAskedAt < PERMISSION_DIALOG_SKIPPED_MS &&
            !a.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        if (dialogSkipped) openNotificationSettings() else swShowCountry.isChecked = false
    }

    private fun openNotificationSettings() {
        a.toast(a.getString(R.string.notify_manual))
        a.tryStart(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, a.packageName)) ||
            a.tryStart(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.packageName, null)))
    }

    private fun refreshNotifyHint() {
        notifyHint.visibility = if (swShowCountry.isChecked && !CallerNotifier.canPost(a)) View.VISIBLE else View.GONE
    }

    // --- Какво става с блокираното обаждане ------------------------------------------------

    private fun chooseBlockAction() {
        val actions = BlockAction.entries
        val labels = actions.map {
            when (it) {
                BlockAction.REJECT -> a.getString(R.string.block_reject)
                BlockAction.SILENCE -> a.getString(R.string.block_silence)
            }
        }.toTypedArray()
        AlertDialog.Builder(a)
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
            BlockAction.REJECT -> a.getString(R.string.block_reject_desc)
            BlockAction.SILENCE -> a.getString(R.string.block_silence_desc)
        }
    }

    // --- Известия --------------------------------------------------------------------------

    private fun chooseNotifyMode() {
        val modes = NotifyMode.entries
        val labels = arrayOf(a.getString(R.string.notify_off_choice), a.getString(R.string.notify_every), a.getString(R.string.notify_daily))
        AlertDialog.Builder(a)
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
            a,
            { _, hour, minute ->
                store.summaryMinutes = hour * 60 + minute
                Notifier.schedule(a)
                refreshNotify()
            },
            minutes / 60,
            minutes % 60,
            DateFormat.is24HourFormat(a),
        ).apply {
            setTitle(R.string.notify_time_title)
            // Отказ оставя досегашния час (по подразбиране 20:00), обобщението остава включено.
            setOnDismissListener { then() }
            show()
        }
    }

    private fun setNotifyMode(mode: NotifyMode) {
        store.notifyMode = mode
        Notifier.schedule(a)
        refreshNotify()
    }

    /**
     * На Android 13+ иска разрешение за известия, само когато потребителят ги включи. Ако разрешението
     * е дадено, но известията са спрени от настройките (или на Android 10–12), отваря настройките им.
     */
    private fun askBlockedNotifications(fromHint: Boolean = false) {
        if (Notifier.canPost(a)) return
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            blockedNotifyAskedAt = SystemClock.elapsedRealtime()
            a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_BLOCKED_NOTIFY)
        } else if (fromHint) {
            openNotificationSettings()
        }
    }

    private fun onBlockedNotifyResult() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Notifier.canPost(a)) return
        // Като при контактите: след два отказа системата не показва диалога, тогава отваряме настройките.
        // Ако потребителят е отказал сам, изключваме известията.
        val dialogSkipped = SystemClock.elapsedRealtime() - blockedNotifyAskedAt < PERMISSION_DIALOG_SKIPPED_MS &&
            !a.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        if (dialogSkipped) {
            openNotificationSettings()
        } else if (a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            setNotifyMode(NotifyMode.OFF)
        }
    }

    private fun refreshNotify() {
        val mode = store.notifyMode
        notifyValue.text = when (mode) {
            NotifyMode.OFF -> a.getString(R.string.notify_off)
            NotifyMode.EVERY_CALL -> a.getString(R.string.notify_every_desc)
            NotifyMode.DAILY -> a.getString(R.string.notify_daily_desc, formatTime(store.summaryMinutes))
        }
        blockedNotifyHint.visibility = if (mode != NotifyMode.OFF && !Notifier.canPost(a)) View.VISIBLE else View.GONE
    }

    private fun formatTime(minutes: Int): String = formatTime(a, minutes)

    // --- Графици ---------------------------------------------------------------------------

    /** "Активен сега" в списъка; при смяна на активните режими старият отговор на "Провери номер" не важи. */
    fun showSchedules() {
        val schedules = store.schedules
        val now = LocalDateTime.now()
        val modes = Schedules.modes(schedules, now)
        if (shownModes != null && shownModes != modes) hideCheckResult()
        shownModes = modes

        schedulesBox.removeAllViews()
        for (s in schedules) {
            val row = a.layoutInflater.inflate(R.layout.item_schedule, schedulesBox, false)
            row.findViewById<TextView>(R.id.label).text = scheduleLabel(s)
            val mode = a.getString(modeRes(s.mode))
            row.findViewById<TextView>(R.id.mode).text =
                if (s.isActive(now)) a.getString(R.string.schedule_active_now, mode) else mode
            row.setOnClickListener { editSchedule(s) }
            row.findViewById<View>(R.id.remove).apply {
                contentDescription = a.getString(R.string.schedule_remove_title)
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
        val time = if (s.allDay) a.getString(R.string.schedule_all_day)
        else a.getString(R.string.schedule_range, formatTime(s.start), formatTime(s.end))
        return a.getString(R.string.schedule_when, time, daysText(s.days))
    }

    /** Дните от седмицата в реда за региона на телефона (в САЩ от неделя, в Европа от понеделник). */
    private fun weekDays(): List<DayOfWeek> {
        val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        return (0L..6L).map { first.plus(it) }
    }

    private fun daysText(days: Set<DayOfWeek>): String = when {
        days.size == 7 -> a.getString(R.string.schedule_every_day)
        days == WEEKDAYS -> a.getString(R.string.schedule_weekdays)
        days == WEEKEND -> a.getString(R.string.schedule_weekends)
        else -> weekDays().filter { it in days }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, a.appLocale()) }
    }

    /** Нов график ([existing] = null) или промяна. По подразбиране: нощем, всеки ден, пускай само списъка и контактите. */
    private fun editSchedule(existing: Schedule?) {
        val view = a.layoutInflater.inflate(R.layout.dialog_schedule, null)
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
            spanNote.text = if (start == end) a.getString(R.string.schedule_whole_day)
            else a.getString(R.string.schedule_next_day, formatTime(end))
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
            dayBox.addView(TextView(a).apply {
                setTextAppearance(R.style.Text_Label)
                gravity = Gravity.CENTER
                text = day.getDisplayName(TextStyle.SHORT, a.appLocale())
                contentDescription = day.getDisplayName(TextStyle.FULL, a.appLocale())
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, a.px(36), 1f).apply { if (i > 0) marginStart = a.px(4) }
                fun show() {
                    val on = day in days
                    isSelected = on
                    setBackgroundResource(if (on) R.drawable.bg_chip_selected else R.drawable.bg_chip)
                    setTextColor(a.getColor(if (on) R.color.on_primary_container else R.color.on_surface_variant))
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

        val builder = AlertDialog.Builder(a)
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
                    a.toast(a.getString(R.string.schedule_no_days))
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
            a,
            { _, hour, minute -> onPick(hour * 60 + minute) },
            minutes / 60,
            minutes % 60,
            DateFormat.is24HourFormat(a),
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
        AlertDialog.Builder(a)
            .setTitle(R.string.schedule_remove_title)
            .setMessage(a.getString(R.string.schedule_remove_text, scheduleLabel(schedule)))
            .setPositiveButton(R.string.remove) { _, _ ->
                store.schedules = store.schedules.filter { it.id != schedule.id }
                onSchedulesChanged()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun onSchedulesChanged() {
        hideCheckResult()
        showSchedules()
        refreshContactsHint()
        a.schedulesChanged()
    }

    // --- Бял и черен списък ----------------------------------------------------------------

    private fun addToList(white: Boolean) {
        val pattern = NumberRules.listPattern(listInput.text.toString(), a.home())
        if (pattern == null) {
            a.toast(a.getString(R.string.list_invalid))
            return
        }
        if (!addWithDuration(white, pattern)) return
        listInput.text.clear()
        listNote.text.clear()
        // Изборът е за въведения номер: следващият временен запис се прави нарочно, а не защото
        // изборът е останал от предишния.
        durationChoice = 0
        durationDate = null
        showDuration()
    }

    /**
     * Добавя записа за избраното време ([durationChoice]) с бележката от полето. Празното поле не трие
     * бележката на номер, който вече е в списък. false, ако избраната дата вече е минала.
     */
    private fun addWithDuration(white: Boolean, pattern: String): Boolean {
        val now = System.currentTimeMillis()
        val until = newEntryUntil(now)
        if (until != 0L && until <= now) {
            a.toast(a.getString(R.string.list_date_passed))
            return false
        }
        a.addToList(white, pattern, until, listNote.text.toString().takeIf { it.isNotBlank() })
        return true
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
        val locale = a.appLocale()
        val date = durationDate?.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMMyyyy"), locale))
        a.getString(R.string.duration_until_date, date)
    } else {
        a.getString(DURATIONS[durationChoice].first)
    }

    /** Бутонът "Да остане в списъка: …" и текстът на бутоните за добавяне ("Винаги…" само за завинаги). */
    private fun showDuration() {
        listDuration.text = a.getString(R.string.list_duration, durationLabel())
        val forever = durationChoice == 0
        addAllow.setText(if (forever) R.string.add_allow else R.string.add_allow_temp)
        addBlock.setText(if (forever) R.string.add_block else R.string.add_block_temp)
    }

    private fun chooseDuration() {
        val labels = (DURATIONS.map { a.getString(it.first) } + a.getString(R.string.duration_date)).toTypedArray()
        AlertDialog.Builder(a)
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
            a,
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
        CountryPicker.show(a, R.string.add_country_title) { country ->
            val pattern = "+${country.code}*"
            // Държавата получава избраното време, без да го нулира: то е за въведения номер. Затова
            // диалогът казва колко ще остане записът.
            val forever = durationChoice == 0
            var message = a.getString(R.string.add_country_text, pattern)
            if (!forever) message += "\n\n" + a.getString(R.string.list_duration, durationLabel())
            AlertDialog.Builder(a)
                .setTitle(a.countryLabel(country))
                .setMessage(message)
                // Бележката от полето отива и на държавата, иначе би останала за следващия запис.
                .setPositiveButton(if (forever) R.string.add_block else R.string.add_block_temp) { _, _ ->
                    if (addWithDuration(white = false, pattern)) listNote.text.clear()
                }
                .setNeutralButton(if (forever) R.string.add_allow else R.string.add_allow_temp) { _, _ ->
                    if (addWithDuration(white = true, pattern)) listNote.text.clear()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    /**
     * Списъците без изтеклите записи (store.lists() ги трие). Следващото опресняване е, когато се смени
     * някой текст "Остават…" или изтече запис; то отменя и искането на слушателя заради триенето.
     */
    fun refreshLists() {
        val now = System.currentTimeMillis()
        val lists = store.lists(now)
        allowedTitle.text = a.getString(R.string.list_allowed, lists.white.size)
        blockedTitle.text = a.getString(R.string.list_blocked, lists.black.size)
        // Търсенето се появява, щом списъците станат дълги. Ако се скрие (след триене), не бива да филтрира.
        val searchable = lists.white.size + lists.black.size >= SEARCH_FROM
        if (!searchable && listSearch.text.isNotEmpty()) setSearch("")
        listSearch.visibility = if (searchable) View.VISIBLE else View.GONE
        val query = listSearch.text.toString().trim()
        val home = a.home()
        val locale = a.appLocale()
        fun shown(list: Set<String>) = list.filterTo(HashSet()) { ListNotes.matches(it, lists.notes[it], query, home, locale) }
        val filtered = query.isNotEmpty()
        fillList(allowedBox, shown(lists.white), lists, now, white = true, filtered)
        fillList(blockedBox, shown(lists.black), lists, now, white = false, filtered)
        a.scheduleListsRefresh(lists.nextTimeLeftChange(now)?.let { (it - now).coerceAtLeast(1) })
    }

    /** После добавяне: иначе новият запис може да не мине през търсенето и да не се види. */
    fun clearSearch() {
        if (listSearch.text.isNotEmpty()) setSearch("")
    }

    /** Сменя търсенето, без слушателят му да опресни списъците сам: това го прави този, който го вика. */
    private fun setSearch(text: String) {
        searchQuiet = true
        try {
            listSearch.setText(text)
        } finally {
            searchQuiet = false
        }
    }

    private fun timeLeftText(left: TimeLeft): String {
        val res = when (left.unit) {
            TimeLeft.Unit.MINUTES -> R.plurals.list_left_minutes
            TimeLeft.Unit.HOURS -> R.plurals.list_left_hours
            TimeLeft.Unit.DAYS -> R.plurals.list_left_days
        }
        return a.resources.getQuantityString(res, left.amount, left.amount)
    }

    private fun fillList(
        box: LinearLayout,
        entries: Set<String>,
        lists: NumberLists,
        now: Long,
        white: Boolean,
        filtered: Boolean,
    ) {
        box.removeAllViews()
        if (entries.isEmpty()) {
            box.addView(TextView(a).apply {
                setTextAppearance(R.style.Text_Caption)
                setText(if (filtered) R.string.list_no_matches else R.string.list_empty)
                setPadding(0, a.px(6), 0, a.px(6))
            })
            return
        }
        val home = a.home()
        for (pattern in entries.sorted()) {
            val row = a.layoutInflater.inflate(R.layout.item_list_entry, box, false)
            row.findViewById<View>(R.id.dot).setBackgroundResource(if (white) R.drawable.dot_allow else R.drawable.dot_block)
            row.findViewById<TextView>(R.id.number).text = pattern
            // "Зъболекар · 🇧🇬 България": бележката първа, защото по нея се разпознава номерът.
            val note = lists.noteOf(pattern)
            val country = Countries.forNumber(pattern.removeSuffix("*"), preferred = home)
                ?.let { "${Countries.flag(it.iso)} ${a.countryName(it)}" }
            val detail = listOfNotNull(note, country).joinToString(" · ")
            if (detail.isNotEmpty()) {
                row.findViewById<TextView>(R.id.detail).apply {
                    text = detail
                    visibility = View.VISIBLE
                }
            }
            row.setOnClickListener { editNote(pattern, note.orEmpty()) }
            // TalkBack казва "Промени бележката за …" вместо общото "докоснете два пъти, за да активирате".
            val editLabel = a.getString(R.string.list_note_edit_desc, pattern)
            row.accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, editLabel))
                }
            }
            lists.expires[pattern]?.let { until ->
                row.findViewById<TextView>(R.id.expires).apply {
                    text = timeLeftText(TimeLeft.of(until, now))
                    visibility = View.VISIBLE
                }
            }
            row.findViewById<View>(R.id.remove).apply {
                contentDescription = a.getString(R.string.list_remove_title, pattern)
                setOnClickListener { confirmRemove(white, pattern) }
            }
            box.addView(row)
        }
    }

    /** Диалог за бележката на записа. Празна бележка я маха. */
    private fun editNote(pattern: String, note: String) {
        val input = EditText(a).apply {
            setText(note)
            setSelection(text.length)
            hint = a.getString(R.string.list_note_edit_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(ListNotes.MAX))
            isSingleLine = true
        }
        val box = FrameLayout(a).apply {
            setPadding(a.px(20), a.px(8), a.px(20), 0)
            addView(input)
        }
        val dialog = AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.list_note_title, pattern))
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                // Записът може да е преместен в другия списък или махнат, докато диалогът е бил отворен.
                // Екранът се опреснява от слушателя на списъците в MainActivity.
                if (store.setNote(pattern, input.text.toString())) {
                    hideCheckResult()
                } else {
                    a.toast(a.getString(R.string.list_note_gone, pattern))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .create()
        // Клавиатурата да се отвори веднага: диалогът е само за това поле.
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun confirmRemove(white: Boolean, pattern: String) {
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.list_remove_title, pattern))
            .setMessage(if (white) R.string.list_remove_allow_text else R.string.list_remove_block_text)
            // Екранът се опреснява от слушателя на списъците в MainActivity.
            .setPositiveButton(R.string.remove) { _, _ -> store.removeFromList(white, pattern) }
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
        a.load({
            val checked = NumberRules.needsContactCheck(number, settings, lists)
            val found = if (checked) Contacts.lookup(a, number) else false
            // Без търсене (напр. скрит номер) достъпът пак има значение за графика с контактите.
            val readable = if (checked) found != null else Contacts.canRead(a)
            val v = NumberRules.decide(number, found == true, settings, lists, contactsReadable = readable)
            v to NumberRules.listNote(number, v.reason, settings.home, lists)
        }) { (v, note) -> showCheckResult(v, settings.home, note) }
    }

    /** "Ще бъде блокиран · В черния списък · Зъболекар": бележката на записа, заради който е решено. */
    private fun showCheckResult(v: Verdict, home: Country, note: String?) {
        checkResult.visibility = View.VISIBLE
        checkResult.setBackgroundResource(if (v.allow) R.drawable.bg_pill_allow else R.drawable.bg_pill_block)
        checkResult.setTextColor(a.getColor(if (v.allow) R.color.on_primary_container else R.color.on_danger_container))
        checkResult.text = listOfNotNull(
            a.getString(if (v.allow) R.string.check_allow else R.string.check_block),
            Texts.reason(a, v.reason, home),
            note,
        ).joinToString(" · ")
    }

    /** Паузата или държавата са се сменили: старият отговор вече може да е грешен. */
    fun hideCheckResult() {
        checkResult.visibility = View.GONE
    }

    private companion object {
        const val REQ_CONTACTS = 2
        /** Известия за "Показвай държавата на обаждащия се". */
        const val REQ_NOTIFY = 3
        /** Известия за блокираните обаждания. */
        const val REQ_BLOCKED_NOTIFY = 4
        const val PERMISSION_DIALOG_SKIPPED_MS = 500L
        const val STATE_CONTACTS_ASKED_AT = "contacts_asked_at"
        const val STATE_CONTACTS_ASKED_BY = "contacts_asked_by"
        const val DEFAULT_SCHEDULE_START = 22 * 60
        const val DEFAULT_SCHEDULE_END = 7 * 60
        val WEEKDAYS = setOf(
            DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY,
        )
        val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        /** От толкова записа в двата списъка заедно над тях се появява търсене. */
        const val SEARCH_FROM = 8
        const val STATE_DURATION = "list_duration"
        const val STATE_DURATION_DATE = "list_duration_date"
        const val HOUR_MS = 60 * 60 * 1000L
        const val DAY_MS = 24 * HOUR_MS

        /** Изборът "За колко време" за нов запис: текст и продължителност (0 = завинаги). */
        val DURATIONS = listOf(
            R.string.duration_forever to 0L,
            R.string.duration_hour to HOUR_MS,
            R.string.duration_day to DAY_MS,
            R.string.duration_week to 7 * DAY_MS,
            R.string.duration_month to 30 * DAY_MS,
        )

        /** Редът "До дата…" след [DURATIONS]. */
        val DURATION_DATE = DURATIONS.size
    }
}

/** "22:00" по формата на телефона (12/24 часа); [minutes] са от полунощ. */
fun formatTime(context: Context, minutes: Int): String {
    val c = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minutes / 60)
        set(Calendar.MINUTE, minutes % 60)
    }
    return DateFormat.getTimeFormat(context).format(c.time)
}
