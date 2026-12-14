package bg.callguard

import android.Manifest
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.Switch
import android.widget.TextView
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Calendar
import java.util.Locale

/** The "Settings" tab: the settings, schedules and "Check a number". The lists are in "Home" ([ListsSection]). */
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
    /** The active modes at the last check; when they change, "Check a number" is stale. */
    private var shownModes: Set<ScheduleMode>? = null
    private val checkInput: EditText = a.findViewById(R.id.checkInput)
    private val checkResult: TextView = a.findViewById(R.id.checkResult)
    // The permission dialog can outlive the screen (rotation, theme change).
    private var contactsAskedAt = savedInstanceState?.getLong(STATE_CONTACTS_ASKED_AT) ?: 0L
    /** The switch that triggered the contacts access request; null = from the hint. */
    private var contactsAskedBy: Switch? = savedInstanceState?.getInt(STATE_CONTACTS_ASKED_BY)?.let { id ->
        listOf(swContacts, swOnlyContacts).firstOrNull { it.id == id }
    }
    private var notifyAskedAt = 0L
    private var blockedNotifyAskedAt = 0L

    init {
        // Values are set before the listeners, so they are not written back on startup.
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
    }

    fun onSaveInstanceState(out: Bundle) {
        out.putLong(STATE_CONTACTS_ASKED_AT, contactsAskedAt)
        contactsAskedBy?.let { out.putInt(STATE_CONTACTS_ASKED_BY, it.id) }
    }

    fun onPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        refreshContactsHint()
        refreshNotifyHint()
        refreshNotify()
        // An interrupted request (e.g. when the screen is recreated) is not a refusal: change nothing.
        if (grantResults.isEmpty()) return
        when (requestCode) {
            REQ_CONTACTS -> onContactsResult()
            REQ_NOTIFY -> onNotificationsResult(permissions)
            REQ_BLOCKED_NOTIFY -> onBlockedNotifyResult()
        }
    }

    // --- Settings --------------------------------------------------------------------------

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

    /** Asks for contacts only when the user turns on the switch or taps the hint. */
    private fun askContacts(by: Switch?) {
        if (Contacts.canRead(a)) return
        contactsAskedAt = SystemClock.elapsedRealtime()
        contactsAskedBy = by
        a.requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
    }

    private fun onContactsResult() {
        if (Contacts.canRead(a)) return
        // After two refusals the system stops showing the dialog and refuses right away. Then we open
        // the app's settings, where access is granted by hand, and the switch stays on with the hint
        // below it. If the user refused in the dialog themselves, we turn it off:
        // contacts access is not required.
        val dialogSkipped = SystemClock.elapsedRealtime() - contactsAskedAt < PERMISSION_DIALOG_SKIPPED_MS &&
            !a.shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)
        if (dialogSkipped) {
            a.toast(a.getString(R.string.contacts_manual))
            a.tryStart(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.packageName, null)))
        } else {
            // Turn off only the switch that requested access (from the hint: the one its text is
            // about). The country notification has its own hint and is left alone.
            contactsAskedBy?.isChecked = false
        }
    }

    private fun refreshContactsHint() {
        // Contacts are needed by "Only contacts", the "whitelist and contacts" schedule, "Allow
        // foreign contacts" and the notification, so it is not shown for a contact. The first two matter
        // most: without access they block nothing.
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
     * Which switch to turn off on a refusal from the contacts hint; null = none (the schedule is not
     * a switch, and the country notification has its own hint).
     */
    private fun hintSwitch(): Switch? = when {
        swOnlyContacts.isChecked -> swOnlyContacts
        swContacts.isChecked -> swContacts
        else -> null
    }

    /**
     * Asks for notifications (Android 13+) only when the user turns on "Show the country". Also asks
     * for contacts: without them contacts cannot be told apart and get a notification too. Neither is
     * required: on a refusal the hint below the settings stays.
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
            // The permission is granted, but notifications are off in settings: they are turned on there by hand.
            openNotificationSettings()
        }
    }

    /** Same as for contacts: a refusal in the dialog turns off the switch, a skipped dialog opens the settings. */
    private fun onNotificationsResult(permissions: Array<out String>) {
        if (CallerNotifier.canPost(a)) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || Manifest.permission.POST_NOTIFICATIONS !in permissions) {
            // We asked only for contacts, and notifications are off in settings.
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

    // --- What happens to a blocked call ----------------------------------------------------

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

    // --- Notifications ---------------------------------------------------------------------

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
                    // The time first, then the permission, so two dialogs do not appear on top of each other.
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
            // Cancelling keeps the previous time (20:00 by default); the summary stays on.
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
     * On Android 13+ asks for the notification permission only when the user turns them on. If the
     * permission is granted but notifications are off in settings (or on Android 10–12), opens their settings.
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
        // As with contacts: after two refusals the system stops showing the dialog, so we open the settings.
        // If the user refused themselves, we turn notifications off.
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

    // --- Schedules -------------------------------------------------------------------------

    /** "Active now" in the list; when the active modes change, the old "Check a number" answer is stale. */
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

    /** "22:00–07:00 · Every day" or "All day · Saturday and Sunday". */
    private fun scheduleLabel(s: Schedule): String {
        val time = if (s.allDay) a.getString(R.string.schedule_all_day)
        else a.getString(R.string.schedule_range, formatTime(s.start), formatTime(s.end))
        return a.getString(R.string.schedule_when, time, daysText(s.days))
    }

    /** The days of the week in the order for the phone's region (from Sunday in the US, from Monday in Europe). */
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

    /** A new schedule ([existing] = null) or an edit. Default: at night, every day, allow only the list and contacts. */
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
            // Without days the schedule never applies: the dialog stays open.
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

    /** A new schedule goes at the end; an edited one stays in place. */
    private fun saveSchedule(schedule: Schedule, oldMode: ScheduleMode?) {
        val old = store.schedules
        store.schedules = if (old.any { it.id == schedule.id }) {
            old.map { if (it.id == schedule.id) schedule else it }
        } else {
            old + schedule
        }
        onSchedulesChanged()
        // Without contacts access this mode blocks nobody: we ask as soon as it is chosen. When only the
        // hours change we do not ask again: after two refusals that would open the settings on every save,
        // and the hint below the settings stays anyway.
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

    // --- Check a number --------------------------------------------------------------------

    private fun checkNumber() {
        val number = checkInput.text.toString()
        if (number.isBlank()) return
        val settings = store.settings
        val lists = store.lists()
        // The contacts lookup is I/O: do it on a background thread, as for a real call.
        a.load({
            val checked = NumberRules.needsContactCheck(number, settings, lists)
            val found = if (checked) Contacts.lookup(a, number) else false
            // Without a lookup (e.g. a hidden number) access still matters for the contacts schedule.
            val readable = if (checked) found != null else Contacts.canRead(a)
            val v = NumberRules.decide(number, found == true, settings, lists, contactsReadable = readable)
            v to NumberRules.listNote(number, v.reason, settings.home, lists)
        }) { (v, note) -> showCheckResult(v, settings.home, note) }
    }

    /** "Will be blocked · In the blacklist · Dentist": the note of the entry that decided it. */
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

    /** The pause or the country changed: the old answer may now be wrong. */
    fun hideCheckResult() {
        checkResult.visibility = View.GONE
    }

    private companion object {
        const val REQ_CONTACTS = 2
        /** Notifications for "Show the caller's country". */
        const val REQ_NOTIFY = 3
        /** Notifications for blocked calls. */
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
    }
}

/** "22:00" in the phone's format (12/24 hours); [minutes] are since midnight. */
fun formatTime(context: Context, minutes: Int): String {
    val c = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minutes / 60)
        set(Calendar.MINUTE, minutes % 60)
    }
    return DateFormat.getTimeFormat(context).format(c.time)
}
