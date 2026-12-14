package bg.callguard

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * The quick settings tile: shows whether protection is on, and a tap pauses it for an hour or
 * turns it back on. Without the role it opens the app to set it up. It is not an "active" tile:
 * the system calls [onStartListening] every time the panel opens, so an expired pause shows at once.
 */
class ProtectionTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    override fun onClick() {
        super.onClick()
        if (!Protection.hasRole(this)) {
            openApp()
            return
        }
        // From the lock screen, not just anyone holding the phone should be able to pause protection.
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    private fun toggle() {
        Protection.toggle(this)
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val ctx = Lang.wrap(this)
        val role = Protection.hasRole(this)
        val until = if (role) Protection.pausedUntil(this) else 0L
        val on = role && until == 0L
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = ctx.getString(R.string.app_name)
        tile.subtitle = when {
            !role -> ctx.getString(R.string.tile_not_set_up)
            until == Protection.FOREVER -> ctx.getString(R.string.tile_paused)
            until != 0L -> ctx.getString(R.string.tile_paused_until, Protection.time(ctx, until))
            else -> ctx.getString(R.string.tile_on)
        }
        tile.icon = Icon.createWithResource(this, if (on) R.drawable.ic_shield_check else R.drawable.ic_shield_alert)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tile.stateDescription = tile.subtitle
        tile.updateTile()
    }

    // The old Intent variant is only for Android 13 and older, where it still works.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = MainActivity.openHome(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
