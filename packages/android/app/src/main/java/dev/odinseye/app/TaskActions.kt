package dev.odinseye.app

/** What the user does with the scheduled tasks. */
class TaskActions(private val screen: MainActivity) {
    private val ui = screen.ui
    private val gateway get() = screen.gateway

    fun open() {
        ui.isInSettings = false
        ui.task = null
        ui.isInTasks = true
        load()
    }

    fun close() {
        ui.isInTasks = false
        ui.task = null
    }

    fun edit(task: Task) {
        ui.taskStatus = null
        ui.task = task
    }

    fun load() = withTasks({}) {}

    fun save(task: Task, tryNow: Boolean = false) {
        val what = task.what.trim()
        val missing = when {
            what.isEmpty() -> R.string.task_needs_what
            task.repeat == Repeat.DAYS && task.days.isEmpty() -> R.string.task_needs_day
            else -> null
        }
        if (missing != null) {
            ui.taskStatus = screen.getString(missing)
            return
        }
        val complete = task.copy(what = what, name = task.name.trim().ifEmpty { short(what, 40) })
        withTasks({
            val saved = gateway.save(complete)
            if (tryNow) gateway.tryNow(saved.id!!)
        }) {
            ui.task = null
            if (tryNow) ui.taskStatus = screen.getString(R.string.task_trying)
        }
    }

    fun delete(task: Task) = withTasks({ gateway.deleteTask(task.id!!) }) {
        task.chat?.let { Notices.clear(screen, it) }
        ui.task = null
    }

    fun openResults(task: Task) {
        val chat = task.chat ?: return
        close()
        screen.conversations.open(Chat(chat, task.name, 0), isNew = true)
    }

    /** Does the work and loads the tasks again, also if it fails. */
    private fun withTasks(work: () -> Unit, onDone: () -> Unit) {
        if (!gateway.isPaired) {
            ui.isPairing = true
            return
        }
        if (!Tailscale.isOn()) {
            ui.afterTailscale = { withTasks(work, onDone) }
            return
        }
        ui.taskStatus = null
        screen.inBackground({ runCatching(work) to runCatching { TaskAlarm.sync(screen, gateway) } }) { both ->
            val (result, tasks) = both.getOrThrow()
            show(tasks.getOrNull())
            val error = result.exceptionOrNull() ?: tasks.exceptionOrNull()
            if (error is NotPairedException) ui.isPairing = true
            if (result.isSuccess) onDone()
            if (error != null) ui.taskStatus = screen.message(error)
        }
    }

    fun show(tasks: List<Task>?) {
        ui.tasks = tasks
        for (task in tasks.orEmpty()) {
            if (task.chat == null || task.notice.isNullOrEmpty()) continue
            if (task.told > screen.conversations.readAt(task.chat) && ui.talks.none { it.chat?.id == task.chat }) ui.unread[task.chat] = null
        }
    }
}
