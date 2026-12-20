package dev.hyperears.hook

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.graphics.withTranslation
import dev.hyperears.bridge.ModuleRuntimeGate
import dev.hyperears.integration.EarbudState
import kotlin.math.roundToInt

/** The button always targets the headset named on this card, never the last connected device. */
internal class MiLinkMediaButton private constructor(
    private val row: LinearLayout,
    private val button: OutputButton,
    private val address: String,
    private val state: (String) -> EarbudState,
    private val adapter: BluetoothAdapter,
    private val platform: MediaOutputApi,
    private val onRouteChanged: () -> Unit,
) : BroadcastReceiver() {
    private var registered = false
    private val readback = Runnable {
        if (button.isAttachedToWindow) {
            refresh()
            onRouteChanged()
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        button.removeCallbacks(readback)
        button.post(readback)
    }

    private fun bind() {
        registered = runCatching {
            row.context.registerReceiver(this, IntentFilter().apply {
                addAction("android.media.STREAM_DEVICES_CHANGED_ACTION")
                addAction("android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED")
            }, Context.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        button.setOnClickListener {
            if (!button.isShown || ModuleRuntimeGate.paused) return@setOnClickListener
            val result = requestMediaOutput(address, state(address),
                active = { platform.active(adapter) }, select = { platform.select(adapter, it) })
            when (result) {
                MediaTapResult.DETAILS -> refresh()
                MediaTapResult.REQUESTED -> {
                    Toast.makeText(row.context, "正在切换媒体输出", Toast.LENGTH_SHORT).show()
                    button.removeCallbacks(readback)
                    button.postDelayed(readback, 600)
                }
                MediaTapResult.FAILED ->
                    Toast.makeText(row.context, "无法切换，请检查媒体音频连接", Toast.LENGTH_SHORT).show()
            }
        }
        refresh()
    }

    fun refresh() {
        val target = runCatching {
            if (ModuleRuntimeGate.paused) MediaTarget.UNAVAILABLE
            else mediaTarget(address, state(address)) { platform.active(adapter) }
        }.getOrDefault(MediaTarget.UNAVAILABLE)
        button.isSelected = target == MediaTarget.CURRENT
        button.isEnabled = target == MediaTarget.AVAILABLE
        button.alpha = if (target == MediaTarget.UNAVAILABLE) 0.45f else 1f
        button.contentDescription = when (target) {
            MediaTarget.AVAILABLE -> "切换媒体输出到此耳机"
            MediaTarget.CURRENT -> "当前媒体输出"
            MediaTarget.UNAVAILABLE -> "暂时无法切换媒体输出"
        }
    }

    fun unbind() {
        if (registered) runCatching { row.context.unregisterReceiver(this) }
        button.removeCallbacks(readback)
        button.setOnClickListener(null)
        row.removeView(button)
    }

    companion object {
        fun attach(disconnect: View?, address: String, env: MiLinkCardEnvironment, changed: () -> Unit) =
            runCatching {
                val row = requireNotNull(disconnect).parent as LinearLayout
                require(row.orientation == LinearLayout.HORIZONTAL)
                val params = disconnect.layoutParams
                require(params.width > 0 && params.height > 0)
                val adapter = requireNotNull(row.context.getSystemService(BluetoothManager::class.java)?.adapter)
                val platform = MediaOutputApi()
                val button = OutputButton(row.context).apply {
                    background = requireNotNull(disconnect.background?.constantState).newDrawable(resources).mutate()
                }
                val binding = MiLinkMediaButton(row, button, address, env.stateProvider, adapter, platform, changed)
                row.addView(button, row.indexOfChild(disconnect), LinearLayout.LayoutParams(params.width, params.height).apply {
                    marginEnd = (10 * row.resources.displayMetrics.density).roundToInt()
                })
                binding.bind()
                binding
            }.onFailure { ModuleLog.debug("MiLinkUi", "optional media button unavailable") }.getOrNull()
    }

    /** Vector headphone outline with an inward arrow, or a check for the confirmed A2DP route. */
    private class OutputButton(context: Context) : ImageButton(context) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val scale = minOf(width, height) / 42f
            canvas.withTranslation(width / 2f, height / 2f) {
                scale(scale, scale)
                drawHeadphones(this)
            }
        }

        private fun drawHeadphones(canvas: Canvas) {
            stroke.color = Color.WHITE
            canvas.drawArc(-9f, -9f, 9f, 9f, 180f, 180f, false, stroke)
            canvas.drawRoundRect(-9f, 0f, -6f, 7f, 1.5f, 1.5f, stroke)
            canvas.drawRoundRect(6f, 0f, 9f, 7f, 1.5f, 1.5f, stroke)
            if (isSelected) {
                stroke.color = Color.rgb(87, 166, 255)
                canvas.drawLine(-3f, 3f, -1f, 5f, stroke)
                canvas.drawLine(-1f, 5f, 3f, 0.5f, stroke)
            } else {
                canvas.drawLine(0f, -4f, 0f, 5f, stroke)
                canvas.drawLine(-3f, 2f, 0f, 5f, stroke)
                canvas.drawLine(0f, 5f, 3f, 2f, stroke)
            }
        }
    }
}
