package com.threadmind.app.data

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.Organization
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import java.util.concurrent.ConcurrentHashMap

data class ContactCard(
    val uri: Uri,
    val name: String,
    val rawContactId: Long,
    val accountName: String?,
    val isGoogle: Boolean,
    val noteRowId: Long?,
    val note: String,
    val hasCompany: Boolean,
    val hasBirthday: Boolean,
)

class ContactsRepo(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val names = ConcurrentHashMap<String, String>()

    fun canRead() = context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    fun canWrite() = context.checkSelfPermission(Manifest.permission.WRITE_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun clearCache() = names.clear()

    fun nameFor(address: String): String? {
        if (address.isBlank() || !canRead()) return null
        // "" marks a number already looked up without a match.
        return names.getOrPut(normalizeAddress(address)) { lookup(address)?.second.orEmpty() }.ifEmpty { null }
    }

    private fun lookup(address: String): Pair<Long, String>? = runCatching {
        resolver.query(
            Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address)),
            arrayOf(ContactsContract.PhoneLookup.CONTACT_ID, ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
        )?.use { c -> if (c.moveToFirst() && !c.isNull(1)) c.getLong(0) to c.getString(1) else null }
    }.getOrNull()

    fun card(address: String): ContactCard? {
        val (contactId, name) = lookup(address) ?: return null
        return card(contactId, name)
    }

    fun cardFromPicker(uri: Uri): ContactCard? {
        val (id, name) = resolver.query(uri, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getLong(0) to c.getString(1).orEmpty() else null } ?: return null
        return card(id, name)
    }

    private fun card(contactId: Long, name: String): ContactCard? {
        data class Raw(val id: Long, val type: String?, val account: String?)
        val raws = resolver.query(
            RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.ACCOUNT_TYPE, RawContacts.ACCOUNT_NAME),
            "${RawContacts.CONTACT_ID} = ? AND ${RawContacts.DELETED} = 0", arrayOf("$contactId"), null,
        )?.use { c -> buildList { while (c.moveToNext()) add(Raw(c.getLong(0), c.getString(1), c.getString(2))) } }.orEmpty()
        // Prefer the copy that syncs to Google Contacts.
        val raw = raws.firstOrNull { it.type == "com.google" } ?: raws.firstOrNull() ?: return null
        var noteId: Long? = null
        var note = ""
        var company = false
        var birthday = false
        resolver.query(
            Data.CONTENT_URI, arrayOf(Data._ID, Data.MIMETYPE, Data.DATA1, Data.DATA2, Data.RAW_CONTACT_ID),
            "${Data.CONTACT_ID} = ?", arrayOf("$contactId"), null,
        )?.use { c ->
            while (c.moveToNext()) when (c.getString(1)) {
                Note.CONTENT_ITEM_TYPE -> if (c.getLong(4) == raw.id && noteId == null) {
                    noteId = c.getLong(0)
                    note = c.getString(2).orEmpty()
                }
                Organization.CONTENT_ITEM_TYPE -> company = true
                Event.CONTENT_ITEM_TYPE -> if (c.getInt(3) == Event.TYPE_BIRTHDAY) birthday = true
            }
        }
        return ContactCard(
            ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId),
            name, raw.id, raw.account, raw.type == "com.google", noteId, note, company, birthday,
        )
    }

    /** All-or-nothing write. It fails, changing nothing, if the note was edited after the preview was shown. */
    fun save(card: ContactCard, newNote: String, company: String?, birthday: String?) {
        val ops = ArrayList<ContentProviderOperation>()
        fun insert(mime: String) = ContentProviderOperation.newInsert(Data.CONTENT_URI)
            .withValue(Data.RAW_CONTACT_ID, card.rawContactId).withValue(Data.MIMETYPE, mime)
        if (card.noteRowId != null) {
            val row = ContentUris.withAppendedId(Data.CONTENT_URI, card.noteRowId)
            val current = resolver.query(row, arrayOf(Note.NOTE), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else null }
            check(current == card.note) { "This contact's note changed since the preview. Open the preview again." }
            ops += ContentProviderOperation.newUpdate(row).withValue(Note.NOTE, newNote).withExpectedCount(1).build()
        } else {
            ops += insert(Note.CONTENT_ITEM_TYPE).withValue(Note.NOTE, newNote).build()
        }
        if (!company.isNullOrBlank() && !card.hasCompany) {
            ops += insert(Organization.CONTENT_ITEM_TYPE).withValue(Organization.COMPANY, company.trim())
                .withValue(Organization.TYPE, Organization.TYPE_WORK).build()
        }
        if (!birthday.isNullOrBlank() && !card.hasBirthday) {
            ops += insert(Event.CONTENT_ITEM_TYPE).withValue(Event.START_DATE, birthday.trim())
                .withValue(Event.TYPE, Event.TYPE_BIRTHDAY).build()
        }
        resolver.applyBatch(ContactsContract.AUTHORITY, ops)
    }
}
