package dev.hyperears.presentation

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import androidx.annotation.DrawableRes
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import dev.hyperears.R
import dev.hyperears.integration.AdapterResolution
import dev.hyperears.integration.BatterySource
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import java.io.File

/** System Settings reads a separate, persistable image URI for each battery ring. */
internal object SettingsArtwork {
    const val SETTINGS = "com.android.settings"
    private const val AUTHORITY = "dev.hyperears.art"
    private const val BASE = "content://$AUTHORITY/model/"
    private const val MAIN = "freeclip2.png"
    private const val LEFT = "freeclip2-left.png"
    private const val RIGHT = "freeclip2-right.png"
    private const val CASE = "freeclip2-case.png"

    // BluetoothDevice metadata keys. Never write the pairing database.
    private const val MAIN_ICON = 5
    private const val UNTETHERED = 6
    private const val LEFT_ICON = 7
    private const val RIGHT_ICON = 8
    private const val CASE_ICON = 9
    private const val LEFT_LEVEL = 10
    private const val RIGHT_LEVEL = 11
    private const val CASE_LEVEL = 12
    private const val DEVICE_TYPE = 17

    fun supports(key: Int) = key in MAIN_ICON..CASE_LEVEL || key == DEVICE_TYPE

    // Run in the companion application's IO scope, never on a Bluetooth binder thread.
    fun prepare(context: Context) {
        publish(context, MAIN, R.drawable.headset_huawei_freeclip_2)
        // Remove transparent margins for the small Settings rings, preserving aspect ratio.
        publish(context, LEFT, R.drawable.headset_huawei_freeclip_2_left, 472)
        publish(context, RIGHT, R.drawable.headset_huawei_freeclip_2_right, 472)
        publish(context, CASE, R.drawable.headset_huawei_freeclip_2_case, 716)
    }

    private fun publish(context: Context, name: String, @DrawableRes id: Int, side: Int? = null) {
        val file = File(context.filesDir, "settings_artwork/$name")
        if (!file.isFile || file.lastModified() < File(context.applicationInfo.sourceDir).lastModified()) {
            val bitmap = requireNotNull(BitmapFactory.decodeResource(context.resources, id))
            val image = if (side == null) bitmap else Bitmap.createBitmap(
                bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side,
            )
            val output = AtomicFile(file)
            val stream = output.startWrite()
            try {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, stream))
                output.finishWrite(stream)
            } catch (failure: Throwable) {
                output.failWrite(stream)
                throw failure
            }
        }
        val uri = FileProvider.getUriForFile(context, AUTHORITY, file)
        check(uri.toString() == BASE + name)
        context.grantUriPermission(SETTINGS, uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
    }

    fun query(context: Context, pid: Int, uid: Int, state: EarbudState, key: Int): String? =
        query(state, key) { uri ->
            context.checkUriPermission(uri.toUri(), pid, uid, Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
        }

    /** Settings hides each ring when its level is unavailable. Use the same grant for both fields. */
    fun query(state: EarbudState, key: Int, granted: (String) -> Boolean): String? {
        val value = value(state, key) ?: return null
        val readable = when (key) {
            MAIN_ICON, DEVICE_TYPE -> granted(BASE + MAIN)
            UNTETHERED -> granted(BASE + LEFT) && granted(BASE + RIGHT) && granted(BASE + CASE)
            LEFT_ICON, LEFT_LEVEL -> granted(BASE + LEFT)
            RIGHT_ICON, RIGHT_LEVEL -> granted(BASE + RIGHT)
            CASE_ICON, CASE_LEVEL -> granted(BASE + CASE)
            else -> false
        }
        return value.takeIf { readable }
    }

    fun value(state: EarbudState, key: Int): String? {
        val adapter = state.adapter ?: return null
        if (!state.sessionActive || !state.handshakeAccepted || adapter.resolution != AdapterResolution.EXACT_MATCH ||
            adapter.presentationId != HuaweiMiLinkPresentationIds.FREECLIP_2 ||
            adapter.artwork.headset.value != "headset_huawei_freeclip_2"
        ) return null
        // The generic type also provides a single-image fallback if the split icons are unavailable.
        if (key == MAIN_ICON) return BASE + MAIN
        if (key == DEVICE_TYPE) return "Default"
        val battery = state.battery
        if (adapter.batterySource != BatterySource.PRIVATE_PROTOCOL || battery.displayAggregate ||
            (!battery.left.available && !battery.right.available)
        ) return null
        return when (key) {
            UNTETHERED -> "true"
            LEFT_ICON -> BASE + LEFT
            RIGHT_ICON -> BASE + RIGHT
            CASE_ICON -> BASE + CASE
            LEFT_LEVEL -> battery.left.percent?.toString()
            RIGHT_LEVEL -> battery.right.percent?.toString()
            CASE_LEVEL -> battery.case.percent?.toString()
            else -> null
        }
    }
}
