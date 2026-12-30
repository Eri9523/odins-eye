package dev.odinseye.app

import android.content.Context
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.util.Base64
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class NotPairedException : IOException("Not paired")
class BusyException : IOException("Busy")
class RefusedException(code: Int) : IOException("HTTP $code")
/** Claude's session on the server has ended. */
class SignedOutException : IOException("Signed out")
/** Another screen of the app follows the answer now. */
class AbandonedException : IOException("Abandoned")
class NoAnswerException : IOException("The provider did not answer")
/** `seconds` until there is quota again, or 0 if unknown. */
class NoQuotaException(val seconds: Long) : IOException("No quota left")

data class Model(val id: String, val name: String, val seesPhotos: Boolean = false)
data class Provider(
    val id: String, val name: String, val models: List<Model>, val efforts: List<String>, val defaultModel: String,
    /** The user added it, and can delete it. */
    val isCustom: Boolean,
    /** Its models cost nothing, and the server adds and removes them as they change. */
    val isFree: Boolean = false,
)
data class Chat(val id: Long, val title: String, val updated: Long)
class Attachment(val name: String, val type: String, val data: ByteArray)
class Message(val role: String, val text: String, val attachment: Attachment?, val senses: List<String>) {
    val isMine get() = role == "user"
}
/** An answer in progress on the server. `chat` is null if it is a new one, and `texts` is what the user wrote. */
class Work(val turn: String, val chat: Long?, val texts: List<String>, val seconds: Long)
/** `app` is the newest version of this app that the server has, or 0. `login` is null if unknown. */
class ServerState(val providers: List<Provider>, val chats: List<Chat>, val app: Int, val login: Login?, val working: List<Work>)
class Reply(val text: String, val chat: Chat, val isStopped: Boolean, val choice: Choice? = null) {
    /** To read it aloud or in a notification. */
    val told get() = listOfNotNull(spoken(text), choice?.told).filter(String::isNotEmpty).joinToString("\n\n")
}

/** Talks to the gateway on the home server. Every call blocks. */
class Gateway(context: Context) {
    private val preferences = context.getSharedPreferences("gateway", Context.MODE_PRIVATE)
    private val token get() = preferences.getString("token", null)
    val isPaired get() = token != null

    companion object {
        const val TIMEOUT = 10_000
        private const val TRIES = 200 // At least ten minutes without connection.
        private const val RETRY_MILLIS = 3000L
    }

    /** False if the code is wrong or has expired. */
    fun pair(code: String): Boolean {
        val connection = request("POST", "/pair", JSONObject().put("code", code))
        if (connection.responseCode == 403) return false
        val reply = JSONObject(connection.read())
        preferences.edit().putString("token", reply.getString("token")).apply()
        return true
    }

    fun state(): ServerState {
        val state = JSONObject(request("GET", "/state").read())
        return ServerState(
            state.getJSONArray("providers").objects().map(::provider),
            state.getJSONArray("chats").objects().map(::chat),
            state.optInt("app"),
            state.optJSONObject("login")?.let {
                Login(it.getBoolean("isIn"), if (it.isNull("expires")) null else (it.getDouble("expires") * 1000).toLong())
            },
            state.optJSONArray("working")?.objects().orEmpty().map {
                val texts = it.getJSONArray("texts")
                Work(it.getString("turn"), if (it.isNull("chat")) null else it.getLong("chat"), (0 until texts.length()).map(texts::getString), it.getLong("seconds"))
            },
        )
    }

    /** The page where the user signs Claude in. */
    fun signIn(): String = JSONObject(request("POST", "/login", JSONObject()).read()).getString("url")

    /** False if the code is wrong or has expired. */
    fun finishSignIn(code: String): Boolean {
        val connection = request("POST", "/login/code", JSONObject().put("code", code))
        if (connection.responseCode == 403) return false
        connection.read()
        return true
    }

    /** Copies that version of this app, with its size. Fails if the server has another one now. */
    fun download(version: Int, copy: (InputStream, Long) -> Unit) {
        val connection = request("GET", "/app/$version")
        connection.requireOk()
        connection.inputStream.use { copy(it, connection.contentLengthLong) }
    }

    private fun provider(from: JSONObject): Provider {
        val models = from.getJSONArray("models").objects().map { Model(it.getString("id"), it.getString("name"), it.optBoolean("photos")) }
        val efforts = from.getJSONArray("efforts")
        return Provider(
            from.getString("id"), from.getString("name"), models, (0 until efforts.length()).map(efforts::getString),
            from.optString("defaultModel"), from.optBoolean("isCustom"), from.optBoolean("isFree"),
        )
    }

    /** The key stays on the server. An empty `model` is the first one that the address lists. */
    fun addProvider(name: String, url: String, key: String, model: String): Provider {
        val body = JSONObject().put("name", name).put("url", url).put("key", key).put("model", model)
        return provider(JSONObject(request("POST", "/providers", body).read()))
    }

    fun deleteProvider(provider: String) {
        request("DELETE", "/providers/$provider").read()
    }

    fun messages(chat: Long): List<Message> =
        JSONObject(request("GET", "/chats/$chat").read()).getJSONArray("messages").objects().map { message ->
            val senses = message.getJSONArray("senses")
            Message(
                message.getString("role"), message.getString("text"),
                message.optJSONObject("attachment")?.let(::attachment),
                (0 until senses.length()).map(senses::getString),
            )
        }

    private fun attachment(from: JSONObject) =
        Attachment(from.getString("name"), from.getString("type"), Base64.getDecoder().decode(from.getString("data")))

    fun delete(chat: Long) {
        request("DELETE", "/chats/$chat").read()
    }

    fun tasks(timeout: Int = TIMEOUT): TaskList {
        val list = JSONObject(request("GET", "/tasks", timeout = timeout).read())
        return TaskList(list.getJSONArray("tasks").objects().map(Task::from), if (list.isNull("check")) null else list.getLong("check"), list.optInt("app"), list.optString("news"))
    }

    /** Null if neither rain nor a storm. */
    fun weather(latitude: Double, longitude: Double): Weather? {
        val now = JSONObject(request("POST", "/weather", JSONObject().put("latitude", latitude).put("longitude", longitude)).read())
        val sky = Sky.entries.find { it.id == now.optString("sky") } ?: return null
        return Weather(sky, now.getBoolean("isDay"))
    }

    fun save(task: Task): Task = Task.from(JSONObject(request("POST", "/tasks", task.toJson()).read()))

    fun tryNow(task: Long) {
        request("POST", "/tasks/$task/run", JSONObject()).read()
    }

    fun deleteTask(task: Long) {
        request("DELETE", "/tasks/$task").read()
    }

    /**
     * Sends a message and serves the calls to the phone until the reply arrives. Goes on after losing the connection.
     * `isBack` follows a `turn` that the server already has. It fails once it is no longer `isOurs`.
     */
    fun send(
        turn: String, chat: Long?, provider: String?, model: String?, effort: String?, text: String, attachment: Attachment?,
        tools: JSONArray, isAuto: Boolean, isBack: Boolean, isOurs: () -> Boolean, onPart: (String) -> Unit, onShow: (Attachment, String) -> Unit,
        onDelta: (String, Boolean) -> Unit, onSteps: (Steps) -> Unit, onDoing: (String) -> Unit, onCall: (String, JSONObject) -> JSONObject,
    ): Reply {
        val body = message(text, attachment).put("turn", turn).put("tools", tools).putOpt("chat", chat).putOpt("provider", provider)
            .putOpt("model", model).putOpt("effort", effort).put("auto", isAuto)
            .put("stream", true).put("keep", true).put("show", true).put("live", true)
        var received = 0
        var hasStarted = isBack
        var triesLeft = TRIES

        fun follow(path: String, body: JSONObject): Reply {
            val connection = request("POST", path, body)
            connection.requireOk()
            hasStarted = true
            connection.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: throw IOException("Connection lost")
                    if (line.isBlank()) continue
                    val event = try { JSONObject(line) } catch (e: JSONException) { throw IOException("Cut line", e) }
                    if (!isOurs()) throw AbandonedException()
                    received++ // Before using it, so that a sense is never used twice.
                    triesLeft = TRIES
                    if (event.has("reply")) {
                        val choice = event.optJSONObject("choice")?.let { Choice.from(attachment(it)) }
                        return Reply(event.getString("reply"), chat(event.getJSONObject("chat")), event.getBoolean("stopped"), choice)
                    }
                    if (event.has("limit")) throw NoQuotaException(event.getLong("limit"))
                    if (event.optBoolean("signIn")) throw SignedOutException()
                    if (event.has("error")) throw NoAnswerException()
                    if (event.has("part")) onPart(event.getString("part"))
                    event.optJSONObject("show")?.let { onShow(attachment(it), event.getString("caption")) }
                    if (event.has("delta")) onDelta(event.getString("delta"), event.getBoolean("isNew"))
                    event.optJSONArray("steps")?.let { steps ->
                        onSteps(Steps((0 until steps.length()).map(steps::getString), event.getInt("current")))
                    }
                    if (event.has("doing")) onDoing(event.getString("doing"))
                    val call = event.optJSONObject("call") ?: continue
                    val result = onCall(call.getString("name"), call.getJSONObject("arguments"))
                    sendResult(result.put("id", call.getString("id")))
                }
            }
        }

        fun goOn() = follow("/events", JSONObject().put("turn", turn).put("from", received))
        var next = if (isBack) ::goOn else ({ follow("/message", body) })
        while (true) {
            try {
                return next()
            } catch (e: IOException) {
                // Without a start the message may have arrived or not, so it asks once.
                if (e.isFinal() || triesLeft-- <= 0) throw e
                if (hasStarted) Thread.sleep(RETRY_MILLIS) else triesLeft = 0
                next = ::goOn
            }
        }
    }

    /** Insists, because the phone has already done it. */
    private fun sendResult(result: JSONObject) {
        for (triesLeft in TRIES downTo 0) {
            try {
                val sent = request("POST", "/result", result)
                // 404: nobody waits for it any more, for example after a stop.
                if (sent.responseCode != 404) sent.read()
                return
            } catch (e: IOException) {
                if (e.isFinal() || triesLeft == 0) throw e
                Thread.sleep(RETRY_MILLIS)
            }
        }
    }

    /** The gateway answered, so trying again is useless. */
    private fun IOException.isFinal() =
        this is NotPairedException || this is BusyException || this is NoAnswerException || this is NoQuotaException ||
            this is RefusedException || this is SignedOutException || this is AbandonedException

    /** Another message while the model works. False if it came too late. Insists without connection while `isWorking`. */
    fun more(turn: String, text: String, attachment: Attachment?, isWorking: () -> Boolean): Boolean {
        // With the id, the gateway takes it once although it arrives twice.
        val body = message(text, attachment).put("turn", turn).put("id", UUID.randomUUID().toString())
        while (true) {
            try {
                val connection = request("POST", "/more", body)
                if (connection.responseCode == 404) return false
                connection.read()
                return true
            } catch (e: IOException) {
                if (e.isFinal() || !isWorking()) throw e
                Thread.sleep(RETRY_MILLIS)
            }
        }
    }

    fun stop(turn: String) {
        request("POST", "/stop", JSONObject().put("turn", turn)).read()
    }

    private fun message(text: String, attachment: Attachment?): JSONObject {
        val body = JSONObject().put("text", text)
        if (attachment != null) {
            val data = Base64.getEncoder().encodeToString(attachment.data)
            body.put(
                "attachment", JSONObject().put("name", attachment.name).put("type", attachment.type).put("data", data)
            )
        }
        return body
    }

    /** A connection that carries the bytes of one device connection. */
    fun stream(id: String): Socket {
        val url = URL(BuildConfig.GATEWAY_URL)
        val socket = SSLSocketFactory.getDefault().createSocket(url.host, url.port) as SSLSocket
        try {
            socket.soTimeout = 10_000
            socket.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(url.host, socket.session)) {
                throw IOException("Not the gateway")
            }
            val head = "POST /stream/$id HTTP/1.1\r\nHost: ${url.host}\r\nAuthorization: Bearer ${token.orEmpty()}\r\n\r\n"
            socket.outputStream.write(head.toByteArray())
            val answer = StringBuilder()
            // One byte at a time: what follows the headers belongs to the device.
            while (!answer.endsWith("\r\n\r\n") && answer.length < 4096) {
                answer.append(socket.inputStream.read().takeIf { it >= 0 }?.toChar() ?: throw IOException("Connection lost"))
            }
            if (answer.split(" ").getOrNull(1) != "101") throw IOException("The gateway refused the connection")
            socket.soTimeout = 0
            return socket
        } catch (e: IOException) {
            socket.close()
            throw e
        }
    }

    private fun chat(json: JSONObject) =
        Chat(json.getLong("id"), json.getString("title"), (json.getDouble("updated") * 1000).toLong())


    private fun request(method: String, path: String, body: JSONObject? = null, timeout: Int = TIMEOUT): HttpURLConnection {
        val connection = URL(BuildConfig.GATEWAY_URL + path).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = timeout
        connection.readTimeout = if (timeout == TIMEOUT) 30_000 else timeout
        connection.setRequestProperty("Authorization", "Bearer ${token.orEmpty()}")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        return connection
    }

    private fun HttpURLConnection.requireOk() {
        when (responseCode) {
            200 -> return
            401 -> {
                preferences.edit().remove("token").apply()
                throw NotPairedException()
            }
            409 -> throw BusyException()
            else -> throw RefusedException(responseCode)
        }
    }

    private fun HttpURLConnection.read(): String {
        requireOk()
        return inputStream.use { it.readBytes().decodeToString() }
    }
}

fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
