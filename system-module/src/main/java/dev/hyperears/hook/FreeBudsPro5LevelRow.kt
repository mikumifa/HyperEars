package dev.hyperears.hook

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.hyperears.bridge.ModuleRuntimeGate
import dev.hyperears.integration.ControlOwnership
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.FreeBudsPro5AncState
import dev.hyperears.integration.FreeBudsPro5Level
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import dev.hyperears.integration.NoiseMode
import dev.hyperears.integration.SetFreeBudsPro5Level
import kotlin.math.roundToInt

internal fun EarbudState.pro5LevelFor(address: String): FreeBudsPro5Level? {
    val model = adapter ?: return null
    if (!connected || !handshakeAccepted || !privateChannelConnected ||
        lifecycle.controlOwnership != ControlOwnership.MODULE || !this.address.equals(address, true) ||
        model.presentationId != HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5 ||
        !HuaweiMiLinkPresentationIds.hasConfirmedCard(model) ||
        !model.capabilities.noiseControl || NoiseMode.ANC !in model.supportedNoiseModes ||
        noiseMode != NoiseMode.ANC
    ) return null
    return features.get<FreeBudsPro5AncState>()?.level
}

/**
 * Borrow the native title's space (including its vertical margins). The stock mode row, scroll
 * bounds and compact panel measurement stay intact. The title still determines the exact height.
 */
internal class FreeBudsPro5LevelRow private constructor(
    private val title: TextView,
    private val parent: LinearLayout,
    private val address: String,
    private val env: MiLinkCardEnvironment,
) {
    private val original = title.layoutParams
    private val alpha = title.alpha
    private val accessibility = title.importantForAccessibility
    private val frame = FrameLayout(title.context)
    private val choices = LinearLayout(title.context).apply {
        orientation = LinearLayout.HORIZONTAL
        visibility = View.GONE
    }
    private val gap = (2 * title.resources.displayMetrics.density).roundToInt()
    private var bound = true
    private val buttons = FreeBudsPro5Level.entries.associateWith { level ->
        val name = when (level) {
            FreeBudsPro5Level.SMART -> "智慧双擎"
            FreeBudsPro5Level.LIGHT -> "轻度"
            FreeBudsPro5Level.BALANCED -> "均衡"
            FreeBudsPro5Level.DEEP -> "深度"
        }
        TextView(title.context).apply {
            text = name
            contentDescription = "${name}降噪"
            gravity = Gravity.CENTER
            typeface = title.typeface
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, TypedValue.COMPLEX_UNIT_SP)
            setOnClickListener {
                if (!bound || ModuleRuntimeGate.paused || !isShown) return@setOnClickListener
                val current = env.stateProvider(address).pro5LevelFor(address) ?: return@setOnClickListener
                if (current != level) env.controlSender(address, SetFreeBudsPro5Level(level))
            }
            choices.addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT,
                if (level == FreeBudsPro5Level.SMART) 1.5f else 1f).apply {
                setMargins(gap, gap * 2, gap, gap * 2)
            })
        }
    }

    private fun install() {
        val index = parent.indexOfChild(title)
        parent.removeViewAt(index)
        frame.addView(title, FrameLayout.LayoutParams(original as ViewGroup.MarginLayoutParams))
        frame.addView(choices, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        parent.addView(frame, index, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
    }

    fun render(state: EarbudState) {
        if (!bound) return
        val current = if (ModuleRuntimeGate.paused) null else state.pro5LevelFor(address)
        title.alpha = if (current == null) alpha else 0f
        title.importantForAccessibility = if (current == null) accessibility else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        choices.visibility = if (current == null) View.GONE else View.VISIBLE
        if (current == null) return
        // Do not paint a requested value on click or ACK. Only a new 2B 2A report can move selection.
        val lightText = Color.luminance(title.currentTextColor) > 0.5f
        for ((level, button) in buttons) {
            val selected = level == current
            if (button.background != null && button.isSelected == selected) continue
            button.isSelected = selected
            val ink = if (lightText) Color.WHITE else Color.BLACK
            button.setTextColor(if (selected) Color.rgb(30, 98, 222) else ink)
            button.background = GradientDrawable().apply {
                cornerRadius = 1000f
                setColor(if (selected) Color.WHITE else if (lightText) 0x25FFFFFF else 0x10000000)
            }
        }
    }

    fun unbind() {
        bound = false
        buttons.values.forEach { it.setOnClickListener(null) }
        title.alpha = alpha
        title.importantForAccessibility = accessibility
        val index = parent.indexOfChild(frame)
        if (index < 0 || title.parent !== frame) return
        frame.removeView(title)
        parent.removeViewAt(index)
        parent.addView(title, index, original)
    }

    companion object {
        fun attach(root: View, address: String, env: MiLinkCardEnvironment): FreeBudsPro5LevelRow? {
            val title = root.findMiLinkView("anc_card_text") as? TextView ?: return null
            val parent = title.parent as? LinearLayout ?: return null
            if (parent.orientation != LinearLayout.VERTICAL || title.layoutParams !is LinearLayout.LayoutParams ||
                root.findMiLinkView("anc_select_card")?.parent !== parent
            ) return null
            return FreeBudsPro5LevelRow(title, parent, address, env).also { it.install() }
        }
    }
}
