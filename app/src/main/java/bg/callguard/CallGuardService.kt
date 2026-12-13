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
            respond(details, allow = true, BlockAction.REJECT)
            return
        }
        // Не знаем кога е свършило предишното обаждане, затова неговото известие се маха тук.
        CallerNotifier.cancel(this)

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
            var settings: Settings? = null
            var lists = NumberLists()
            var checked = false
            var isContact = false
            var action = BlockAction.REJECT
            val verdict = try {
                val store = Store(this)
                action = store.blockAction
                val s = store.settings
                settings = s
                home = s.home
                lists = store.lists()
                checked = NumberRules.needsContactCheck(number, s, lists)
                // Без достъп до контактите или при грешка в търсенето "Пускай само контакти" не блокира:
                // всеки номер би изглеждал непознат. Достъпът се проверява веднъж, в самото търсене.
                val found = if (checked) Contacts.lookup(this, number!!) else false
                isContact = found == true
                // Без търсене (напр. скрит номер) достъпът пак има значение за графика с контактите.
                val readable = if (checked) found != null else Contacts.canRead(this)
                NumberRules.decide(number, isContact, s, lists, contactsReadable = readable)
            } catch (e: Exception) {
                Log.w(TAG, "screening failed, letting the call through", e)
                Verdict(true, NumberRules.origin(number, home), Reason.ERROR)
            }
            // Графикът "заглуши всички" заглушава, дори ако за блокираните е избрано "Отхвърли".
            if (verdict.reason == Reason.SCHEDULE_SILENCED) action = BlockAction.SILENCE
            main.post { respond(details, verdict.allow, action) }
            // Обаждането вече е пуснато: търсенето в контактите само заради известието не го бави.
            settings?.let { s ->
                try {
                    val notice = NumberRules.callerNotice(number, false, verdict, s)
                    val contact = notice != null && (if (checked) isContact else Contacts.contains(this, number!!))
                    if (notice != null && !contact && CallerNotifier.canPost(this)) {
                        CallerNotifier.show(this, number?.trim().orEmpty(), notice)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "could not show the caller's country", e)
                }
            }
            if (NumberRules.isRecentCall(number, verdict, home, lists)) {
                try {
                    // В международен вид: националният формат зависи от държавата, а тя може да се смени.
                    Store(this).addRecent(NumberRules.canonical(number, home), verdict.reason.name)
                } catch (e: Exception) {
                    Log.w(TAG, "could not write the recent-calls log", e)
                }
            }
            if (verdict.reason == Reason.SCHEDULE_SILENCED) {
                // Заглушеното от графика (често от контакт или от белия списък) остава в лога, за да
                // се види кой е звънял, но не е блокирано: не влиза в статистиката, броячите и известията.
                try {
                    Store(this).addBlocked(number?.trim().orEmpty(), verdict.reason.name, count = false)
                } catch (e: Exception) {
                    Log.w(TAG, "could not write the blocked-calls log", e)
                }
            } else if (!verdict.allow) {
                try {
                    // Причината се пази като код, а скритият номер като "", за да се показват на избрания език.
                    // При черния списък и записът, заради който е блокиран: до обаждането се вижда неговата бележка.
                    val pattern = if (verdict.reason == Reason.BLACKLIST) {
                        NumberRules.matchingPattern(number, home, lists.black).orEmpty()
                    } else {
                        ""
                    }
                    Store(this).addBlocked(number?.trim().orEmpty(), verdict.reason.name, pattern = pattern)
                } catch (e: Exception) {
                    Log.w(TAG, "could not write the blocked-calls log", e)
                }
                // "Блокирани днес" в уиджета.
                ProtectionWidget.update(this)
                try {
                    if (Store(this).notifyMode == NotifyMode.EVERY_CALL) {
                        Notifier.blockedCall(this, number?.trim().orEmpty(), verdict.reason.name, home, action)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "could not show the blocked-call notification", e)
                }
            }
            val outcome = when {
                verdict.reason == Reason.PAUSED -> "пуснат, защитата е на пауза"
                verdict.allow -> "пуснат"
                action == BlockAction.SILENCE -> "заглушен"
                else -> "отхвърлен"
            }
            Log.i(TAG, "${verdict.origin} -> $outcome (${verdict.reason})")
        }.start()
    }

    private fun respond(details: Call.Details, allow: Boolean, action: BlockAction) {
        val response = when {
            allow -> CallResponse.Builder().build()
            // Обаждането не се спира: телефонът го показва без звън и то остава като пропуснато.
            action == BlockAction.SILENCE -> CallResponse.Builder()
                .setSilenceCall(true)
                .build()
            else -> CallResponse.Builder()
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
