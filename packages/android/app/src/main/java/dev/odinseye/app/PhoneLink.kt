package dev.odinseye.app

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract.Events
import android.provider.ContactsContract.Contacts
import android.provider.MediaStore
import android.provider.Settings

/** Links such as phone:image/12, which the model writes in its answer. They only show something: the user decides there. */
object PhoneLink {
    const val SCHEME = "phone:"
    const val HINT = "\n\nThe user can tap a phone: link if you write it in the answer as [name](phone:...). Prefer that to a path."
    private val PLACE = Regex("""-?\d{1,3}(\.\d+)?,-?\d{1,3}(\.\d+)?""")
    private val SCREENS = mapOf(
        "wifi" to Settings.ACTION_WIFI_SETTINGS, "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS,
        "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS, "sound" to Settings.ACTION_SOUND_SETTINGS,
        "display" to Settings.ACTION_DISPLAY_SETTINGS, "battery" to Intent.ACTION_POWER_USAGE_SUMMARY,
        "storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "apps" to Settings.ACTION_APPLICATION_SETTINGS,
        "main" to Settings.ACTION_SETTINGS,
    )
    val screens = SCREENS.keys.joinToString { "phone:settings/$it" }

    fun media(link: String): Uri? {
        val id = link.substringAfter('/').toLongOrNull() ?: return null
        return when (link.substringBefore('/')) {
            "${SCHEME}image" -> ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            "${SCHEME}video" -> ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
            else -> null
        }
    }

    /** Null if the link is not valid. */
    fun intent(context: Context, link: String): Intent? {
        val kind = link.removePrefix(SCHEME).substringBefore('/')
        val value = link.substringAfter('/', "")
        val id = value.toLongOrNull()
        return when (kind) {
            "image", "video" -> media(link)?.let {
                Intent(Intent.ACTION_VIEW).setDataAndType(it, context.contentResolver.getType(it) ?: "$kind/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            "contact" -> id?.let { Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(Contacts.CONTENT_URI, it)) }
            "event" -> id?.let { Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(Events.CONTENT_URI, it)) }
            "app" -> context.packageManager.getLaunchIntentForPackage(value)
            "place" -> value.takeIf(PLACE::matches)?.let { Intent(Intent.ACTION_VIEW, Uri.parse("geo:$it?q=$it")) }
            // The dialler and the conversation open; nothing is called or sent.
            "call" -> value.takeIf(NUMBER::matches)?.let { Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", it, null)) }
            "sms" -> value.takeIf(NUMBER::matches)?.let { Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", it, null)) }
            "tasks" -> Intent(context, MainActivity::class.java).putExtra(Notices.TASKS, true)
            "settings" -> SCREENS[value]?.let(::Intent)
            else -> null
        }
    }

    /** For numbers as Android stores them. Empty for senders with a name, such as banks. */
    fun number(kind: String, stored: String?): String {
        val number = stored.orEmpty().filterNot { it in " -.()" }
        return if (NUMBER.matches(number)) " | $SCHEME$kind/$number" else ""
    }
}
