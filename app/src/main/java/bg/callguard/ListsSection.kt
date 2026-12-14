package bg.callguard

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** "Твоите списъци" в раздел "Начало": белият и черният списък, добавяне, търсене и бележки. */
class ListsSection(private val a: MainActivity, savedInstanceState: Bundle?) {

    private val store = a.store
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

    init {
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
                if (!searchQuiet) refresh()
            }
        })
    }

    fun onSaveInstanceState(out: Bundle) {
        out.putInt(STATE_DURATION, durationChoice)
        durationDate?.let { out.putLong(STATE_DURATION_DATE, it.toEpochDay()) }
    }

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
    fun refresh() {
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
                    // Бележката се вижда и в отговора на "Провери номер" (в "Настройки").
                    a.hideCheckResult()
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

    private companion object {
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
