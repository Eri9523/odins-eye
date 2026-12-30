package dev.odinseye.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.BatteryManager
import android.os.CancellationSignal
import android.provider.CalendarContract.Instances
import android.provider.Settings
import android.text.format.DateUtils
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.json.JSONArray
import org.json.JSONObject

/** Something the model can use on this phone. To add one, add it to a list in [Senses.all]. */
class Sense(
    val name: String,
    val title: Int,
    val description: String,
    val parameters: String = "{}",
    val permissions: List<String> = emptyList(),
    /** Android settings page where the user turns on the service it needs. */
    val settings: Intent? = null,
    val isServiceOn: () -> Boolean = { true },
    /** The level until the user sets one. */
    val startLevel: Level = Level.ALLOW,
    /** Whether auto mode stops asking. The user can still choose [Level.ALLOW]. */
    val canBeAuto: Boolean = true,
    /** An approved request is not asked again in the same chat. */
    val oncePerChat: Boolean = false,
    /** What the user is asked to approve, or null if this call changes nothing. */
    val request: (MainActivity, JSONObject) -> String?,
    val use: (MainActivity, JSONObject) -> JSONArray,
) {
    fun isReady(context: Context) = isServiceOn() &&
        permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun toTool(): JSONObject = JSONObject().put("name", name).put("description", description).put(
        "inputSchema", JSONObject().put("type", "object").put("properties", JSONObject(parameters))
    )
}

fun text(value: String): JSONArray = JSONArray().put(JSONObject().put("type", "text").put("text", value))

object Senses {
    const val SEE_SCREEN = "see_screen"
    private val basic = listOf(
        Sense(
            "phone_status", R.string.sense_status,
            "Battery level, charging state, the date, time and time zone of the phone, and the version of Odin's Eye.",
            request = { phone, _ -> phone.getString(R.string.ask_status) },
            use = { phone, _ -> text(status(phone)) },
        ),
        Sense(
            "get_location", R.string.sense_location,
            "Where the phone is now: coordinates, accuracy in metres and nearest address.",
            permissions = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            request = { phone, _ -> phone.getString(R.string.ask_location) },
            use = { phone, _ -> text(location(phone)) },
        ),
        Sense(
            "take_photo", R.string.sense_camera,
            "Opens the camera so that the user takes a photo for you. Say in 'reason' what to point at.",
            """{"reason":{"type":"string","description":"Short request to the user, in their language"}}""",
            request = { phone, arguments -> phone.getString(R.string.ask_photo, arguments.optString("reason")) },
            use = { phone, _ -> phone.attachments.photoForModel() },
        ),
        Sense(
            "listen", R.string.sense_microphone,
            "Listens through the microphone until there is silence and returns what was said, as text.",
            permissions = listOf(Manifest.permission.RECORD_AUDIO),
            request = { phone, _ -> phone.getString(R.string.ask_listen) },
            use = { phone, _ -> text(phone.listen() ?: error("Nothing was understood")) },
        ),
        Sense(
            "read_notifications", R.string.sense_notifications,
            "The notifications now shown on the phone. Private apps are left out.",
            settings = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(BuildConfig.APPLICATION_ID, NotificationService::class.java.name).flattenToString(),
            ),
            isServiceOn = { NotificationService.instance != null },
            startLevel = Level.ASK,
            canBeAuto = false, // They can carry codes and private messages.
            request = { phone, _ -> phone.getString(R.string.ask_notifications) },
            use = { _, _ -> text(NotificationService.instance?.read() ?: error("Notification access is off")) },
        ),
        Sense(
            "read_calendar", R.string.sense_calendar,
            "Calendar events from now until 'days' days ahead (1 to 31).",
            """{"days":{"type":"integer","minimum":1,"maximum":31}}""",
            permissions = listOf(Manifest.permission.READ_CALENDAR),
            request = { phone, arguments -> phone.getString(R.string.ask_calendar, days(arguments)) },
            use = { phone, arguments -> text(calendar(phone, days(arguments))) },
        ),
        Sense(
            "read_screen", R.string.sense_screen,
            "The visible elements of the app in front, one per line, each with an [id] for screen_action. " +
                "Private apps cannot be read. Odin's Eye itself and system settings can only be opened, read and scrolled.",
            settings = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            isServiceOn = { ScreenService.instance != null },
            request = { phone, _ -> phone.getString(R.string.ask_screen) },
            use = { _, _ -> text(screen().read()) },
        ),
        Sense(
            SEE_SCREEN, R.string.sense_see_screen,
            "A picture of the app in front, for what read_screen does not show. The same apps are left out. If the user called you as " +
                "the phone's assistant, it is the app that they were in: use it when they ask about what is on the screen.",
            settings = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            isServiceOn = { ScreenService.instance != null },
            request = { phone, _ -> phone.getString(R.string.ask_see_screen) },
            use = { _, _ -> image(screen().see()) },
        ),
        Sense(
            "screen_action", R.string.sense_hands,
            "Acts on the app in front: open an app by name; tap, long_press or type on an [id] from the last read_screen; " +
                "enter, to submit the field with that [id]; scroll; go back or home. When there is no useful [id], use x and " +
                "y in pixels of the last see_screen with tap, long_press, or swipe (to x2, y2). The user approves each app " +
                "once per chat. Look at the screen again after each action. Before sending, buying or deleting, ask the user.",
            """{"action":{"type":"string","enum":["open","tap","long_press","type","enter","swipe","scroll_down","scroll_up","back","home"]},
                "app":{"type":"string"},"id":{"type":"integer"},"text":{"type":"string"},
                "x":{"type":"integer"},"y":{"type":"integer"},"x2":{"type":"integer"},"y2":{"type":"integer"}}""",
            settings = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            isServiceOn = { ScreenService.instance != null },
            startLevel = Level.ASK,
            oncePerChat = true,
            request = { _, arguments -> screen().describe(arguments) },
            use = { _, arguments -> text(screen().act(arguments)) },
        ),
    )

    val all = basic + surroundings + personal + actions + scheduling + reach

    /** Also those that Android does not allow yet: using one asks the user, instead of failing unseen. */
    fun available(context: Context): List<Sense> {
        val access = Access(context)
        return all.filter { access.level(it) != Level.OFF }
    }

    private fun screen() = ScreenService.instance ?: error("Screen access is off")

    private fun days(arguments: JSONObject) = arguments.optInt("days", 1).coerceIn(1, 31)

    private fun status(context: Context): String {
        val battery = context.getSystemService(BatteryManager::class.java)
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val now = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd HH:mm VV"))
        return "Battery: $level%, ${if (battery.isCharging) "charging" else "not charging"}\nNow: $now\nInstalled: ${versions(context)}"
    }

    /** Of each environment on the phone. */
    private fun versions(context: Context) = context.packageManager.run {
        getInstalledPackages(0).filter { it.packageName.startsWith("dev.odinseye.app") }
            .joinToString { "${it.applicationInfo?.loadLabel(this)} ${it.versionName}" }
    }

    @SuppressLint("MissingPermission") // Only called when the sense is ready.
    private fun location(context: Context): String {
        val place = place(context) ?: error("No location. It may be turned off on the phone")
        return "Latitude ${place.latitude}, longitude ${place.longitude}, accuracy ${place.accuracy.toInt()} m\n" +
            "Near: ${address(context, place) ?: "unknown address"}\n" +
            "phone:place/${place.latitude},${place.longitude}" + PhoneLink.HINT
    }

    @SuppressLint("MissingPermission")
    private fun place(context: Context): Location? {
        val manager = context.getSystemService(LocationManager::class.java)
        val found = CompletableFuture<Location?>()
        val cancel = CancellationSignal()
        manager.getCurrentLocation(LocationManager.FUSED_PROVIDER, cancel, Runnable::run) { found.complete(it) }
        return try {
            found.get(30, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            cancel.cancel()
            null
        }
    }

    /** To know the weather: a recent one is enough. Null if the user has the location off. */
    @SuppressLint("MissingPermission")
    fun roughPlace(context: Context, access: Access): Location? {
        val sense = all.first { it.name == "get_location" }
        if (access.level(sense) == Level.OFF || !sense.isReady(context)) return null
        val last = context.getSystemService(LocationManager::class.java).getLastKnownLocation(LocationManager.FUSED_PROVIDER)
        return last?.takeIf { it.elapsedRealtimeAgeMillis < DateUtils.HOUR_IN_MILLIS } ?: place(context)
    }

    private fun address(context: Context, place: Location): String? {
        if (!Geocoder.isPresent()) return null
        val found = CompletableFuture<String?>()
        Geocoder(context).getFromLocation(place.latitude, place.longitude, 1, object : Geocoder.GeocodeListener {
            override fun onGeocode(addresses: List<android.location.Address>) {
                found.complete(addresses.firstOrNull()?.getAddressLine(0))
            }

            override fun onError(message: String?) {
                found.complete(null)
            }
        })
        return try { found.get(5, TimeUnit.SECONDS) } catch (_: TimeoutException) { null }
    }

    private fun calendar(context: Context, days: Int): String {
        val now = System.currentTimeMillis()
        val columns = arrayOf(
            Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.EVENT_LOCATION,
            Instances.EVENT_ID,
        )
        val events = Instances.query(context.contentResolver, columns, now, now + days * DateUtils.DAY_IN_MILLIS)
            ?: error("The calendar cannot be read")
        return events.use {
            generateSequence { if (it.moveToNext()) it else null }.map { event ->
                val allDay = event.getInt(3) == 1
                val flags = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or
                    if (allDay) DateUtils.FORMAT_UTC else DateUtils.FORMAT_SHOW_TIME
                val time = DateUtils.formatDateRange(context, event.getLong(1), event.getLong(2), flags)
                "$time | ${event.getString(0) ?: "(no title)"} | ${event.getString(4).orEmpty()} | " +
                    "phone:event/${event.getLong(5)}"
            }.take(100).joinToString("\n").ifEmpty { return "No events" } + PhoneLink.HINT
        }
    }

    fun image(jpeg: ByteArray): JSONArray = JSONArray().put(
        JSONObject().put("type", "image").put("mimeType", "image/jpeg")
            .put("data", Base64.getEncoder().encodeToString(jpeg))
    )
}
