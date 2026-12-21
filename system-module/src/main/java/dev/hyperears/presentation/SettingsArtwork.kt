package dev.hyperears.presentation

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.util.AtomicFile
import androidx.core.content.FileProvider
import dev.hyperears.R
import dev.hyperears.integration.AdapterResolution
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import java.io.File

/** The Settings header requires a persistable, readable URI. Never write the pairing database. */
internal object SettingsArtwork {
    const val SETTINGS = "com.android.settings"
    const val MAIN_ICON = 5
    const val DEVICE_TYPE = 17
    private const val AUTHORITY = "dev.hyperears.art"
    private const val ICON = "content://$AUTHORITY/model/freeclip2.png"

    // Copy the packaged PNG verbatim, including the active overlay, without re-encoding it.
    @android.annotation.SuppressLint("ResourceType")
    fun prepare(context: Context) {
        val file = File(context.filesDir, "settings_artwork/freeclip2.png")
        val bytes = context.resources.openRawResource(R.drawable.headset_huawei_freeclip_2).use {
            it.readNBytes(2 * 1024 * 1024 + 1)
        }
        require(bytes.size in 1..2 * 1024 * 1024)
        if (file.length() != bytes.size.toLong() || !file.readBytes().contentEquals(bytes)) {
            save(AtomicFile(file), bytes)
        }
        val uri = FileProvider.getUriForFile(context, AUTHORITY, file)
        check(uri.toString() == ICON)
        context.grantUriPermission(SETTINGS, uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }

    private fun save(output: AtomicFile, bytes: ByteArray) {
        val stream = output.startWrite()
        try {
            stream.write(bytes)
            output.finishWrite(stream)
        } catch (failure: Throwable) {
            output.failWrite(stream)
            throw failure
        }
    }

    fun readableBy(context: Context, pid: Int, uid: Int): Boolean =
        context.checkUriPermission(ICON.toUri(), pid, uid, Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun value(state: EarbudState, key: Int): String? {
        val adapter = state.adapter ?: return null
        if (!state.sessionActive || !state.handshakeAccepted || adapter.resolution != AdapterResolution.EXACT_MATCH ||
            adapter.presentationId != HuaweiMiLinkPresentationIds.FREECLIP_2 ||
            adapter.artwork.headset.value != "headset_huawei_freeclip_2"
        ) return null
        return when (key) {
            MAIN_ICON -> ICON
            DEVICE_TYPE -> "Default" // Single product image. No simulated bud or charging metadata.
            else -> null
        }
    }
}
