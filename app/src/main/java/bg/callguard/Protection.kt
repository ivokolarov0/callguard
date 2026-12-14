package bg.callguard

import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.TileService
import android.text.format.DateFormat
import android.util.Log
import java.util.Date

/**
 * Pausing protection: while paused, every call goes through ([Reason.PAUSED]) and the call
 * screening role is kept. It is changed from the screen, the quick settings tile and the widget;
 * after each change [changed] refreshes the other two.
 */
object Protection {

    /** Paused until the user turns protection back on. */
    const val FOREVER = Long.MAX_VALUE

    /** The tile and the widget pause protection for this long: a forgotten pause ends by itself. */
    const val QUICK_PAUSE_MS = 60 * 60 * 1000L

    /** The longest pause with an end. [Store.pausedUntil] shortens a longer one (e.g. after the clock is set back). */
    const val MAX_TIMED_PAUSE_MS = QUICK_PAUSE_MS

    private const val TAG = "CallGuard"

    /** Without the role the system does not ask CallGuard about calls, i.e. protection is off. */
    fun hasRole(context: Context): Boolean =
        context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true

    fun pausedUntil(context: Context): Long = Store(context).pausedUntil

    /** [until] is a point in time or [FOREVER]. */
    fun pause(context: Context, until: Long) {
        Store(context).pausedUntil = until
        changed(context)
    }

    fun resume(context: Context) {
        Store(context).pausedUntil = 0
        changed(context)
    }

    /** A pause of [QUICK_PAUSE_MS] from the tile and the widget. */
    fun quickPause(context: Context) = pause(context, System.currentTimeMillis() + QUICK_PAUSE_MS)

    /**
     * From the tile: active protection pauses for [QUICK_PAUSE_MS], and paused protection resumes. The
     * tile refreshes every time the panel opens, so it shows what a tap will do.
     */
    fun toggle(context: Context) {
        if (pausedUntil(context) != 0L) resume(context) else quickPause(context)
    }

    /** Refreshes the tile and the widget. Also called when the screen opens: the role may have changed elsewhere. */
    fun changed(context: Context) {
        try {
            TileService.requestListeningState(context, ComponentName(context, ProtectionTile::class.java))
        } catch (e: Exception) {
            // Some systems do not allow this for tiles that have not been added.
            Log.w(TAG, "could not refresh the quick settings tile", e)
        }
        ProtectionWidget.update(context)
    }

    /** "15:30" in the phone's format (12/24 hours). [context] must be in the app's language. */
    fun time(context: Context, until: Long): String = DateFormat.getTimeFormat(context).format(Date(until))
}
