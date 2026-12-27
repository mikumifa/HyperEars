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
    private enum class Model(
        val stem: String,
        val artwork: String,
        @DrawableRes val pair: Int,
        @DrawableRes val left: Int = 0,
        @DrawableRes val right: Int = 0,
        @DrawableRes val box: Int = 0,
        val earSide: Int = 0,
    ) {
        CLIP(
            "freeclip2", "headset_huawei_freeclip_2",
            R.drawable.headset_huawei_freeclip_2, R.drawable.headset_huawei_freeclip_2_left,
            R.drawable.headset_huawei_freeclip_2_right, R.drawable.headset_huawei_freeclip_2_closed, 472,
        ),
        PRO(
            "freebudspro5", "headset_huawei_freebuds_pro_5",
            R.drawable.headset_huawei_freebuds_pro_5, R.drawable.headset_huawei_freebuds_pro_5_left,
            R.drawable.headset_huawei_freebuds_pro_5_right, R.drawable.headset_huawei_freebuds_pro_5_closed, 560,
        ),
        LACE("freelacepro2", "headset_huawei_freelace_pro_2", R.drawable.headset_huawei_freelace_pro_2);

        val mainFile = "$stem.png"
        val leftFile = "$stem-left.png"
        val rightFile = "$stem-right.png"
        val caseFile = "$stem-case.png"
    }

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
        for (model in Model.entries) {
            publish(context, model.mainFile, model.pair)
            if (model == Model.LACE) continue
            publish(context, model.leftFile, model.left, model.earSide)
            publish(context, model.rightFile, model.right, model.earSide)
            publish(context, model.caseFile, model.box)
        }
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
        val model = modelFor(state) ?: return null
        val value = model.value(state, key) ?: return null
        val readable = when (key) {
            MAIN_ICON, DEVICE_TYPE -> granted(BASE + model.mainFile)
            UNTETHERED -> granted(BASE + model.leftFile) && granted(BASE + model.rightFile) && granted(BASE + model.caseFile)
            LEFT_ICON, LEFT_LEVEL -> granted(BASE + model.leftFile)
            RIGHT_ICON, RIGHT_LEVEL -> granted(BASE + model.rightFile)
            CASE_ICON, CASE_LEVEL -> granted(BASE + model.caseFile)
            else -> false
        }
        return value.takeIf { readable }
    }

    private fun modelFor(state: EarbudState): Model? {
        val adapter = state.adapter ?: return null
        if (!state.sessionActive || !state.handshakeAccepted || adapter.resolution != AdapterResolution.EXACT_MATCH) {
            return null
        }
        val model = when (adapter.presentationId) {
            HuaweiMiLinkPresentationIds.FREECLIP_2 -> Model.CLIP
            HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5 -> Model.PRO
            HuaweiMiLinkPresentationIds.FREELACE_PRO_2 ->
                Model.LACE.takeIf { HuaweiMiLinkPresentationIds.hasConfirmedCard(adapter) } ?: return null
            else -> return null
        }
        return model.takeIf { adapter.artwork.headset.value == it.artwork }
    }

    fun value(state: EarbudState, key: Int): String? = modelFor(state)?.value(state, key)

    /** Only current protocol fields, never retained case charge or duplicated platform percentages. */
    data class Levels(val left: Int?, val right: Int?, val case: Int?, val whole: Int? = null) {
        val summary: Int? get() = whole ?: listOfNotNull(left, right).minOrNull()
    }

    fun levels(state: EarbudState): Levels? {
        val model = modelFor(state) ?: return null
        if (!state.connected || state.lifecycle.externalControlApp != null ||
            state.adapter?.batterySource != BatterySource.PRIVATE_PROTOCOL
        ) return null
        val battery = state.battery
        if (model == Model.LACE) return battery.overall.percent?.let { Levels(null, null, null, it) }
        if (battery.displayAggregate || (!battery.left.available && !battery.right.available)) return null
        return Levels(battery.left.percent, battery.right.percent, battery.case.percent)
    }

    private fun Model.value(state: EarbudState, key: Int): String? {
        // The generic type also provides a single-image fallback if the split icons are unavailable.
        if (key == MAIN_ICON) return BASE + mainFile
        if (key == DEVICE_TYPE) return "Default"
        if (this == Model.LACE) return null
        val levels = levels(state) ?: return null
        return when (key) {
            UNTETHERED -> "true"
            LEFT_ICON -> BASE + leftFile
            RIGHT_ICON -> BASE + rightFile
            CASE_ICON -> BASE + caseFile
            LEFT_LEVEL -> levels.left?.toString()
            RIGHT_LEVEL -> levels.right?.toString()
            CASE_LEVEL -> levels.case?.toString()
            else -> null
        }
    }
}
