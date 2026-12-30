@file:SuppressLint("MissingPermission") // A sense only runs when its permissions are granted.

package dev.odinseye.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.AlarmClock
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.telephony.SmsManager
import android.view.KeyEvent
import java.time.LocalDateTime
import java.time.ZoneId
import org.json.JSONObject

/** What the phone can do for the user. Whatever reaches other people or leaves the phone starts at [Level.ASK]. */
val actions = listOf(
    Sense(
        "control_phone", R.string.sense_controls,
        "Turns the flashlight on or off, sets the media volume ('percent'), controls the music that is playing, or vibrates. " +
            "To show a settings screen instead, answer with a link such as [Wi-Fi](phone:settings/wifi): ${PhoneLink.screens}.",
        """{"action":{"type":"string","enum":["torch_on","torch_off","volume","play_pause","next","previous","vibrate"]},
            "percent":{"type":"integer","minimum":0,"maximum":100}}""",
        request = { phone, arguments -> phone.getString(R.string.ask_controls, control(arguments)) },
        use = { phone, arguments -> text(control(phone, arguments)) },
    ),
    Sense(
        "set_alarm", R.string.sense_alarms,
        "Sets an alarm at 'hour' and 'minute' (24 h), or a timer of 'seconds'. 'label' is optional.",
        """{"hour":{"type":"integer","minimum":0,"maximum":23},"minute":{"type":"integer","minimum":0,"maximum":59},
            "seconds":{"type":"integer","minimum":1,"maximum":86400},"label":{"type":"string"}}""",
        request = { phone, arguments ->
            if (arguments.has("seconds")) phone.getString(R.string.ask_timer, arguments.getInt("seconds"))
            else phone.getString(R.string.ask_alarm, arguments.getInt("hour"), arguments.optInt("minute"))
        },
        use = { phone, arguments ->
            phone.start(alarm(arguments))
            text("Done")
        },
    ),
    Sense(
        "add_event", R.string.sense_add_event,
        "Adds an event to the calendar. 'start' and 'end' are local times such as 2027-01-31T18:30.",
        """{"title":{"type":"string"},"start":{"type":"string"},"end":{"type":"string"},"place":{"type":"string"}}""",
        permissions = listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
        startLevel = Level.ASK,
        request = { phone, arguments ->
            phone.getString(
                R.string.ask_add_event, arguments.getString("title"), arguments.getString("start").replace('T', ' '),
                arguments.getString("end").replace('T', ' '), arguments.optString("place"),
            )
        },
        use = { phone, arguments -> text(addEvent(phone, arguments)) },
    ),
    Sense(
        "open_link", R.string.sense_links, "Opens a web address, or a place on the map (geo:0,0?q=...), on the phone.",
        """{"address":{"type":"string"}}""",
        startLevel = Level.ASK,
        request = { phone, arguments -> phone.getString(R.string.ask_link, link(arguments).toString()) },
        use = { phone, arguments ->
            phone.start(Intent(Intent.ACTION_VIEW, link(arguments)))
            text("Opened")
        },
    ),
    Sense(
        "call", R.string.sense_call, "Starts a phone call to 'number'.", """{"number":{"type":"string"}}""",
        permissions = listOf(Manifest.permission.CALL_PHONE),
        startLevel = Level.ASK,
        canBeAuto = false,
        request = { phone, arguments -> phone.getString(R.string.ask_call, number(arguments)) },
        use = { phone, arguments ->
            phone.start(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number(arguments), null)))
            text("Calling")
        },
    ),
    Sense(
        "send_sms", R.string.sense_send_sms, "Sends the SMS 'message' to 'number'.",
        """{"number":{"type":"string"},"message":{"type":"string"}}""",
        permissions = listOf(Manifest.permission.SEND_SMS),
        startLevel = Level.ASK,
        canBeAuto = false,
        request = { phone, arguments ->
            phone.getString(R.string.ask_send_sms, number(arguments), arguments.getString("message"))
        },
        use = { phone, arguments ->
            val manager = phone.getSystemService(SmsManager::class.java)
            val parts = manager.divideMessage(arguments.getString("message"))
            manager.sendMultipartTextMessage(number(arguments), null, parts, null, null)
            text("Handed to Android for sending. Delivery is not confirmed")
        },
    ),
)

val NUMBER = Regex("""\+?[0-9]{3,15}""")

/** No codes with * or #: some change the phone line. */
fun number(arguments: JSONObject): String {
    val number = arguments.getString("number").filterNot { it in " -.()" }
    return if (NUMBER.matches(number)) number else error("This is not a phone number")
}

private fun link(arguments: JSONObject): Uri {
    val address = Uri.parse(arguments.getString("address"))
    return if (address.scheme in listOf("https", "http", "geo")) address else error("Only web and geo addresses open")
}

private fun control(arguments: JSONObject): String {
    val action = arguments.getString("action")
    return if (action == "volume") "$action ${arguments.getInt("percent")}%" else action.replace('_', ' ')
}

private fun control(phone: MainActivity, arguments: JSONObject): String {
    val audio = phone.getSystemService(AudioManager::class.java)
    fun press(key: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }
    when (val action = arguments.getString("action")) {
        "torch_on", "torch_off" -> {
            val cameras = phone.getSystemService(CameraManager::class.java)
            val camera = cameras.cameraIdList.first {
                cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            cameras.setTorchMode(camera, action == "torch_on")
        }
        "volume" -> {
            val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val level = arguments.getInt("percent").coerceIn(0, 100) * most / 100
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, AudioManager.FLAG_SHOW_UI)
        }
        "play_pause" -> press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        "next" -> press(KeyEvent.KEYCODE_MEDIA_NEXT)
        "previous" -> press(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        "vibrate" -> phone.getSystemService(Vibrator::class.java)
            .vibrate(VibrationEffect.createOneShot(800, VibrationEffect.DEFAULT_AMPLITUDE))
        else -> error("Unknown action")
    }
    return "Done"
}

private fun alarm(arguments: JSONObject): Intent {
    val intent = if (arguments.has("seconds")) {
        Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, arguments.getInt("seconds"))
    } else {
        Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, arguments.getInt("hour"))
            .putExtra(AlarmClock.EXTRA_MINUTES, arguments.optInt("minute"))
    }
    return intent.putExtra(AlarmClock.EXTRA_MESSAGE, arguments.optString("label")).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
}

private fun addEvent(phone: MainActivity, arguments: JSONObject): String {
    val zone = ZoneId.systemDefault()
    fun millis(name: String) = LocalDateTime.parse(arguments.getString(name)).atZone(zone).toInstant().toEpochMilli()
    if (millis("end") <= millis("start")) error("It ends before it starts")
    val writable = "${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR} AND ${Calendars.VISIBLE} = 1"
    val columns = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME)
    val (calendar, name) = phone.contentResolver
        .query(Calendars.CONTENT_URI, columns, writable, null, "${Calendars.IS_PRIMARY} DESC")
        ?.use { if (it.moveToFirst()) it.getLong(0) to it.getString(1) else null } ?: error("No calendar can be changed")
    val event = ContentValues().apply {
        put(Events.CALENDAR_ID, calendar)
        put(Events.TITLE, arguments.getString("title"))
        put(Events.EVENT_LOCATION, arguments.optString("place"))
        put(Events.DTSTART, millis("start"))
        put(Events.DTEND, millis("end"))
        put(Events.EVENT_TIMEZONE, zone.id)
    }
    phone.contentResolver.insert(Events.CONTENT_URI, event) ?: error("The event was not saved")
    return "Added to the calendar $name"
}
