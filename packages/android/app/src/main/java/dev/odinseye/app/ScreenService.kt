package dev.odinseye.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Region
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Reads and operates the app in front. */
class ScreenService : AccessibilityService() {
    private val access by lazy { Access(this) }
    private var elements = emptyList<AccessibilityNodeInfo>()
    /** Where the last picture was, and how much smaller it is. */
    private var origin: Rect? = null
    private var scale = 1f

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    fun read(): String {
        clearCache()
        val found = mutableListOf<AccessibilityNodeInfo>()
        val out = StringBuilder()
        for (window in windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }) {
            val root = window.root ?: continue
            val app = root.packageName?.toString() ?: continue
            if (access.isPrivate(app)) {
                out.append("# A private app that cannot be read\n")
                continue
            }
            out.append("# ").append(access.label(app)).append('\n')
            collect(root, found, out)
        }
        elements = found
        return out.toString().ifEmpty { "Nothing readable" }
    }

    private fun collect(node: AccessibilityNodeInfo, found: MutableList<AccessibilityNodeInfo>, out: StringBuilder) {
        if (found.size >= MAX_ELEMENTS) return
        val text = ownText(node)
        if (node.isVisibleToUser && (text != null || node.isEditable || node.isClickable || node.isScrollable)) {
            val kinds = listOfNotNull(
                "field".takeIf { node.isEditable }, "button".takeIf { node.isClickable },
                "scrolls".takeIf { node.isScrollable }, "checked".takeIf { node.isChecked },
            ).joinToString(",")
            out.append("[${found.size}] ").append(kinds).append(' ').append(text.orEmpty()).append('\n')
            found += node
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, found, out) }
    }

    /** The app in front, as JPEG. */
    fun see(): ByteArray {
        val window = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .let { apps -> apps.firstOrNull { it.isActive } ?: apps.firstOrNull() } ?: error("No app is in front")
        openApp(window)
        val taken = CompletableFuture<Bitmap>()
        takeScreenshotOfWindow(window.id, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                result.hardwareBuffer.use { buffer ->
                    val picture = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    if (picture != null) taken.complete(picture) else onFailure(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
                }
            }

            override fun onFailure(code: Int) {
                taken.completeExceptionally(IllegalStateException("Android did not take the picture ($code)"))
            }
        })
        val picture = try { taken.get(10, TimeUnit.SECONDS) } catch (e: ExecutionException) { throw e.cause as Exception }
        scale = minOf(1f, MAX_SIDE / maxOf(picture.width, picture.height))
        origin = Rect().also(window::getBoundsInScreen)
        val small = picture.scale((picture.width * scale).toInt(), (picture.height * scale).toInt())
        return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }

    /** What the user approves: one app. Null for moves that change nothing. */
    fun describe(arguments: JSONObject): String? = when (arguments.optString("action")) {
        "open" -> app(arguments)
        "tap", "long_press", "type", "enter", "swipe" ->
            if (arguments.has("id")) "${touchable(arguments).packageName}" else appAt(point(arguments, "x", "y"))
        "scroll_down", "scroll_up", "back", "home" -> null
        else -> error("Unknown action")
    }?.let { getString(R.string.ask_use_app, access.label(it)) }

    fun act(arguments: JSONObject): String {
        val done = when (val action = arguments.getString("action")) {
            "open" -> {
                val intent = packageManager.getLaunchIntentForPackage(app(arguments)) ?: error("It cannot be opened")
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }
            "tap", "long_press" -> if (arguments.has("id")) press(touchable(arguments), action == "tap") else {
                val at = point(arguments, "x", "y")
                gesture(at, at, if (action == "tap") TAP_MS else LONG_PRESS_MS)
            }
            "swipe" -> gesture(point(arguments, "x", "y"), point(arguments, "x2", "y2"), SWIPE_MS)
            "type" -> {
                val field = touchable(arguments)
                if (field.isPassword) error("Password fields are not allowed")
                val text = Bundle()
                text.putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, arguments.getString("text")
                )
                field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, text)
            }
            "enter" -> touchable(arguments).performAction(AccessibilityAction.ACTION_IME_ENTER.id)
            "scroll_down" -> scroll(arguments, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            "scroll_up" -> scroll(arguments, AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            else -> error("Unknown action")
        }
        if (!done) error("The app did not accept it")
        Thread.sleep(SETTLE_MS)
        return "Done"
    }

    private fun press(element: AccessibilityNodeInfo, isShort: Boolean): Boolean =
        generateSequence(element) { it.parent }.firstOrNull { if (isShort) it.isClickable else it.isLongClickable }
            ?.performAction(if (isShort) AccessibilityNodeInfo.ACTION_CLICK else AccessibilityNodeInfo.ACTION_LONG_CLICK)
            ?: error("It has no such action. Try x and y")

    /** From pixels of the last picture to pixels of the screen. */
    private fun point(arguments: JSONObject, x: String, y: String): Point {
        val from = origin ?: error("Use see_screen first")
        return Point(from.left + (arguments.getInt(x) / scale).toInt(), from.top + (arguments.getInt(y) / scale).toInt())
    }

    private fun appAt(point: Point): String {
        val window = windows.firstOrNull { Region().also(it::getRegionInScreen).contains(point.x, point.y) }
        if (window?.type != AccessibilityWindowInfo.TYPE_APPLICATION) error("There is no app at that point")
        return openApp(window).also(::requireTouchable)
    }

    private fun openApp(window: AccessibilityWindowInfo): String {
        val app = window.root?.packageName?.toString() ?: error("That app cannot be read")
        if (access.isPrivate(app)) error("That app is private")
        return app
    }

    private fun gesture(from: Point, to: Point, millis: Long): Boolean {
        if (appAt(from) != appAt(to)) error("It would end in another app")
        val path = Path().apply {
            moveTo(from.x.toFloat(), from.y.toFloat())
            lineTo(to.x.toFloat(), to.y.toFloat())
        }
        val done = CompletableFuture<Boolean>()
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, millis)).build()
        val isSent = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription?) {
                done.complete(true)
            }

            override fun onCancelled(gesture: GestureDescription?) {
                done.complete(false)
            }
        }, null)
        return isSent && done.get(10, TimeUnit.SECONDS)
    }

    private fun scroll(arguments: JSONObject, action: Int): Boolean {
        val target = if (arguments.has("id")) element(arguments) else elements.firstOrNull { it.isScrollable }
        return generateSequence(target) { it.parent }.firstOrNull { it.isScrollable }?.performAction(action)
            ?: error("Nothing to scroll")
    }

    private fun app(arguments: JSONObject): String {
        val name = arguments.getString("app")
        val apps = access.apps()
        val app = apps[name] ?: apps.entries.singleOrNull { it.key.contains(name, ignoreCase = true) }?.value
            ?: error("No single app matches that name")
        if (access.isPrivate(app)) error("That app is private")
        return app
    }

    private fun element(arguments: JSONObject): AccessibilityNodeInfo {
        val node = elements.getOrNull(arguments.getInt("id")) ?: error("Unknown id. Read the screen again")
        if (!node.refresh() || !node.isVisibleToUser) error("It is no longer there. Read the screen again")
        if (access.isPrivate("${node.packageName}")) error("That app is private")
        return node
    }

    private fun touchable(arguments: JSONObject) = element(arguments).also { requireTouchable("${it.packageName}") }

    private fun requireTouchable(app: String) {
        if (Access.isViewOnly(app)) error("That app can be read and scrolled, but only the user can touch it")
    }

    private fun ownText(node: AccessibilityNodeInfo): String? {
        if (node.isPassword) return "(password)"
        return (node.text ?: node.contentDescription ?: node.hintText)?.toString()?.replace('\n', ' ')
            ?.trim()?.take(MAX_TEXT)?.ifEmpty { null }
    }

    companion object {
        private const val MAX_ELEMENTS = 300
        private const val MAX_TEXT = 300
        private const val MAX_SIDE = 1568f
        private const val SETTLE_MS = 1000L
        private const val TAP_MS = 60L
        private const val LONG_PRESS_MS = 800L
        private const val SWIPE_MS = 400L

        @Volatile var instance: ScreenService? = null
            private set
    }
}
