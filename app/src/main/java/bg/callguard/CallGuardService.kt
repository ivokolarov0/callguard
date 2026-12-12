package bg.callguard

import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.TelecomManager
import android.util.Log

/**
 * Системата извиква тази услуга за всяко обаждане, след като приложението е получило
 * ролята ROLE_CALL_SCREENING. Ако не отговори до ~5 секунди, обаждането минава.
 */
class CallGuardService : CallScreeningService() {

    private val main = Handler(Looper.getMainLooper())

    override fun onScreenCall(details: Call.Details) {
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) {
            respond(details, allow = true)
            return
        }

        // При SIP/IMS обаждане адресът е "номер@домейн;параметри": остава само номерът.
        val number = if (details.handlePresentation == TelecomManager.PRESENTATION_ALLOWED) {
            NumberRules.stripSipParts(details.handle?.schemeSpecificPart)
        } else {
            null
        }

        // Търсенето в контактите и записът в лога са I/O, затова не ги правим на главната нишка.
        // Изключение тук не бива да убие процеса: на обаждането винаги се отговаря.
        Thread {
            var home = Countries.DEFAULT
            val verdict = try {
                val store = Store(this)
                val settings = store.settings
                home = settings.home
                val isContact = NumberRules.needsContactCheck(number, settings) && Contacts.contains(this, number!!)
                NumberRules.decide(number, isContact, settings, store.lists())
            } catch (e: Exception) {
                Log.w(TAG, "screening failed, letting the call through", e)
                Verdict(true, NumberRules.origin(number, home), Reason.ERROR)
            }
            main.post { respond(details, verdict.allow) }
            if (!verdict.allow) {
                try {
                    // Причината се пази като код, а скритият номер като "", за да се показват на избрания език.
                    Store(this).addBlocked(number?.trim().orEmpty(), verdict.reason.name)
                } catch (e: Exception) {
                    Log.w(TAG, "could not write the blocked-calls log", e)
                }
                try {
                    if (Store(this).notifyMode == NotifyMode.EVERY_CALL) {
                        Notifier.blockedCall(this, number?.trim().orEmpty(), verdict.reason.name, home)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "could not show the blocked-call notification", e)
                }
            }
            Log.i(TAG, "${verdict.origin} -> ${if (verdict.allow) "пуснат" else "отхвърлен"} (${verdict.reason})")
        }.start()
    }

    private fun respond(details: Call.Details, allow: Boolean) {
        val response = if (allow) {
            CallResponse.Builder().build()
        } else {
            CallResponse.Builder()
                .setDisallowCall(true)
                .setRejectCall(true)
                .setSkipNotification(true)
                .setSkipCallLog(false)
                .build()
        }
        try {
            respondToCall(details, response)
        } catch (e: Exception) {
            Log.w(TAG, "respondToCall failed", e)
        }
    }

    private companion object {
        const val TAG = "CallGuard"
    }
}
