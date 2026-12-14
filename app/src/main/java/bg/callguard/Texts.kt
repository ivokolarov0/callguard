package bg.callguard

import android.content.Context
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Texts needed both on screen and in notifications. The Context must be in the app's language (Lang.wrap). */
object Texts {

    fun locale(context: Context): Locale = context.resources.configuration.locales[0]

    fun countryName(context: Context, c: Country, locale: Locale = locale(context)): String = Countries.name(c, locale)

    fun reason(context: Context, r: Reason, home: Country): String =
        if (r == Reason.HOME) {
            context.getString(R.string.reason_home, countryName(context, home))
        } else {
            context.getString(reasonRes(r))
        }

    /** The reason from the log, as a code or (up to version 1.1) as Bulgarian text. */
    fun logReason(context: Context, code: String, home: Country): String =
        Reason.of(code)?.let { reason(context, it, home) } ?: code

    /** "+44* will always ring" or, for a temporary entry, "+44* will ring until 14 Dec, 15:30". [until] = 0: permanent. */
    fun addedToList(context: Context, white: Boolean, pattern: String, until: Long): String = when (until) {
        0L -> context.getString(if (white) R.string.list_added_allow else R.string.list_added_block, pattern)
        else -> context.getString(
            if (white) R.string.list_added_allow_until else R.string.list_added_block_until,
            pattern,
            dateTime(context, until),
        )
    }

    /** "14 Dec, 15:30" in the app's language. */
    fun dateTime(context: Context, time: Long): String {
        val locale = locale(context)
        return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMjmm"), locale).format(Date(time))
    }

    /** Up to version 1.1 a hidden number was stored as the Bulgarian text for "hidden number". */
    fun isHidden(number: String): Boolean = number.isBlank() || number == LEGACY_HIDDEN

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
        Reason.NOT_CONTACT -> R.string.reason_not_contact
        Reason.ERROR -> R.string.reason_error
        Reason.PAUSED -> R.string.reason_paused
        Reason.SCHEDULE -> R.string.reason_schedule
        Reason.SCHEDULE_SILENCED -> R.string.reason_schedule_silenced
    }

    private const val LEGACY_HIDDEN = "скрит номер"
}
