package bg.callguard

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.telecom.TelecomManager
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Един екран: активиране, три превключвателя, проверка на номер, лог на блокираните. */
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var roleStatus: TextView
    private lateinit var roleButton: Button
    private lateinit var swEnabled: Switch
    private lateinit var swContacts: Switch
    private lateinit var swHidden: Switch
    private lateinit var contactsHint: TextView
    private lateinit var listInput: EditText
    private lateinit var whiteBox: LinearLayout
    private lateinit var blackBox: LinearLayout
    private lateinit var testInput: EditText
    private lateinit var testResult: TextView
    private lateinit var logView: TextView
    private var logListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val dp by lazy { resources.displayMetrics.density }
    private val timeFormat = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("bg"))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val pad = px(16)

        root.addView(text("Отхвърля обаждания от номера извън България. Без интернет, без реклами."))

        root.addView(header("Активиране"))
        roleStatus = text("")
        root.addView(roleStatus)
        roleButton = button("Задай като приложение за филтриране") { requestRole() }
        root.addView(roleButton)

        root.addView(header("Настройки"))
        swEnabled = switch("Филтърът е включен") { saveSettings() }
        swContacts = switch("Пускай чужди номера от контактите") {
            saveSettings()
            if (swContacts.isChecked) askContacts()
        }
        swHidden = switch("Пускай скрити номера (Private, Unknown)") { saveSettings() }
        contactsHint = text("Няма достъп до контактите, затова чуждите номера от тях също се отхвърлят.").apply {
            setOnClickListener { askContacts() }
        }
        root.addView(swEnabled)
        root.addView(swContacts)
        root.addView(contactsHint)
        root.addView(swHidden)

        root.addView(header("Бял и черен списък"))
        root.addView(text(
            "Номерата в белия списък винаги звънят, тези в черния винаги се отхвърлят, от която и държава да са. " +
                "За цял префикс сложи * накрая, напр. +44* или 0700*.",
        ))
        listInput = EditText(this).apply {
            hint = "напр. 0888123456 или +44*"
            inputType = InputType.TYPE_CLASS_PHONE
        }
        root.addView(listInput)
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(button("Към белия") { addToList(white = true) }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(button("Към черния") { addToList(white = false) }, LinearLayout.LayoutParams(0, WRAP, 1f))
        })
        root.addView(text("Бял списък", bold = true))
        whiteBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(whiteBox)
        root.addView(text("Черен списък", bold = true))
        blackBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(blackBox)

        root.addView(header("Провери номер"))
        testInput = EditText(this).apply {
            hint = "напр. +44 20 7946 0000"
            inputType = InputType.TYPE_CLASS_PHONE
        }
        root.addView(testInput)
        root.addView(button("Провери") { checkNumber() })
        testResult = text("")
        root.addView(testResult)

        root.addView(header("Запис на разговори"))
        root.addView(text("Ползвай вградения запис на телефонното приложение, ако го има. Записът е само за лични цели."))
        root.addView(button("Отвори настройките на обажданията") { openCallSettings() })

        root.addView(header("Блокирани обаждания"))
        logView = text("").apply { setTextIsSelectable(true) }
        root.addView(logView)
        root.addView(button("Изчисти списъка") { store.clear() })

        val scroll = ScrollView(this).apply { addView(root) }
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            // targetSdk 35 рисува под системните ленти, затова отместваме съдържанието ръчно.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left + pad, b.top + pad, b.right + pad, b.bottom + pad)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    insets.systemWindowInsetLeft + pad, insets.systemWindowInsetTop + pad,
                    insets.systemWindowInsetRight + pad, insets.systemWindowInsetBottom + pad,
                )
            }
            insets
        }
        setContentView(scroll)

        val s = store.settings
        swEnabled.isChecked = s.enabled
        swContacts.isChecked = s.allowContacts
        swHidden.isChecked = s.allowHidden

        if (savedInstanceState == null && s.allowContacts && !Contacts.canRead(this)) askContacts()
    }

    override fun onResume() {
        super.onResume()
        refreshRole()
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

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ROLE) {
            refreshRole()
            if (!hasRole()) {
                // Ако диалогът е бил отказан повече пъти, системата не го показва повече.
                Toast.makeText(
                    this,
                    "Избери CallGuard в Приложения по подразбиране › Приложение за идентифициране на обаждащия се и спам",
                    Toast.LENGTH_LONG,
                ).show()
                tryStart(Intent(AndroidSettings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshContactsHint()
    }

    private fun roleManager() = getSystemService(RoleManager::class.java)

    private fun hasRole(): Boolean = roleManager()?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true

    private fun requestRole() {
        val rm = roleManager()
        if (rm == null || !rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
            Toast.makeText(this, "Телефонът не поддържа филтриране на обаждания.", Toast.LENGTH_LONG).show()
            return
        }
        @Suppress("DEPRECATION")
        startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), REQ_ROLE)
    }

    private fun refreshRole() {
        val held = hasRole()
        roleStatus.text = if (held) "Активно: CallGuard филтрира входящите обаждания." else "Неактивно: натисни бутона и избери CallGuard."
        roleButton.visibility = if (held) View.GONE else View.VISIBLE
    }

    private fun askContacts() {
        if (!Contacts.canRead(this)) requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
    }

    private fun refreshContactsHint() {
        contactsHint.visibility = if (swContacts.isChecked && !Contacts.canRead(this)) View.VISIBLE else View.GONE
    }

    private fun saveSettings() {
        store.settings = Settings(swEnabled.isChecked, swContacts.isChecked, swHidden.isChecked)
        refreshContactsHint()
    }

    private fun checkNumber() {
        val number = testInput.text.toString()
        val settings = store.settings
        val isContact = NumberRules.needsContactCheck(number, settings) && Contacts.contains(this, number)
        val v = NumberRules.decide(number, isContact, settings, store.lists())
        testResult.text = (if (v.allow) "Ще звъни: " else "Ще бъде отхвърлен: ") + v.reason
    }

    private fun addToList(white: Boolean) {
        val pattern = NumberRules.listPattern(listInput.text.toString())
        if (pattern == null) {
            Toast.makeText(this, "Въведи номер, напр. 0888123456 или +44*", Toast.LENGTH_SHORT).show()
            return
        }
        store.addToList(white, pattern)
        listInput.text.clear()
        refreshLists()
        Toast.makeText(this, "$pattern е в ${if (white) "белия" else "черния"} списък", Toast.LENGTH_SHORT).show()
    }

    private fun refreshLists() {
        val lists = store.lists()
        fillList(whiteBox, lists.white, white = true)
        fillList(blackBox, lists.black, white = false)
    }

    private fun fillList(box: LinearLayout, entries: Set<String>, white: Boolean) {
        box.removeAllViews()
        if (entries.isEmpty()) {
            box.addView(text("Празен"))
            return
        }
        for (pattern in entries.sorted()) {
            box.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(text(pattern, 16f), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(button("Махни") {
                    store.removeFromList(white, pattern)
                    refreshLists()
                })
            })
        }
    }

    private fun refreshLog() {
        val entries = store.blocked()
        logView.text = if (entries.isEmpty()) {
            "Още няма блокирани обаждания."
        } else {
            entries.joinToString("\n") { "${timeFormat.format(Date(it.time))}  ${it.number}  (${it.reason})" }
        }
    }

    private fun openCallSettings() {
        if (!tryStart(Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS))) {
            Toast.makeText(this, "Не успях да отворя настройките на обажданията.", Toast.LENGTH_LONG).show()
        }
    }

    private fun tryStart(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    private fun px(value: Int) = (value * dp).toInt()

    private fun text(s: String, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, px(4), 0, px(4))
    }

    private fun header(s: String) = text(s, 18f, bold = true).apply { setPadding(0, px(20), 0, px(4)) }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun switch(label: String, onChange: () -> Unit) = Switch(this).apply {
        text = label
        textSize = 15f
        setPadding(0, px(8), 0, px(8))
        setOnClickListener { onChange() }
    }

    private companion object {
        const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        const val REQ_ROLE = 1
        const val REQ_CONTACTS = 2
    }
}
