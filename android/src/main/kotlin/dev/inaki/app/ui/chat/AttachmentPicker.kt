package dev.inaki.app.ui.chat

import dev.inaki.app.R
import androidx.core.content.ContextCompat
import android.widget.Toast
import android.content.pm.PackageManager
import android.Manifest
import androidx.core.net.toUri
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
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

    /** Takes [file] out of the composer; a camera shot is deleted with it, a kept grant given up. */
    fun remove(file: SharedFile) {
        picked.value = picked.value - file
        deleteCameraShot(context, file.ref)
        PickedGrants.drop(context, file.ref)
    }

    /**
     * The picked files, emptying the picker: they go out with the draft as caption. The chat
     * lets them go once sent ([PickedFiles.release]) or gives them back ([restore]).
     */
    fun take(): List<SharedFile> = picked.value.also { picked.value = emptyList() }

    /**
     * The composer's send (S17): with no files picked, the draft goes as a message; with files,
     * they go out with the draft as their caption and the draft is cleared.
     */
    fun send(draft: String, sendText: () -> Unit, sendFiles: (String, List<SharedFile>) -> Unit, setDraft: (String) -> Unit) {
        if (files.isEmpty()) {
            sendText()
        } else {
            sendFiles(draft, take())
            setDraft("")
        }
    }

    /** Puts back files a send gave back, before the ones picked since, without repeats. */
    fun restore(files: List<SharedFile>) {
        picked.value = (files + picked.value).distinctBy { it.ref }
    }

    internal companion object {
        const val CAMERA_DIR = "camera"
        const val AUTHORITY_SUFFIX = ".files"

        /**
         * Photos left from earlier runs: sent shots are deleted as they go, so what is left was
         * picked and abandoned. Shots newer than [before] are kept: a selection restored after
         * the process died may still hold them.
         */
        fun clearCameraShots(context: Context, before: Long) {
            File(context.cacheDir, CAMERA_DIR).listFiles()?.forEach { if (it.lastModified() < before) it.delete() }
        }

        /** Deletes the camera shot [ref] points to; any other uri (another app's file) is left alone. */
        fun deleteCameraShot(context: Context, ref: String) {
            val uri = ref.toUri()
            if (uri.scheme != "content" || uri.authority != context.packageName + AUTHORITY_SUFFIX) return
            val segments = uri.pathSegments
            if (segments.size != 2 || segments[0] != CAMERA_DIR) return
            val dir = File(context.cacheDir, CAMERA_DIR)
            val shot = File(dir, segments[1])
            // A name like "../x" (decoded from %2F) must not reach outside the camera directory.
            if (shot.parentFile?.canonicalPath == dir.canonicalPath) shot.delete()
        }
    }
}

/** How the chats read what the person picked or shared, and let it go once sent (S17). */
interface PickedFiles {
    /** Read from its content uri while it is uploaded: nothing is copied. */
    fun open(file: SharedFile): Upload

    /** Done with [files]: the server has them, or a sealed copy waits in the outbox. */
    fun release(files: List<SharedFile>)
}

/** [PickedFiles] over the content resolver: a released camera shot leaves the device. */
class ContentPickedFiles(private val context: Context) : PickedFiles {
    override fun open(file: SharedFile) = file.upload(context.contentResolver)

    override fun release(files: List<SharedFile>) = files.forEach {
        AttachmentPicker.deleteCameraShot(context, it.ref)
        PickedGrants.drop(context, it.ref)
    }
}

/**
 * Read grants on files picked from the gallery or a files app (R3-002). Without them a
 * selection the system restores after killing the process points at files the app can no
 * longer open. Kept while the file is picked; given up once it is sent or taken out.
 */
internal object PickedGrants {
    private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION

    /** A provider that offers no persistable grant leaves the file readable for this run only. */
    fun keep(context: Context, uri: Uri) {
        try {
            context.contentResolver.takePersistableUriPermission(uri, READ)
        } catch (_: SecurityException) {
            // Not offered as persistable: nothing to keep.
        }
    }

    fun drop(context: Context, ref: String) {
        val resolver = context.contentResolver
        val uri = ref.toUri()
        if (resolver.persistedUriPermissions.none { it.uri == uri }) return
        try {
            resolver.releasePersistableUriPermission(uri, READ)
        } catch (_: SecurityException) {
            // Already gone.
        }
    }

    /**
     * Gives up grants of selections abandoned in earlier runs. Grants kept after [before] are
     * left alone: a selection restored after the process died may still hold them.
     */
    fun sweep(context: Context, before: Long) {
        context.contentResolver.persistedUriPermissions
            .filter { it.persistedTime < before }
            .forEach { drop(context, it.uri.toString()) }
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
        uris.forEach { PickedGrants.keep(context, it) }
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
        if (taken && target != null) add(listOf(target.toUri()))
    }

    fun openCamera() {
        val dir = File(context.cacheDir, AttachmentPicker.CAMERA_DIR).apply { mkdirs() }
        val shot = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, context.packageName + AttachmentPicker.AUTHORITY_SUFFIX, shot)
        cameraTarget.value = uri.toString()
        try {
            camera.launch(uri)
        } catch (_: ActivityNotFoundException) {
            cameraTarget.value = null
        }
    }

    // The camera app itself needs no permission, but Android refuses to open it for an app that
    // declares CAMERA (take_photo does) and was not granted it.
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera() else Toast.makeText(context, R.string.camera_permission_needed, Toast.LENGTH_LONG).show()
    }

    return AttachmentPicker(picked, { source ->
        try {
            when (source) {
                AttachSource.PHOTOS ->
                    photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                AttachSource.FILES -> documents.launch(arrayOf("*/*"))
                AttachSource.CAMERA ->
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        openCamera()
                    } else {
                        cameraPermission.launch(Manifest.permission.CAMERA)
                    }
            }
        } catch (_: ActivityNotFoundException) {
            // No file app on this device: there is nothing to pick from.
        }
    }, context)
}
