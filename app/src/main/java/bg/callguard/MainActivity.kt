package bg.callguard

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.telecom.TelecomManager
import android.text.format.DateFormat
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Един екран: състояние, настройки, списъци, проверка на номер, лог на блокираните. */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var statusCard: View
    private lateinit var statusIcon: ImageView
    private lateinit var statusTitle: TextView
    private lateinit var statusText: TextView
    private lateinit var enableButton: Button
    private lateinit var blockedCount: TextView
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
    private var logListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val io = Executors.newSingleThreadExecutor()
    private var roleRequestedAt = 0L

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
        findViewById<View>(R.id.rowEnabled).setOnClickListener { swEnabled.toggle() }
        findViewById<View>(R.id.rowContacts).setOnClickListener { swContacts.toggle() }
        findViewById<View>(R.id.rowHidden).setOnClickListener { swHidden.toggle() }
        contactsHint.setOnClickListener { askContacts() }

        enableButton.setOnClickListener { requestRole() }
        findViewById<View>(R.id.addAllow).setOnClickListener { addToList(white = true) }
        findViewById<View>(R.id.addBlock).setOnClickListener { addToList(white = false) }
        findViewById<View>(R.id.checkButton).setOnClickListener { checkNumber() }
        findViewById<View>(R.id.clearLog).setOnClickListener { confirmClear() }
        findViewById<View>(R.id.recordingButton).setOnClickListener { openCallSettings() }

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

        if (savedInstanceState == null && s.allowContacts && !Contacts.canRead(this)) askContacts()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        refreshContactsHint()
        refreshLists()
        refreshLog()
        logListener = store.onLogChanged { refreshLog() }
    }

    override fun onPause() {
        super.onPause()
        logListener?.let { store.removeListener(it) }
        logListener = null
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
        val held = hasRole()
        val on = held && swEnabled.isChecked
        val fg = getColor(if (on) R.color.on_primary_container else R.color.on_warning_container)
        statusCard.setBackgroundResource(if (on) R.drawable.bg_status_on else R.drawable.bg_status_off)
        statusIcon.setImageResource(if (on) R.drawable.ic_shield_check else R.drawable.ic_shield_alert)
        statusIcon.imageTintList = ColorStateList.valueOf(if (on) getColor(R.color.primary) else fg)
        statusTitle.setTextColor(fg)
        statusText.setTextColor(fg)
        blockedCount.setTextColor(fg)
        statusTitle.setText(
            when {
                !held -> R.string.status_off_title
                !on -> R.string.status_paused_title
                else -> R.string.status_on_title
            },
        )
        statusText.setText(
            when {
                !held -> R.string.status_off_text
                !on -> R.string.status_paused_text
                else -> R.string.status_on_text
            },
        )
        enableButton.visibility = if (held) View.GONE else View.VISIBLE
    }

    // --- Настройки -------------------------------------------------------------------------

    private fun saveSettings() {
        store.settings = Settings(swEnabled.isChecked, swContacts.isChecked, swHidden.isChecked)
        refreshStatus()
        refreshContactsHint()
    }

    private fun askContacts() {
        if (!Contacts.canRead(this)) requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
    }

    private fun refreshContactsHint() {
        contactsHint.visibility = if (swContacts.isChecked && !Contacts.canRead(this)) View.VISIBLE else View.GONE
    }

    // --- Бял и черен списък ----------------------------------------------------------------

    private fun addToList(white: Boolean) {
        val pattern = NumberRules.listPattern(listInput.text.toString())
        if (pattern == null) {
            toast(getString(R.string.list_invalid))
            return
        }
        store.addToList(white, pattern)
        listInput.text.clear()
        refreshLists()
        toast(getString(if (white) R.string.list_added_allow else R.string.list_added_block, pattern))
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
        for (pattern in entries.sorted()) {
            val row = layoutInflater.inflate(R.layout.item_list_entry, box, false)
            row.findViewById<View>(R.id.dot).setBackgroundResource(if (white) R.drawable.dot_allow else R.drawable.dot_block)
            row.findViewById<TextView>(R.id.number).text = pattern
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
            " · " + getString(reasonRes(v.reason))
    }

    // --- Блокирани обаждания ---------------------------------------------------------------

    /** Файлът се чете във фонова нишка; на екрана се показват само последните [LOG_ROWS] записа. */
    private fun refreshLog() {
        io.execute {
            val entries = store.blocked()
            val total = store.totalBlocked()
            runOnUiThread { if (!isDestroyed) showLog(entries, total) }
        }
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

        val locale = resources.configuration.locales[0]
        val format = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMjmm"), locale)
        logBox.removeAllViews()
        for (e in entries.take(LOG_ROWS)) {
            val row = layoutInflater.inflate(R.layout.item_blocked, logBox, false)
            // До версия 1.1 скритият номер се пазеше като текста "скрит номер".
            val hidden = e.number.isBlank() || e.number == LEGACY_HIDDEN
            val time = format.format(Date(e.time))
            row.findViewById<TextView>(R.id.number).text = if (hidden) getString(R.string.hidden_number) else e.number
            // При скрит номер причината е същата като заглавието, затова показваме само часа.
            row.findViewById<TextView>(R.id.detail).text = if (hidden) time else "${reasonText(e.reason)} · $time"
            val pattern = if (hidden) null else NumberRules.listPattern(e.number)
            if (pattern != null) row.setOnClickListener { confirmAllow(pattern) }
            logBox.addView(row)
        }
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.log_clear_title)
            .setMessage(R.string.log_clear_text)
            .setPositiveButton(R.string.log_clear) { _, _ -> store.clear() }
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

    private fun reasonRes(r: Reason): Int = when (r) {
        Reason.FILTER_OFF -> R.string.reason_filter_off
        Reason.BULGARIAN -> R.string.reason_bulgarian
        Reason.LOCAL -> R.string.reason_local
        Reason.HIDDEN_ALLOWED -> R.string.reason_hidden_allowed
        Reason.HIDDEN -> R.string.reason_hidden
        Reason.WHITELIST -> R.string.reason_whitelist
        Reason.BLACKLIST -> R.string.reason_blacklist
        Reason.FOREIGN_CONTACT -> R.string.reason_foreign_contact
        Reason.FOREIGN -> R.string.reason_foreign
        Reason.ERROR -> R.string.reason_error
    }

    /** Записите до версия 1.1 пазят причината като български текст: превеждаме я към кода ѝ. */
    private fun reasonText(code: String): String {
        val reason = Reason.entries.firstOrNull { it.name == code } ?: LEGACY_REASONS[code]
        return reason?.let { getString(reasonRes(it)) } ?: code
    }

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

    private fun openCallSettings() {
        if (!tryStart(Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS))) toast(getString(R.string.recording_failed))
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
        const val LEGACY_HIDDEN = "скрит номер"
        val LEGACY_REASONS = mapOf(
            "филтърът е изключен" to Reason.FILTER_OFF,
            "български номер" to Reason.BULGARIAN,
            "местен номер" to Reason.LOCAL,
            "скрит номер, разрешен" to Reason.HIDDEN_ALLOWED,
            "скрит номер" to Reason.HIDDEN,
            "в белия списък" to Reason.WHITELIST,
            "в черния списък" to Reason.BLACKLIST,
            "чужд номер от контактите" to Reason.FOREIGN_CONTACT,
            "чужд номер" to Reason.FOREIGN,
            "грешка при проверката" to Reason.ERROR,
        )
    }
}
