package bg.callguard

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * The app's language. English by default, even when the phone is set to Bulgarian; the user
 * changes it with the button at the top right. The choice is kept in SharedPreferences and
 * applied to every Activity through attachBaseContext.
 */
object Lang {
    const val EN = "en"
    const val BG = "bg"
    val ALL = listOf(EN, BG)

    private const val PREFS = "callguard"
    private const val KEY = "language"

    fun current(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, EN)?.takeIf { it in ALL } ?: EN

    fun set(activity: Activity, tag: String) {
        if (tag == current(activity)) return
        // commit, so it is saved before recreate() reads the language again.
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).commit()
        activity.recreate()
    }

    fun wrap(base: Context): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(current(base)))
        return base.createConfigurationContext(config)
    }
}
