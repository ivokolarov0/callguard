package bg.callguard

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * Езикът на приложението. По подразбиране е английски, дори когато телефонът е на български;
 * потребителят го сменя от бутона горе вдясно. Изборът се пази в SharedPreferences и се
 * прилага във всяка Activity през attachBaseContext.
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
        // commit, за да е записано, преди recreate() да прочете езика наново.
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, tag).commit()
        activity.recreate()
    }

    fun wrap(base: Context): Context {
        val config = Configuration(base.resources.configuration)
        config.setLocale(Locale.forLanguageTag(current(base)))
        return base.createConfigurationContext(config)
    }
}
