package dev.odinseye.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.ui.graphics.toArgb
import kotlin.concurrent.thread

/** Keeps the app and its connection awake while a chat is being answered, also with the screen off. */
class Working : Service() {
    private val awake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "odinseye:working")
    }

    @SuppressLint("ForegroundServiceType")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(WORKING_ID, Notices.work(this, shown, isAway), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (_: IllegalStateException) {
            // Android did not allow it: the server finishes the answer anyway.
            stopSelf()
            return START_NOT_STICKY
        }
        awake.acquire(MAX_MILLIS)
        return START_NOT_STICKY
    }

    /** Android gives this kind of service a few hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        if (awake.isHeld) awake.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val WORKING_ID = 1
        private const val MAX_MILLIS = 3_600_000L // As long as the gateway lets an answer take.
        /** Answers in progress. Only the main thread changes it. */
        private var answers = 0
        /** The one that the notification tells about. */
        private var shown: Talk? = null
        private var isAway = false

        fun begin(context: Context) {
            if (answers++ > 0) return
            try {
                context.startService(Intent(context, Working::class.java))
            } catch (_: IllegalStateException) {
                // From the background: the server finishes the answer anyway.
            }
        }

        fun end(context: Context) {
            if (--answers > 0) return
            shown = null
            context.stopService(Intent(context, Working::class.java))
            // If Android did not let the service start, nobody else takes it away.
            context.getSystemService(NotificationManager::class.java).cancel(WORKING_ID)
        }

        /** Tells about the last of the `talks` that has steps, or the last one. `isAway` if the user is in another app. */
        fun show(context: Context, talks: List<Talk>, isAway: Boolean) {
            if (answers == 0 || talks.isEmpty()) return
            shown = talks.lastOrNull { it.steps != null } ?: talks.last()
            this.isAway = isAway
            context.getSystemService(NotificationManager::class.java).notify(WORKING_ID, Notices.work(context, shown, isAway))
        }

        /** The user stopped it in the notification, maybe after closing the app's screen. */
        fun stop(context: Context, id: String) {
            val talk = shown?.takeIf { it.id == id && !it.isStopping } ?: return
            talk.isStopping = true
            show(context, listOf(talk), isAway)
            thread {
                runCatching { Gateway(context).stop(talk.turn) }.onFailure {
                    context.mainExecutor.execute {
                        talk.isStopping = false
                        show(context, listOf(talk), isAway)
                    }
                }
            }
        }
    }
}

/** Notifications that the app shows. Android hides what the model wrote on a locked phone, and unlocks it before any action. */
object Notices {
    const val WORKING = "working"
    private const val ANSWERS = "answers"
    const val CHAT = "chat"
    const val DRAFT = "draft"
    private const val APPROVAL_ID = 1
    private const val STEP = 100 // The length of a step in the progress bar.
    private const val MAX_ANSWER = 1000
    private const val SENT_MILLIS = 4000L
    private const val MAX_ACTIONS = 3 // Android shows no more.
    private const val UPDATES = "updates"
    const val UPDATE = "update"
    const val TASKS = "tasks"
    private const val RESULT = "result"
    private const val NO_RESULT = "no_result"

    fun build(context: Context, channel: String, title: String, chat: Chat?, draft: String? = null): Notification.Builder {
        val manager = context.getSystemService(NotificationManager::class.java)
        val importance = if (channel == WORKING) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_HIGH
        val name = context.getString(when (channel) {
            WORKING -> R.string.working
            TASKS -> R.string.tasks
            UPDATES -> R.string.update_ready
            else -> R.string.channel_answers
        })
        manager.createNotificationChannel(NotificationChannel(channel, name, importance))
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        chat?.let { intent.putExtra(CHAT, it.id).putExtra("title", it.title).putExtra(DRAFT, draft) }
        val open = PendingIntent.getActivity(
            context, chat?.id?.toInt() ?: 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, channel).setSmallIcon(R.drawable.widget_tree).setContentTitle(title)
            .setContentIntent(open).setAutoCancel(true)
    }

    /** The answer in progress. With steps and out of the app, Android may also show it next to the clock. */
    fun work(context: Context, talk: Talk?, isAway: Boolean): Notification {
        val steps = talk?.steps
        val title = when {
            talk?.isStopping == true -> context.getString(R.string.stopping)
            steps != null -> steps.now
            else -> context.getString(doingLabel(talk?.doing) ?: R.string.working)
        }
        fun plain(title: String) = build(context, WORKING, title, talk?.chat).setContentText(talk?.question).setOngoing(true)
            .setAutoCancel(false).setOnlyAlertOnce(true).apply {
                if (steps == null) return@apply
                val color = Colors.ice.toArgb()
                setStyle(Notification.ProgressStyle().setProgress(steps.current * STEP)
                    .setProgressSegments(steps.names.map { Notification.ProgressStyle.Segment(STEP).setColor(color) }))
                setSubText(steps.count)
            }
        val notice = plain(title).setPublicVersion(plain(context.getString(R.string.working)).build())
            .setVisibility(Notification.VISIBILITY_PRIVATE)
        if (steps != null && isAway) {
            notice.setShortCriticalText(steps.count)
            // The first Android 16 only takes colorized ones there, and the later ones only those that are not.
            if (Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1) notice.setRequestPromotedOngoing(true)
            else notice.setColorized(true)
        }
        if (talk != null && !talk.isStopping) {
            val stop = NoticeAction.pending(context, NoticeAction.intent(context, NoticeAction.STOP, talk.id), PendingIntent.FLAG_IMMUTABLE)
            notice.addAction(Notification.Action.Builder(null, context.getString(R.string.stop), stop).build())
        }
        return notice.build()
    }

    /** Does nothing if the user did not allow notifications. With an `answer`, the user can reply or choose there. */
    fun tell(context: Context, title: String, talk: Talk, answer: Reply? = null) {
        fun plain() = build(context, ANSWERS, title, talk.chat).setContentText(talk.question)
        val notice = plain()
        val chat = talk.chat
        if (answer != null && answer.told.isNotBlank() && chat != null) {
            val asked = answer.choice?.let(::numbered)
            // The question goes first, because Android hides the end of a long text.
            val told = if (asked == null) answer.told else "$asked\n\n${spoken(answer.text)}".trim()
            val shown = if (told.length > MAX_ANSWER) told.take(MAX_ANSWER) + "…" else told
            notice.setPublicVersion(plain().build()).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentText(shown).setStyle(Notification.BigTextStyle().bigText(shown))
            fun intent(action: String) = NoticeAction.intent(context, action, talk.id).putExtra(CHAT, chat.id).putExtra("title", chat.title)
            val options = if (asked == null) emptyList() else answer.choice.options.take(MAX_ACTIONS)
            options.forEachIndexed { i, option ->
                val choose = NoticeAction.pending(
                    context, intent("${NoticeAction.CHOOSE}$i").putExtra(NoticeAction.TEXT, option.title), PendingIntent.FLAG_IMMUTABLE,
                )
                notice.addAction(Notification.Action.Builder(null, "${i + 1}. ${option.title}", choose).setAuthenticationRequired(true).build())
            }
            val reply = intent(NoticeAction.REPLY)
            val label = context.getString(R.string.reply)
            if (options.size < MAX_ACTIONS) notice.addAction(
                Notification.Action.Builder(null, label, NoticeAction.pending(context, reply, PendingIntent.FLAG_MUTABLE))
                    .addRemoteInput(RemoteInput.Builder(NoticeAction.TEXT).setLabel(label).build())
                    .setAuthenticationRequired(true).build()
            )
        }
        manager(context).notify(talk.id, 0, notice.build())
    }

    /** Asks for an approval. It can only be given here if the notification shows all of it. */
    fun ask(context: Context, talk: Talk, approval: Approval) {
        val title = context.getString(R.string.needs_you)
        fun plain() = build(context, ANSWERS, title, talk.chat).setContentText(talk.question)
        val notice = plain().setPublicVersion(plain().build()).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentText(approval.request).setStyle(Notification.BigTextStyle().bigText(approval.request))
        fun add(label: Int, action: String) = notice.addAction(
            Notification.Action.Builder(
                null, context.getString(label),
                NoticeAction.pending(context, NoticeAction.intent(context, action, approval.id), PendingIntent.FLAG_IMMUTABLE),
            ).setAuthenticationRequired(action == NoticeAction.ALLOW).build()
        )
        add(R.string.deny, NoticeAction.DENY)
        if (fitsInNotice(approval.request)) add(R.string.allow, NoticeAction.ALLOW)
        Approval.inNotice = approval
        manager(context).notify(talk.id, APPROVAL_ID, notice.build())
    }

    fun endAsking(context: Context, talk: Talk) {
        Approval.inNotice = null
        manager(context).cancel(talk.id, APPROVAL_ID)
    }

    /** Ends the spinner of a reply. What could not be sent waits in the chat, where the user can send it. */
    fun replied(context: Context, tag: String, chat: Chat, text: String, isSent: Boolean) {
        val title = context.getString(if (isSent) R.string.reply_sent else R.string.reply_unsent)
        fun plain() = build(context, ANSWERS, title, chat, text.takeIf { !isSent })
        val notice = plain().setPublicVersion(plain().build()).setVisibility(Notification.VISIBILITY_PRIVATE).setContentText(text)
        if (isSent) notice.setOnlyAlertOnce(true).setTimeoutAfter(SENT_MILLIS)
        manager(context).notify(tag, 0, notice.build())
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    /** Opens the app to ask whether to install that version. */
    fun tellUpdate(context: Context, version: Int, news: String) {
        val text = news.ifEmpty { context.getString(R.string.update_version, version) }
        val open = PendingIntent.getActivity(
            context, UPDATE.hashCode(), Intent(context, MainActivity::class.java).putExtra(UPDATE, version).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notice = build(context, UPDATES, context.getString(R.string.update_ready), null).setContentText(text).setContentIntent(open)
            .setStyle(Notification.BigTextStyle().bigText(text)).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.update), open).build())
        manager(context).notify(UPDATE, 0, notice.build())
    }

    /** The result of a task. Android hides the text on the lock screen if the user hides sensitive content there. */
    fun tell(context: Context, task: Task) {
        val hasFailed = task.notice.isNullOrEmpty() && task.result == "failed"
        val title = if (hasFailed) context.getString(R.string.task_failed, task.name) else task.name
        val text = when {
            !hasFailed -> task.notice ?: context.getString(R.string.task_nothing)
            task.isOn -> context.getString(R.string.task_again, task.schedule(context))
            else -> context.getString(R.string.task_failed_once)
        }
        val chat = if (hasFailed || task.notice == null) null else task.chat?.let { Chat(it, task.name, task.told) }
        fun notice() = build(context, TASKS, title, chat).apply {
            if (chat == null) setContentIntent(PendingIntent.getActivity(
                context, TASKS.hashCode(), Intent(context, MainActivity::class.java).putExtra(TASKS, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
            ))
        }
        val hidden = notice().setContentTitle(task.name).setContentText(context.getString(R.string.task_hidden)).build()
        val shown = notice().setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setWhen(task.told)
            .setShowWhen(true).setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(hidden).build()
        context.getSystemService(NotificationManager::class.java).notify(if (chat == null) NO_RESULT else RESULT, (chat?.id ?: task.id ?: 0).toInt(), shown)
    }

    /** The user has opened the chat of a task. */
    fun clear(context: Context, chat: Long) =
        context.getSystemService(NotificationManager::class.java).cancel(RESULT, chat.toInt())

    /** Those of tasks stay until their chat is opened, and Android keeps the one of the running service. */
    fun clear(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.notification.channelId != TASKS }.forEach { manager.cancel(it.tag, it.id) }
    }
}
