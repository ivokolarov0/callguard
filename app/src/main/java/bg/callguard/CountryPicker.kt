package bg.callguard

import android.app.AlertDialog
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import java.text.Collator
import java.util.Locale

/** A dialog with all countries and search by name (also in English), ISO code or calling code. */
object CountryPicker {

    fun show(a: MainActivity, title: Int, selected: Country? = null, onPick: (Country) -> Unit) {
        val locale = a.appLocale()
        val collator = Collator.getInstance(locale)
        val all = Countries.ALL
            .map { Item(it, a.countryName(it, locale), a.countryName(it, Locale.ENGLISH)) }
            .sortedWith { x, y -> collator.compare(x.name, y.name) }
        var shown = all

        val view = a.layoutInflater.inflate(R.layout.dialog_country, null)
        val search = view.findViewById<EditText>(R.id.search)
        val list = view.findViewById<ListView>(R.id.list)
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView ?: a.layoutInflater.inflate(R.layout.item_country, parent, false)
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

        val dialog = AlertDialog.Builder(a)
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

    private class Item(val country: Country, val name: String, val englishName: String) {
        fun matches(query: String, locale: Locale): Boolean {
            val digits = query.removePrefix("+").trim()
            if (digits.isNotEmpty() && digits.all { it in '0'..'9' }) return country.code.startsWith(digits)
            return name.lowercase(locale).contains(query.lowercase(locale)) ||
                englishName.lowercase(Locale.ENGLISH).contains(query.lowercase(Locale.ENGLISH)) ||
                country.iso.equals(query, ignoreCase = true)
        }
    }
}
