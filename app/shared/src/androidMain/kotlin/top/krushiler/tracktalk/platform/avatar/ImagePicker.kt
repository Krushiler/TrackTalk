package top.krushiler.tracktalk.platform.avatar

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import top.krushiler.tracktalk.platform.AvatarPick
import top.krushiler.tracktalk.platform.AvatarSource

lateinit var imagePicker: ImagePicker
    private set

fun installImagePicker(activity: ComponentActivity) {
    imagePicker = ImagePicker(activity)
}

class ImagePicker(private val activity: ComponentActivity) {
    private var continuation: ((AvatarPick) -> Unit)? = null
    private var captureFile: File? = null
    private var captureUri: Uri? = null

    private val gallery = activity.registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        deliver(uri?.let(::read)?.let { (bytes, type) -> AvatarPick.Image(bytes, type) } ?: AvatarPick.Cancelled)
    }

    private val camera = activity.registerForActivityResult(CapturePhoto()) {
        val file = captureFile
        val uri = captureUri
        captureFile = null
        captureUri = null
        // Some camera apps write the photo and still return canceled.
        val bytes = file?.takeIf { it.exists() && it.length() > 0L }?.readBytes()
        file?.delete()
        if (uri != null) {
            activity.revokeUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        deliver(bytes?.let { AvatarPick.Image(it, "image/jpeg") } ?: AvatarPick.Cancelled)
    }

    suspend fun pick(source: AvatarSource): AvatarPick = when (source) {
        AvatarSource.Gallery -> launch {
            gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        AvatarSource.Camera -> capture()
    }

    private suspend fun capture(): AvatarPick {
        val directory = File(activity.cacheDir, "avatar").apply { mkdirs() }
        val file = File(directory, "capture.jpg")
        if (file.exists()) file.delete()
        file.createNewFile()
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
        grantCameraAccess(uri)
        return launch {
            captureFile = file
            captureUri = uri
            camera.launch(uri)
        }
    }

    private fun grantCameraAccess(uri: Uri) {
        val probe = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        val flags = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION
        val targets = activity.packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY)
        for (target in targets) {
            activity.grantUriPermission(target.activityInfo.packageName, uri, flags)
        }
    }

    private suspend fun launch(start: () -> Unit): AvatarPick = suspendCancellableCoroutine { cont ->
        continuation = { pick ->
            if (cont.isActive) cont.resume(pick)
        }
        cont.invokeOnCancellation { abandonCapture() }
        try {
            start()
        } catch (_: ActivityNotFoundException) {
            abandonCapture()
            if (cont.isActive) cont.resume(AvatarPick.Cancelled)
        }
    }

    private fun abandonCapture() {
        continuation = null
        captureFile?.delete()
        captureFile = null
        captureUri?.let {
            activity.revokeUriPermission(it, Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        captureUri = null
    }

    private fun deliver(pick: AvatarPick) {
        val resume = continuation
        continuation = null
        resume?.invoke(pick)
    }

    private fun read(uri: Uri): Pair<ByteArray, String>? {
        val type = activity.contentResolver.getType(uri) ?: "image/jpeg"
        val bytes = activity.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        return bytes to type
    }
}

private class CapturePhoto : ActivityResultContract<Uri, Boolean>() {
    override fun createIntent(context: Context, input: Uri): Intent {
        return Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, input)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri("", input) }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Boolean {
        return resultCode == Activity.RESULT_OK
    }
}
