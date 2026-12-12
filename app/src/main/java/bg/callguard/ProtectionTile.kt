package bg.callguard

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Плочката в бързите настройки: показва дали защитата е включена, а натискането я спира за час
 * или я включва отново. Без ролята отваря приложението, за да се настрои. Не е "активна" плочка:
 * системата вика [onStartListening] при всяко отваряне на панела, затова изтеклата пауза се вижда веднага.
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
        // От заключен екран защитата не бива да се спира от всеки, който държи телефона.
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

    // Старият вариант с Intent е само за Android 13 и по-стари, където още работи.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
