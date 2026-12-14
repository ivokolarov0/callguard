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

    /** Whether the number is in the contacts. Also false on error: good enough for the country notification. */
    fun contains(context: Context, number: String): Boolean = lookup(context, number) == true

    /**
     * Looks the number up through PhoneLookup, which compares numbers loosely (+44… and 0044… match).
     * ENTERPRISE_CONTENT_FILTER_URI also searches the work profile's contacts.
     * null = the lookup failed (no permission or the provider threw): then nobody should be
     * blocked because of "Allow only contacts".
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
