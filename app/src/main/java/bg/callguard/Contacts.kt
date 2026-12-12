package bg.callguard

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.util.Log

object Contacts {

    fun canRead(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Дали номерът е в контактите. false и при грешка: за известието за държавата това стига. */
    fun contains(context: Context, number: String): Boolean = lookup(context, number) == true

    /**
     * Търси номера през PhoneLookup, който сравнява номерата гъвкаво (+44… и 0044… съвпадат).
     * ENTERPRISE_CONTENT_FILTER_URI търси и в контактите от служебния профил.
     * null = търсенето не е успяло (няма достъп или доставчикът е хвърлил грешка): тогава никой
     * не бива да се блокира заради "Пускай само контакти".
     */
    fun lookup(context: Context, number: String): Boolean? {
        if (number.isBlank()) return false
        if (!canRead(context)) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.ENTERPRISE_CONTENT_FILTER_URI, Uri.encode(number))
        return try {
            context.contentResolver
                .query(uri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)
                ?.use { it.count > 0 }
        } catch (e: Exception) {
            Log.w("CallGuard", "contacts lookup failed", e)
            null
        }
    }
}
