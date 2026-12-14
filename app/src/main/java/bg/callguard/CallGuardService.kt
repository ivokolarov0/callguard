package bg.callguard

import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.TelecomManager
import android.util.Log

/**
 * The system calls this service for every call once the app holds the ROLE_CALL_SCREENING
 * role. If it does not respond within ~5 seconds, the call goes through.
 */
class CallGuardService : CallScreeningService() {

    private val main = Handler(Looper.getMainLooper())

    override fun onScreenCall(details: Call.Details) {
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) {
            respond(details, allow = true, BlockAction.REJECT)
            return
        }
        // We do not know when the previous call ended, so its notification is removed here.
        CallerNotifier.cancel(this)

        // For a SIP/IMS call the address is "number@domain;parameters": keep only the number.
        val number = if (details.handlePresentation == TelecomManager.PRESENTATION_ALLOWED) {
            NumberRules.stripSipParts(details.handle?.schemeSpecificPart)
        } else {
            null
        }

        // The contacts lookup and the log write are I/O, so they do not run on the main thread.
        // An exception here must not kill the process: the call always gets a response.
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
                // Without contacts access, or if the lookup fails, "Allow only contacts" does not block:
                // every number would look unknown. Access is checked once, in the lookup itself.
                val found = if (checked) Contacts.lookup(this, number!!) else false
                isContact = found == true
                // Without a lookup (e.g. a hidden number) access still matters for the contacts schedule.
                val readable = if (checked) found != null else Contacts.canRead(this)
                NumberRules.decide(number, isContact, s, lists, contactsReadable = readable)
            } catch (e: Exception) {
                Log.w(TAG, "screening failed, letting the call through", e)
                Verdict(true, NumberRules.origin(number, home), Reason.ERROR)
            }
            // The "silence all" schedule silences even if "Reject" is chosen for blocked calls.
            if (verdict.reason == Reason.SCHEDULE_SILENCED) action = BlockAction.SILENCE
            main.post { respond(details, verdict.allow, action) }
            // The call has already been let through: a contacts lookup just for the notification does not delay it.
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
                    // In international form: the national format depends on the country, which can change.
                    Store(this).addRecent(NumberRules.canonical(number, home), verdict.reason.name)
                } catch (e: Exception) {
                    Log.w(TAG, "could not write the recent-calls log", e)
                }
            }
            if (verdict.reason == Reason.SCHEDULE_SILENCED) {
                // A call silenced by a schedule (often from a contact or the whitelist) stays in the log to
                // show who called, but it is not blocked: it is left out of statistics, counters and notifications.
                try {
                    Store(this).addBlocked(number?.trim().orEmpty(), verdict.reason.name, count = false)
                } catch (e: Exception) {
                    Log.w(TAG, "could not write the blocked-calls log", e)
                }
            } else if (!verdict.allow) {
                try {
                    // The reason is stored as a code and a hidden number as "", so they show in the chosen language.
                    // For the blacklist, also the entry that blocked it: its note shows next to the call.
                    val pattern = if (verdict.reason == Reason.BLACKLIST) {
                        NumberRules.matchingPattern(number, home, lists.black).orEmpty()
                    } else {
                        ""
                    }
                    Store(this).addBlocked(number?.trim().orEmpty(), verdict.reason.name, pattern = pattern)
                } catch (e: Exception) {
                    Log.w(TAG, "could not write the blocked-calls log", e)
                }
                // "Blocked today" in the widget.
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
                verdict.reason == Reason.PAUSED -> "allowed, protection is paused"
                verdict.allow -> "allowed"
                action == BlockAction.SILENCE -> "silenced"
                else -> "rejected"
            }
            Log.i(TAG, "${verdict.origin} -> $outcome (${verdict.reason})")
        }.start()
    }

    private fun respond(details: Call.Details, allow: Boolean, action: BlockAction) {
        val response = when {
            allow -> CallResponse.Builder().build()
            // The call is not stopped: the phone shows it without ringing and it stays as a missed call.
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
