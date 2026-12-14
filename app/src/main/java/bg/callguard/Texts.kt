package bg.callguard

import android.content.Context
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Текстове, които трябват и на екрана, и в известията. Context-ът трябва да е на езика на приложението (Lang.wrap). */
object Texts {

    fun locale(context: Context): Locale = context.resources.configuration.locales[0]

    fun countryName(context: Context, c: Country, locale: Locale = locale(context)): String = Countries.name(c, locale)

    fun reason(context: Context, r: Reason, home: Country): String =
        if (r == Reason.HOME) {
            context.getString(R.string.reason_home, countryName(context, home))
        } else {
            context.getString(reasonRes(r))
        }

    /** Причината от лога, като код или (до версия 1.1) като български текст. */
    fun logReason(context: Context, code: String, home: Country): String =
        Reason.of(code)?.let { reason(context, it, home) } ?: code

    /** "+44* винаги ще звъни" или, за временен запис, "+44* ще звъни до 14 дек, 15:30". [until] = 0: постоянен. */
    fun addedToList(context: Context, white: Boolean, pattern: String, until: Long): String = when (until) {
        0L -> context.getString(if (white) R.string.list_added_allow else R.string.list_added_block, pattern)
        else -> context.getString(
            if (white) R.string.list_added_allow_until else R.string.list_added_block_until,
            pattern,
            dateTime(context, until),
        )
    }

    /** "14 дек, 15:30" на езика на приложението. */
    fun dateTime(context: Context, time: Long): String {
        val locale = locale(context)
        return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "dMMMjmm"), locale).format(Date(time))
    }

    /** До версия 1.1 скритият номер се пазеше като текста "скрит номер". */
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
