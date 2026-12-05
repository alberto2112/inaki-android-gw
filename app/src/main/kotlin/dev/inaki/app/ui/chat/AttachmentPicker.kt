package dev.inaki.app.ui.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import dev.inaki.app.data.share.describe
import dev.inaki.app.data.share.upload
import dev.inaki.app.ui.share.SharedFile
import dev.inaki.core.api.Upload
import java.io.File

/**
 * What the composer has picked to send (S17): photos from the gallery or the camera, and files
 * of any type. Kept across rotation; files are read from their content URIs only when sent.
 */
@Stable
class AttachmentPicker internal constructor(
    private val picked: MutableState<List<SharedFile>>,
    private val launch: (AttachSource) -> Unit,
    private val context: Context,
) {
    val files: List<SharedFile> get() = picked.value

    fun pick(source: AttachSource) = launch(source)

    fun remove(file: SharedFile) {
        picked.value = picked.value - file
    }

    /** The picked files as uploads, emptying the picker: they go out with the draft as caption. */
    fun take(): List<Upload> {
        val uploads = picked.value.map { it.upload(context.contentResolver) }
        picked.value = emptyList()
        return uploads
    }

    internal companion object {
        const val CAMERA_DIR = "camera"
        const val AUTHORITY_SUFFIX = ".files"

        /** Photos taken for earlier messages: by the time the app starts again they were sent or kept. */
        fun clearCameraShots(context: Context) {
            File(context.cacheDir, CAMERA_DIR).listFiles()?.forEach { it.delete() }
        }
    }
}

private val pickedSaver = listSaver<MutableState<List<SharedFile>>, String>(
    save = { state -> state.value.flatMap { listOf(it.ref, it.name, it.mime, (it.size ?: -1).toString()) } },
    restore = { flat ->
        mutableStateOf(flat.chunked(4).map { (ref, name, mime, size) -> SharedFile(ref, name, mime, size.toLong().takeIf { it >= 0 }) })
    },
)

@Composable
fun rememberAttachmentPicker(): AttachmentPicker {
    val context = LocalContext.current
    val picked = rememberSaveable(saver = pickedSaver) { mutableStateOf(emptyList<SharedFile>()) }
    val cameraTarget = rememberSaveable { mutableStateOf<String?>(null) }

    fun add(uris: List<Uri>) {
        val known = picked.value.map { it.ref }.toSet()
        val start = picked.value.size
        picked.value = picked.value + uris.filter { it.toString() !in known }
            .mapIndexed { index, uri -> describe(uri, start + index, context.contentResolver) }
    }

    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { add(it) }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { add(it) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val target = cameraTarget.value
        cameraTarget.value = null
        if (taken && target != null) add(listOf(Uri.parse(target)))
    }

    return AttachmentPicker(picked, { source ->
        try {
            when (source) {
                AttachSource.PHOTOS ->
                    photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                AttachSource.FILES -> documents.launch(arrayOf("*/*"))
                AttachSource.CAMERA -> {
                    val dir = File(context.cacheDir, AttachmentPicker.CAMERA_DIR).apply { mkdirs() }
                    val shot = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
                    val uri = FileProvider.getUriForFile(context, context.packageName + AttachmentPicker.AUTHORITY_SUFFIX, shot)
                    cameraTarget.value = uri.toString()
                    camera.launch(uri)
                }
            }
        } catch (_: ActivityNotFoundException) {
            // No camera or file app on this device: there is nothing to pick from.
            cameraTarget.value = null
        }
    }, context)
}
