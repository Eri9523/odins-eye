package dev.odinseye.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Goes before a page that the model wrote. It has no way out, because it may carry the user's data and obey a text that the model read.
 * shortcut: a hostile page could still find WebRTC through an empty frame, use a WebView proxy that leads nowhere if that matters.
 */
private const val PAGE_START = "<!doctype html><meta charset=\"utf-8\"><meta http-equiv=\"Content-Security-Policy\" content=\"" +
    "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; font-src data:; " +
    "media-src data: blob:; form-action 'none'; base-uri 'none'\">" +
    "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
    "<script>for (const name of ['RTCPeerConnection', 'webkitRTCPeerConnection']) delete window[name]</script>"

fun safePage(html: String) = PAGE_START + html

/** In the chat: a picture, or a card that opens a page. */
@Composable
fun ShownItem(item: Item.Shown, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val open = Modifier.clip(shape).clickable(onClickLabel = stringResource(R.string.open), role = Role.Button, onClick = onOpen)
    if (item.picture != null) Column {
        Image(item.picture.asImageBitmap(), item.caption, open.heightIn(max = 360.dp))
        Text(item.caption, Modifier.padding(top = 6.dp), color = Colors.soft, fontSize = 14.sp)
    } else Row(
        open.fillMaxWidth().background(Colors.panel).border(1.dp, Colors.line, shape).heightIn(min = 64.dp).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.page, null, Modifier.size(26.dp), Colors.ice)
        Text(
            item.caption, Modifier.weight(1f).padding(horizontal = 14.dp), fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.next, null, Modifier.size(20.dp), Colors.soft)
    }
}

/** Fills the screen. */
@Composable
fun ShownScreen(item: Item.Shown, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) {
        // The message field under this screen would keep the keyboard open.
        focus.clearFocus()
        keyboard?.hide()
    }
    Surface(Modifier.fillMaxSize(), color = Colors.ground, contentColor = Colors.ink) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(Icons.back, stringResource(R.string.back), onClick = onClose)
                Text(
                    item.caption, Modifier.semantics { heading() }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.page != null) Page(item.page) else item.picture?.let { Zoomable(it, item.caption) }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun Page(html: String) = AndroidView(
    factory = { context ->
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(0xFF0F1415.toInt())
            settings.apply {
                javaScriptEnabled = true
                blockNetworkLoads = true
                allowFileAccess = false
                allowContentAccess = false
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            }
            loadDataWithBaseURL(null, safePage(html), "text/html", "utf-8", null)
        }
    },
    modifier = Modifier.fillMaxSize(),
    onRelease = WebView::destroy,
)

@Composable
private fun Zoomable(picture: Bitmap, caption: String) {
    var scale by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    Image(
        picture.asImageBitmap(), caption,
        Modifier.fillMaxSize().clipToBounds().pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 8f)
                val limit = Offset(size.width * (scale - 1) / 2, size.height * (scale - 1) / 2)
                shift = Offset((shift.x + pan.x).coerceIn(-limit.x, limit.x), (shift.y + pan.y).coerceIn(-limit.y, limit.y))
            }
        }.graphicsLayer(scale, scale, translationX = shift.x, translationY = shift.y),
    )
}
