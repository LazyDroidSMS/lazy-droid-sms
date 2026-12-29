package io.github.jpbaking.smsgateway.defaultsms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class PhoneContact(val name: String, val number: String, val photo: Uri?, val label: String? = null)

/** Names and photos from the phone's contacts. Android grants the permission with the default SMS role. */
class PhoneContacts(private val context: Context) {
    private class Lookup(val contact: PhoneContact?)

    private val cache = ConcurrentHashMap<String, Lookup>()

    private val country: String
        get() = context.getSystemService(TelephonyManager::class.java).simCountryIso
            .ifEmpty { Locale.getDefault().country }.uppercase(Locale.US)

    private fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
        PackageManager.PERMISSION_GRANTED

    /** Forget what was looked up, so renamed contacts show their new name. */
    fun refresh() = cache.clear()

    /** Does disk work the first time for each number. */
    fun find(number: String): PhoneContact? {
        if (number.isBlank() || !allowed()) return null
        return cache.getOrPut(number) { Lookup(query(number)) }.contact
    }

    private fun query(number: String): PhoneContact? = runCatching {
        context.contentResolver.query(
            Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
            arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI),
            null, null, null,
        )?.use { c ->
            if (!c.moveToFirst()) return@use null
            c.getString(0)?.let { PhoneContact(it, number, c.getString(1)?.let(Uri::parse)) }
        }
    }.getOrNull()

    fun nameOrNumber(number: String): String = find(number)?.name ?: format(number)

    fun format(number: String): String =
        if (number.any(Char::isLetter)) number else PhoneNumberUtils.formatNumber(number, country) ?: number

    /** Everyone with a phone number, or those that match [query], by name. */
    fun list(query: String = "", limit: Int = 2000): List<PhoneContact> {
        if (!allowed()) return emptyList()
        val uri = if (query.isBlank()) Phone.CONTENT_URI
        else Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(query.trim()))
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.PHOTO_THUMBNAIL_URI, Phone.TYPE, Phone.LABEL),
                null, null, "${Phone.DISPLAY_NAME} COLLATE LOCALIZED",
            )?.use { c ->
                val seen = HashSet<String>()
                buildList {
                    while (c.moveToNext() && size < limit) {
                        val name = c.getString(0) ?: continue
                        val number = c.getString(1) ?: continue
                        // The same number often comes from several accounts.
                        if (!seen.add(name + number.filter(Char::isDigit).takeLast(9))) continue
                        val label = Phone.getTypeLabel(context.resources, c.getInt(3), c.getString(4)).toString()
                        add(PhoneContact(name, number, c.getString(2)?.let(Uri::parse), label))
                    }
                }
            }
        }.getOrNull().orEmpty()
    }
}
