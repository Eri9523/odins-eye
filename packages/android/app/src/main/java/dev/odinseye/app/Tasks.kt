package dev.odinseye.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.time.DayOfWeek
import java.time.format.TextStyle
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

enum class Repeat(val title: Int) {
    ONCE(R.string.once), HOURLY(R.string.hourly), DAILY(R.string.daily), DAYS(R.string.some_days);

    val id = name.lowercase()
}

/** How a result reaches the user. */
enum class Sends(val title: Int) {
    /** The server only emails what the phone does not collect in some minutes. */
    AUTO(R.string.sends_auto), NOTIFICATION(R.string.sends_notification), EMAIL(R.string.sends_email), BOTH(R.string.sends_both);

    val id = name.lowercase()
}

/** What the server does by itself at a time. */
data class Task(
    /** Null until the server has it. */
    val id: Long? = null,
    val name: String = "",
    val what: String = "",
    val repeat: Repeat = Repeat.DAILY,
    val time: String = "08:00",
    /** 0 is Monday. */
    val days: Set<Int> = emptySet(),
    val tellsAlways: Boolean = true,
    val sends: Sends = Sends.AUTO,
    val isOn: Boolean = true,
    val isRunning: Boolean = false,
    val chat: Long? = null,
    val ran: Long? = null,
    val result: String? = null,
    /** What the notification says. Empty if the task failed, null if there was nothing to tell. */
    val notice: String? = null,
    /** When it last had something to tell. */
    val told: Long = 0,
    /** Only emailed, so there is nothing to notify. */
    val isSilent: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().putOpt("id", id).put("name", name).put("what", what).put("kind", repeat.id)
        .put("time", time).put("days", JSONArray(days.sorted())).put("always", tellsAlways).put("active", isOn)
        .put("sends", sends.id)

    fun schedule(context: Context): String {
        val days = days.sorted().joinToString { dayName(context, it, TextStyle.NARROW) }
        return when (repeat) {
            Repeat.HOURLY -> context.getString(repeat.title)
            Repeat.DAYS -> "$days · $time"
            else -> "${context.getString(repeat.title)} · $time"
        }
    }

    companion object {
        fun from(json: JSONObject): Task {
            fun millis(name: String) = if (json.isNull(name)) null else (json.getDouble(name) * 1000).toLong()
            val days = json.getJSONArray("days")
            return Task(
                json.getLong("id"), json.getString("name"), json.getString("what"),
                Repeat.entries.first { it.id == json.getString("kind") }, json.getString("time"),
                (0 until days.length()).map(days::getInt).toSet(), json.getBoolean("always"),
                Sends.entries.find { it.id == json.optString("sends") } ?: Sends.AUTO, json.getBoolean("active"),
                json.optBoolean("running"), if (json.isNull("chat")) null else json.getLong("chat"), millis("ran"),
                if (json.isNull("result")) null else json.getString("result"),
                if (json.isNull("notice")) null else json.getString("notice"), millis("told") ?: 0,
                json.optBoolean("silent"),
            )
        }

        fun dayName(context: Context, day: Int, style: TextStyle): String =
            DayOfWeek.of(day + 1).getDisplayName(style, context.resources.configuration.locales[0])
    }
}

/** The tasks, and in how many seconds the server may have something new. Also the newest version of this app, or 0, and what it brings. */
class TaskList(val tasks: List<Task>, val check: Long?, val app: Int = 0, val news: String = "")

/** Brings the results of the tasks, and tells when there is a new version of the app. The server cannot reach the phone, so an alarm asks when one should be ready. */
class TaskAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val gateway = Gateway(context)
        if (!gateway.isPaired) return
        val pending = goAsync()
        thread {
            try {
                sync(context, gateway, ALARM_TIMEOUT)
            } catch (_: Exception) { // Nothing may crash the app from the background.
                val wait = intent.getLongExtra(WAIT, FIRST_WAIT)
                schedule(context, wait, (wait * 2).coerceAtMost(LAST_WAIT))
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val WAIT = "wait"
        private const val TOLD = "told"
        private const val TOLD_APP = "told_app"
        private const val MOST_WAIT = 6 * 3600L // For a new version of the app, which may come at any time.
        private const val FIRST_WAIT = 60L
        private const val LAST_WAIT = 3600L
        private const val ALARM_TIMEOUT = 4000 // Android stops a receiver after ten seconds.

        /** Asks the server, shows what is new and sets the next alarm. */
        @Synchronized
        fun sync(context: Context, gateway: Gateway, timeout: Int = Gateway.TIMEOUT): List<Task> {
            val list = gateway.tasks(timeout)
            val preferences = context.getSharedPreferences("tasks", Context.MODE_PRIVATE)
            val told = preferences.getLong(TOLD, 0)
            val new = list.tasks.filter { it.told > told }
            new.filterNot(Task::isSilent).forEach { Notices.tell(context, it) }
            if (new.isNotEmpty()) preferences.edit().putLong(TOLD, new.maxOf(Task::told)).apply()
            if (list.app > maxOf(BuildConfig.VERSION_CODE, preferences.getInt(TOLD_APP, 0))) {
                Notices.tellUpdate(context, list.app, list.news)
                preferences.edit().putInt(TOLD_APP, list.app).apply()
            }
            schedule(context, minOf(list.check ?: MOST_WAIT, MOST_WAIT))
            return list.tasks
        }

        private fun schedule(context: Context, seconds: Long, nextWait: Long = FIRST_WAIT) {
            val intent = Intent(context, TaskAlarm::class.java).putExtra(WAIT, nextWait)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + seconds * 1000,
                PendingIntent.getBroadcast(context, 0, intent, flags),
            )
        }
    }
}

private fun proposed(arguments: JSONObject): Task {
    val time = arguments.optString("time", "08:00")
    require(Regex("""([01]\d|2[0-3]):[0-5]\d""").matches(time)) { "'time' must be like 08:00" }
    val days = arguments.optJSONArray("days")
    val task = Task(
        name = arguments.getString("name").trim(), what = arguments.getString("what").trim(),
        repeat = Repeat.entries.find { it.id == arguments.getString("repeat") } ?: error("Unknown 'repeat'"), time = time,
        days = (0 until (days?.length() ?: 0)).map { days!!.getInt(it) }.toSet(),
        tellsAlways = arguments.optBoolean("always", true),
    )
    require(task.repeat != Repeat.DAYS || task.days.isNotEmpty()) { "Say which 'days'" }
    require(task.days.all { it in 0..6 }) { "'days' go from 0 to 6" }
    return task
}

val scheduling = listOf(
    Sense(
        "add_task", R.string.sense_tasks,
        "Creates a task that the server does by itself at its time, telling the user with a notification. It can only use " +
            "the web, not the phone nor the server. 'what' is the full instruction, in the user's language. 'time' is HH:MM; " +
            "'once' means the next time that it is that hour, within a day, and 'hourly' ignores it. 'days' are only for " +
            "'days', and 0 is Monday. With 'always' false it only tells the user when there is something to tell. The user " +
            "changes and deletes tasks in the app, in Tasks. To remind the user of something on a date, use the calendar.",
        """{"name":{"type":"string","description":"Short title"},"what":{"type":"string"},
            "repeat":{"type":"string","enum":["once","hourly","daily","days"]},"time":{"type":"string"},
            "days":{"type":"array","items":{"type":"integer","minimum":0,"maximum":6}},"always":{"type":"boolean"}}""",
        startLevel = Level.ASK,
        canBeAuto = false, // It goes on working after the chat.
        request = { phone, arguments ->
            val task = proposed(arguments)
            val tells = phone.getString(if (task.tellsAlways) R.string.tell_always else R.string.tell_news)
            phone.getString(R.string.ask_add_task, task.name, task.what, task.schedule(phone), tells)
        },
        use = { phone, arguments ->
            phone.gateway.save(proposed(arguments))
            runCatching { TaskAlarm.sync(phone, phone.gateway) } // The task is already created.
            text("Created. phone:tasks/all shows the tasks" + PhoneLink.HINT)
        },
    ),
)
