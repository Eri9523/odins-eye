package dev.odinseye.app

import android.Manifest
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.CallLog.Calls
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import android.provider.MediaStore.Images.Media
import android.provider.Telephony.Sms
import android.text.format.DateUtils
import android.util.Size
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

/** What the user keeps on the phone. */
val personal = listOf(
    Sense(
        "find_contacts", R.string.sense_contacts, "Contacts whose name or number matches 'query', with their numbers.",
        """{"query":{"type":"string"}}""",
        permissions = listOf(Manifest.permission.READ_CONTACTS),
        request = { phone, arguments -> phone.getString(R.string.ask_contacts, arguments.getString("query")) },
        use = { phone, arguments -> text(contacts(phone, arguments.getString("query"))) },
    ),
    Sense(
        "read_calls", R.string.sense_calls, "The latest calls: who, when, how long, and whether they were missed.",
        """{"count":{"type":"integer","minimum":1,"maximum":50}}""",
        permissions = listOf(Manifest.permission.READ_CALL_LOG),
        request = { phone, _ -> phone.getString(R.string.ask_calls) },
        use = { phone, arguments -> text(calls(phone, count(arguments, 50))) },
    ),
    Sense(
        "read_sms", R.string.sense_sms, "The latest SMS messages, only those that contain 'query' if given.",
        """{"count":{"type":"integer","minimum":1,"maximum":50},"query":{"type":"string"}}""",
        permissions = listOf(Manifest.permission.READ_SMS),
        startLevel = Level.ASK,
        canBeAuto = false, // They carry codes from banks and other accounts.
        request = { phone, _ -> phone.getString(R.string.ask_sms) },
        use = { phone, arguments -> text(messages(phone, count(arguments, 50), arguments.optString("query"))) },
    ),
    Sense(
        "find_media", R.string.sense_find_media,
        "Finds photos and videos, newest first, by 'query' (part of the file name, folder or album) and dates 'from' and " +
            "'to' (2026-12-31). It does not know what a photo shows: narrow it down here, then look with see_gallery.",
        """{"query":{"type":"string"},"kind":{"type":"string","enum":["image","video"]},"from":{"type":"string"},
            "to":{"type":"string"},"count":{"type":"integer","minimum":1,"maximum":50}}""",
        permissions = listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO),
        request = { phone, _ -> phone.getString(R.string.ask_find_media) },
        use = { phone, arguments -> text(media(phone, arguments)) },
    ),
    Sense(
        "see_gallery", R.string.sense_gallery,
        "Shows you the latest photos in the gallery, newest first, or the one in 'link' from find_media.",
        """{"count":{"type":"integer","minimum":1,"maximum":4},"link":{"type":"string"}}""",
        permissions = listOf(Manifest.permission.READ_MEDIA_IMAGES),
        request = { phone, arguments -> phone.getString(R.string.ask_gallery, count(arguments, 4)) },
        use = { phone, arguments ->
            if (arguments.has("link")) thumbnail(phone, arguments.getString("link")) else gallery(phone, count(arguments, 4))
        },
    ),
    Sense(
        "read_clipboard", R.string.sense_clipboard, "The text that the user last copied.",
        startLevel = Level.ASK,
        canBeAuto = false, // It can hold a password.
        request = { phone, _ -> phone.getString(R.string.ask_clipboard) },
        use = { phone, _ -> text(clipboard(phone)) },
    ),
    Sense(
        "list_apps", R.string.sense_apps, "Names of the installed apps. Private apps are left out.",
        request = { phone, _ -> phone.getString(R.string.ask_apps) },
        use = { phone, _ -> text(apps(phone.access)) },
    ),
)

private fun count(arguments: JSONObject, most: Int) = arguments.optInt("count", if (most > 10) 10 else 1).coerceIn(1, most)

private fun <T> Cursor?.rows(count: Int, read: (Cursor) -> T): List<T> = (this ?: error("Android gave no answer")).use {
    generateSequence { if (it.moveToNext()) it else null }.map(read).take(count).toList()
}

private fun date(context: Context, millis: Long) =
    DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)

private fun newest(column: String, count: Int) = Bundle().apply {
    putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(column))
    putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
    putInt(ContentResolver.QUERY_ARG_LIMIT, count)
}

fun contacts(context: Context, query: String): String {
    val uri = Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(query))
    return context.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER, Phone.CONTACT_ID), null, null, null)
        .rows(20) { "${it.getString(0)} | ${it.getString(1)} | phone:contact/${it.getLong(2)}" }.distinct().joinToString("\n")
        .ifEmpty { return "No contact matches" } + PhoneLink.HINT
}

fun calls(context: Context, count: Int): String {
    val columns = arrayOf(Calls.CACHED_NAME, Calls.NUMBER, Calls.TYPE, Calls.DATE, Calls.DURATION)
    return context.contentResolver.query(Calls.CONTENT_URI, columns, newest(Calls.DATE, count), null).rows(count) {
        val type = when (it.getInt(2)) {
            Calls.INCOMING_TYPE -> "incoming"
            Calls.OUTGOING_TYPE -> "outgoing"
            Calls.MISSED_TYPE -> "missed"
            Calls.REJECTED_TYPE -> "rejected"
            else -> "other"
        }
        "${date(context, it.getLong(3))} | $type | ${it.getString(0).orEmpty()} ${it.getString(1).orEmpty()} | ${it.getInt(4)} s" +
            PhoneLink.number("call", it.getString(1))
    }.joinToString("\n").ifEmpty { return "No calls" } + PhoneLink.HINT
}

fun messages(context: Context, count: Int, query: String): String {
    val columns = arrayOf(Sms.ADDRESS, Sms.DATE, Sms.TYPE, Sms.BODY)
    val matching = "instr(lower(${Sms.BODY}), lower(?)) > 0".takeIf { query.isNotEmpty() }
    val cursor = context.contentResolver.query(
        Sms.CONTENT_URI, columns, matching, matching?.let { arrayOf(query) }, "${Sms.DATE} DESC"
    )
    return cursor.rows(count) {
        val direction = if (it.getInt(2) == Sms.MESSAGE_TYPE_INBOX) "from" else "to"
        "${date(context, it.getLong(1))} | $direction ${it.getString(0)}${PhoneLink.number("sms", it.getString(0))} | ${it.getString(3)}"
    }.joinToString("\n").ifEmpty { return "No messages" } + PhoneLink.HINT
}

private fun gallery(phone: MainActivity, count: Int): JSONArray {
    val columns = arrayOf(Media._ID, Media.DATE_ADDED, Media.BUCKET_DISPLAY_NAME)
    val content = JSONArray()
    phone.contentResolver.query(Media.EXTERNAL_CONTENT_URI, columns, newest(Media.DATE_ADDED, count), null).rows(count) {
        val uri = ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, it.getLong(0))
        val label = "${date(phone, it.getLong(1) * 1000)}, album ${it.getString(2)}, phone:image/${it.getLong(0)}"
        content.put(text(label).getJSONObject(0))
        content.put(Senses.image(phone.attachments.jpeg(uri)).getJSONObject(0))
    }
    return if (content.length() == 0) text("No photos") else content.put(text(PhoneLink.HINT.trim()).getJSONObject(0))
}

private fun thumbnail(phone: MainActivity, link: String): JSONArray {
    val picture = phone.contentResolver.loadThumbnail(PhoneLink.media(link) ?: error("Not a photo or video"), Size(1024, 1024), null)
    val jpeg = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    return Senses.image(jpeg)
}

fun media(context: Context, arguments: JSONObject): String {
    val where = StringBuilder("${FileColumns.MEDIA_TYPE} IN (?, ?)")
    val values = when (arguments.optString("kind")) {
        "image" -> mutableListOf(IMAGE, IMAGE)
        "video" -> mutableListOf(VIDEO, VIDEO)
        else -> mutableListOf(IMAGE, VIDEO)
    }
    val query = arguments.optString("query")
    if (query.isNotEmpty()) {
        where.append(" AND (${FileColumns.DISPLAY_NAME} LIKE ? OR ${FileColumns.RELATIVE_PATH} LIKE ?)")
        repeat(2) { values += "%$query%" }
    }
    // Screenshots and received photos have no date taken.
    fun day(name: String, sign: String, plus: Long) {
        val millis = LocalDate.parse(arguments.optString(name).ifEmpty { return }).plusDays(plus)
            .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        where.append(" AND (${FileColumns.DATE_TAKEN} $sign ? OR (${FileColumns.DATE_TAKEN} IS NULL AND ${FileColumns.DATE_ADDED} $sign ?))")
        values += "$millis"
        values += "${millis / 1000}"
    }
    day("from", ">=", 0)
    day("to", "<", 1)
    val count = count(arguments, 50)
    val options = newest(FileColumns.DATE_ADDED, count).apply {
        putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "$where")
        putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, values.toTypedArray())
    }
    val columns = arrayOf(
        FileColumns._ID, FileColumns.MEDIA_TYPE, FileColumns.DISPLAY_NAME, FileColumns.RELATIVE_PATH, FileColumns.DATE_TAKEN,
        FileColumns.DATE_ADDED, FileColumns.DURATION,
    )
    return context.contentResolver.query(MediaStore.Files.getContentUri("external"), columns, options, null).rows(count) {
        val kind = if (it.getString(1) == VIDEO) "video" else "image"
        val taken = if (it.isNull(4)) it.getLong(5) * 1000 else it.getLong(4)
        val length = if (kind == "video") " | ${it.getLong(6) / 1000} s" else ""
        "${it.getString(2)} | ${it.getString(3)} | ${date(context, taken)}$length | phone:$kind/${it.getLong(0)}"
    }.joinToString("\n").ifEmpty { return "Nothing matches" } + PhoneLink.HINT
}

private val IMAGE = "${FileColumns.MEDIA_TYPE_IMAGE}"
private val VIDEO = "${FileColumns.MEDIA_TYPE_VIDEO}"

private fun apps(access: Access) = access.apps().filterValues { !access.isPrivate(it) }
    .map { (name, app) -> "$name | phone:app/$app" }.joinToString("\n") + PhoneLink.HINT

private fun clipboard(phone: MainActivity): String {
    phone.requireFront() // Android hides it from apps in the background.
    val clip = phone.getSystemService(ClipboardManager::class.java).primaryClip ?: return "Nothing is copied"
    if (clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) error("It is marked as secret")
    return clip.getItemAt(0).coerceToText(phone).toString()
}
