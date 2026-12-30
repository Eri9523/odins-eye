package dev.odinseye.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import org.json.JSONArray

private const val MAX_SIDE = 1568
private const val MAX_FILE = 15 * 1024 * 1024
private const val PHOTO_SECONDS = 85L

/** The photos and files that the user adds, and the photos that the model asks for. Android wants it created with the activity. */
class Attachments(private val screen: MainActivity) {
    private val ui = screen.ui
    private val photoFile by lazy { File(screen.cacheDir, "photos/photo.jpg") }
    /** Set while the model, and not the user, is waiting for the photo. */
    private var onPhoto: ((ByteArray?) -> Unit)? = null

    private val camera = screen.registerForActivityResult(StartActivityForResult()) { result ->
        val photo = if (result.resultCode == Activity.RESULT_OK) attempt { jpeg(Uri.fromFile(photoFile)) } else null
        photoFile.delete()
        val model = onPhoto
        if (model != null) model(photo) else photo?.let { ui.attachment = photoAttachment(it) }
    }
    private val gallery = screen.registerForActivityResult(PickVisualMedia()) { uri -> uri?.let(::attach) }
    private val documents = screen.registerForActivityResult(OpenDocument()) { uri -> uri?.let(::attach) }

    fun photoForModel(): JSONArray {
        screen.requireFront()
        val photo = screen.await<ByteArray?>(PHOTO_SECONDS) { done ->
            onPhoto = done
            takePhoto()
        }
        screen.runOnUiThread { onPhoto = null }
        return Senses.image(photo ?: error("The user took no photo"))
    }

    fun takePhoto() {
        photoFile.parentFile?.mkdirs()
        photoFile.delete()
        val uri = FileProvider.getUriForFile(screen, "${screen.packageName}.photos", photoFile)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newRawUri(null, uri)
        try {
            camera.launch(intent)
        } catch (_: ActivityNotFoundException) {
            ui.status = screen.getString(R.string.no_camera)
            onPhoto?.invoke(null)
        }
    }

    fun pickPhoto() = gallery.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))

    fun pickFile() = documents.launch(arrayOf("application/pdf", "text/*", "application/json", "image/*"))

    /** Out of the main thread, because the file may still have to come from the internet. */
    fun attach(uri: Uri, knownType: String? = null) {
        val talk = ui.talk
        talk.status = screen.getString(R.string.opening_file)
        screen.inParallel {
            val file = runCatching { read(uri, knownType) }
            screen.runOnUiThread {
                file.onSuccess { talk.attachment = it }
                talk.status = if (file.isSuccess) null else screen.getString(R.string.bad_file)
            }
        }
    }

    private fun read(uri: Uri, knownType: String?): Attachment {
        val type = (screen.contentResolver.getType(uri) ?: knownType).orEmpty()
        if (type.startsWith("image/")) return photoAttachment(jpeg(uri))
        val name = screen.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: screen.getString(R.string.files)
        val data = screen.contentResolver.openInputStream(uri)?.use { it.readNBytes(MAX_FILE + 1) }
        if (data == null || data.size > MAX_FILE) throw IOException("Too large")
        return Attachment(name, if (type == "application/pdf") type else "text/plain", data)
    }

    private fun photoAttachment(jpeg: ByteArray) = Attachment(screen.getString(R.string.photo), "image/jpeg", jpeg)

    private fun <T> attempt(read: () -> T): T? = try {
        read()
    } catch (_: IOException) {
        ui.status = screen.getString(R.string.bad_file)
        null
    } catch (_: SecurityException) {
        ui.status = screen.getString(R.string.bad_file)
        null
    }

    fun jpeg(uri: Uri): ByteArray {
        val source = if (uri.scheme == "file") ImageDecoder.createSource(photoFile)
        else ImageDecoder.createSource(screen.contentResolver, uri)
        return ByteArrayOutputStream().also { decode(source, MAX_SIDE).compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }
}

fun decode(source: ImageDecoder.Source, maxSide: Int): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
    val scale = maxSide.toFloat() / maxOf(info.size.width, info.size.height)
    if (scale < 1) {
        decoder.setTargetSize(
            (info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1)
        )
    }
    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
}
