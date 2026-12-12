package com.myassistant.actions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.core.content.ContextCompat

fun Context.hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

data class PhoneNumber(val number: String, val type: String)

data class Contact(val id: Long, val name: String, val numbers: List<PhoneNumber>)

class ContactActions(private val context: Context) {

    fun canRead() = context.hasPermission(Manifest.permission.READ_CONTACTS)

    /** Contacts with a phone number whose name or nickname matches, best first. */
    fun search(query: String): List<Contact> {
        val names = mutableMapOf<Long, String>()
        val numbers = mutableMapOf<Long, MutableList<PhoneNumber>>()
        context.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.LABEL),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                val number = c.getString(2) ?: continue
                names[id] = name
                val type = Phone.getTypeLabel(context.resources, c.getInt(3), c.getString(4)).toString()
                val list = numbers.getOrPut(id) { mutableListOf() }
                if (list.none { sameNumber(it.number, number) }) list.add(PhoneNumber(number, type))
            }
        }
        val nicknames = nicknames()
        return names.map { (id, name) ->
            val score = (listOf(name) + nicknames[id].orEmpty()).maxOf { ContactMatcher.score(query, it) }
            Contact(id, name, numbers[id].orEmpty()) to score
        }
            .filter { it.second >= 0.75 }
            .sortedByDescending { it.second }
            .take(6)
            .map { it.first }
    }

    private fun nicknames(): Map<Long, List<String>> {
        val result = mutableMapOf<Long, MutableList<String>>()
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data.CONTACT_ID, Nickname.NAME),
            "${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf(Nickname.CONTENT_ITEM_TYPE),
            null
        )?.use { c ->
            while (c.moveToNext()) {
                val nickname = c.getString(1) ?: continue
                result.getOrPut(c.getLong(0)) { mutableListOf() }.add(nickname)
            }
        }
        return result
    }

    /** Saved name for a number, or null if it is not in contacts. */
    fun nameFor(number: String): String? {
        if (!canRead()) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return context.contentResolver
            .query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }

    data class DataRow(val dataId: Long, val jid: String)

    /** The rows WhatsApp adds to a synced contact; one per WhatsApp number. */
    fun whatsAppRows(contactId: Long, mimeType: String): List<DataRow> {
        val rows = mutableListOf<DataRow>()
        context.contentResolver.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID, ContactsContract.Data.DATA1),
            "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?",
            arrayOf(contactId.toString(), mimeType),
            null
        )?.use { c ->
            while (c.moveToNext()) rows.add(DataRow(c.getLong(0), c.getString(1).orEmpty()))
        }
        return rows.distinctBy { it.jid }
    }

    companion object {
        fun sameNumber(a: String, b: String): Boolean {
            val x = a.filter { it.isDigit() }.takeLast(10)
            val y = b.filter { it.isDigit() }.takeLast(10)
            return x.isNotEmpty() && x == y
        }
    }
}
