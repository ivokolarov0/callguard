package bg.callguard

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import android.text.format.DateFormat
import android.util.Log
import java.util.Date

/**
 * Паузата на защитата: докато трае, всяко обаждане минава ([Reason.PAUSED]), а ролята за
 * проверка на обажданията остава. Сменя се от екрана, от плочката в бързите настройки и от уиджета;
 * след всяка смяна [changed] опреснява другите две.
 */
object Protection {

    /** Пауза, докато потребителят не включи защитата сам. */
    const val FOREVER = Long.MAX_VALUE

    /** Плочката и уиджетът спират защитата за толкова: забравената пауза свършва сама. */
    const val QUICK_PAUSE_MS = 60 * 60 * 1000L

    /** Най-дългата пауза с край. [Store.pausedUntil] скъсява по-дълга (напр. след връщане на часовника). */
    const val MAX_TIMED_PAUSE_MS = QUICK_PAUSE_MS

    private const val TAG = "CallGuard"

    /** Без ролята системата не пита CallGuard за обажданията, т.е. защитата е изключена. */
    fun hasRole(context: Context): Boolean =
        context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true

    fun pausedUntil(context: Context): Long = Store(context).pausedUntil

    /** [until] е момент във времето или [FOREVER]. */
    fun pause(context: Context, until: Long) {
        Store(context).pausedUntil = until
        changed(context)
    }

    fun resume(context: Context) {
        Store(context).pausedUntil = 0
        changed(context)
    }

    /** Пауза за [QUICK_PAUSE_MS] от плочката и уиджета. */
    fun quickPause(context: Context) = pause(context, System.currentTimeMillis() + QUICK_PAUSE_MS)

    /**
     * От плочката: включена защита спира за [QUICK_PAUSE_MS], а спряната се включва. Плочката се
     * опреснява при всяко отваряне на панела, затова показва това, което ще направи натискането.
     */
    fun toggle(context: Context) {
        if (pausedUntil(context) != 0L) resume(context) else quickPause(context)
    }

    /** Опреснява плочката и уиджета. Вика се и при отваряне на екрана: ролята може да е сменена отвън. */
    fun changed(context: Context) {
        try {
            TileService.requestListeningState(context, ComponentName(context, ProtectionTile::class.java))
        } catch (e: Exception) {
            // Някои системи не позволяват това за плочки, които не са добавени.
            Log.w(TAG, "could not refresh the quick settings tile", e)
        }
        ProtectionWidget.update(context)
    }

    /** "15:30" по формата на телефона (12/24 часа). [context] трябва да е на езика на приложението. */
    fun time(context: Context, until: Long): String = DateFormat.getTimeFormat(context).format(Date(until))
}
