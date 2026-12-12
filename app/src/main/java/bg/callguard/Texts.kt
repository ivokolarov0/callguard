package bg.callguard

import android.content.Context
import java.util.Locale

/** Текстове, които трябват и на екрана, и в известията. Context-ът трябва да е на езика на приложението (Lang.wrap). */
object Texts {

    fun locale(context: Context): Locale = context.resources.configuration.locales[0]

    fun countryName(context: Context, c: Country, locale: Locale = locale(context)): String =
        Locale.Builder().setRegion(c.iso).build().getDisplayCountry(locale).ifEmpty { c.iso }

    fun reason(context: Context, r: Reason, home: Country): String =
        if (r == Reason.HOME) {
            context.getString(R.string.reason_home, countryName(context, home))
        } else {
            context.getString(reasonRes(r))
        }

    /** Записите до версия 1.1 пазят причината като български текст: превеждаме я към кода ѝ. */
    fun logReason(context: Context, code: String, home: Country): String {
        val reason = Reason.entries.firstOrNull { it.name == code } ?: LEGACY_REASONS[code]
        return reason?.let { reason(context, it, home) } ?: code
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
        Reason.ERROR -> R.string.reason_error
    }

    private const val LEGACY_HIDDEN = "скрит номер"
    private val LEGACY_REASONS = mapOf(
        "филтърът е изключен" to Reason.FILTER_OFF,
        "български номер" to Reason.HOME,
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
