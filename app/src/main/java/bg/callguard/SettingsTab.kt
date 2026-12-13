package bg.callguard

import android.Manifest
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.text.format.DateFormat
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import java.util.Calendar

/** Раздел "Настройки": настройките, белият и черният списък и "Провери номер". */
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
    private val listInput: EditText = a.findViewById(R.id.listInput)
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

        a.findViewById<View>(R.id.addAllow).setOnClickListener { addToList(white = true) }
        a.findViewById<View>(R.id.addBlock).setOnClickListener { addToList(white = false) }
        a.findViewById<View>(R.id.addCountry).setOnClickListener { addCountry() }
        a.findViewById<View>(R.id.checkButton).setOnClickListener { checkNumber() }
        a.findViewById<TextView>(R.id.footer).text = a.getString(R.string.footer, a.versionName())
    }

    fun onResume() {
        refreshCountry()
        refreshContactsHint()
        refreshNotifyHint()
        refreshBlockAction()
        refreshNotify()
        refreshLists()
    }

    fun onSaveInstanceState(out: Bundle) {
        out.putLong(STATE_CONTACTS_ASKED_AT, contactsAskedAt)
        contactsAskedBy?.let { out.putInt(STATE_CONTACTS_ASKED_BY, it.id) }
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
        // Контактите трябват на "Само контакти", на "Пускай чужди контакти" и на известието, за да не
        // се показва за контакт. Най-важното е "Само контакти": без достъп то не блокира нищо.
        val needed = swOnlyContacts.isChecked || swContacts.isChecked || swShowCountry.isChecked
        contactsHint.visibility = if (needed && !Contacts.canRead(a)) View.VISIBLE else View.GONE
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

    private fun formatTime(minutes: Int): String {
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
        }
        return DateFormat.getTimeFormat(a).format(c.time)
    }

    // --- Бял и черен списък ----------------------------------------------------------------

    private fun addToList(white: Boolean) {
        val pattern = NumberRules.listPattern(listInput.text.toString(), a.home())
        if (pattern == null) {
            a.toast(a.getString(R.string.list_invalid))
            return
        }
        listInput.text.clear()
        a.addToList(white, pattern)
    }

    /** Цяла държава като префикс (+44*): избор от списъка, после в кой списък да отиде. */
    private fun addCountry() {
        CountryPicker.show(a, R.string.add_country_title) { country ->
            val pattern = "+${country.code}*"
            AlertDialog.Builder(a)
                .setTitle(a.countryLabel(country))
                .setMessage(a.getString(R.string.add_country_text, pattern))
                .setPositiveButton(R.string.add_block) { _, _ -> a.addToList(white = false, pattern) }
                .setNeutralButton(R.string.add_allow) { _, _ -> a.addToList(white = true, pattern) }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    fun refreshLists() {
        val lists = store.lists()
        allowedTitle.text = a.getString(R.string.list_allowed, lists.white.size)
        blockedTitle.text = a.getString(R.string.list_blocked, lists.black.size)
        fillList(allowedBox, lists.white, white = true)
        fillList(blockedBox, lists.black, white = false)
    }

    private fun fillList(box: LinearLayout, entries: Set<String>, white: Boolean) {
        box.removeAllViews()
        if (entries.isEmpty()) {
            box.addView(TextView(a).apply {
                setTextAppearance(R.style.Text_Caption)
                setText(R.string.list_empty)
                setPadding(0, a.px(6), 0, a.px(6))
            })
            return
        }
        val home = a.home()
        for (pattern in entries.sorted()) {
            val row = a.layoutInflater.inflate(R.layout.item_list_entry, box, false)
            row.findViewById<View>(R.id.dot).setBackgroundResource(if (white) R.drawable.dot_allow else R.drawable.dot_block)
            row.findViewById<TextView>(R.id.number).text = pattern
            Countries.forNumber(pattern.removeSuffix("*"), preferred = home)?.let { country ->
                row.findViewById<TextView>(R.id.country).apply {
                    text = "${Countries.flag(country.iso)} ${a.countryName(country)}"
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
            val found = if (NumberRules.needsContactCheck(number, settings, lists)) Contacts.lookup(a, number) else false
            NumberRules.decide(number, found == true, settings, lists, contactsReadable = found != null)
        }) { v -> showCheckResult(v, settings.home) }
    }

    private fun showCheckResult(v: Verdict, home: Country) {
        checkResult.visibility = View.VISIBLE
        checkResult.setBackgroundResource(if (v.allow) R.drawable.bg_pill_allow else R.drawable.bg_pill_block)
        checkResult.setTextColor(a.getColor(if (v.allow) R.color.on_primary_container else R.color.on_danger_container))
        checkResult.text = a.getString(if (v.allow) R.string.check_allow else R.string.check_block) +
            " · " + Texts.reason(a, v.reason, home)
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
    }
}
