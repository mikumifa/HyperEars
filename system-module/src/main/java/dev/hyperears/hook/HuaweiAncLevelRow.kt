package dev.hyperears.hook

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.PathShape
import android.transition.Fade
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import dev.hyperears.bridge.ModuleRuntimeGate
import dev.hyperears.integration.ControlOwnership
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.FreeBudsPro5AncState
import dev.hyperears.integration.FreeLacePro2AncState
import dev.hyperears.integration.HuaweiAncDepth
import dev.hyperears.integration.MiLinkCardPresentationId
import dev.hyperears.integration.SetFreeLacePro2Level
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import dev.hyperears.integration.NoiseMode
import dev.hyperears.integration.SetFreeBudsPro5Level
import kotlin.math.roundToInt

internal fun EarbudState.huaweiLevelFor(address: String, presentation: MiLinkCardPresentationId): HuaweiAncDepth? {
    val model = adapter ?: return null
    if (!connected || !handshakeAccepted || !privateChannelConnected ||
        lifecycle.controlOwnership != ControlOwnership.MODULE || !this.address.equals(address, true) ||
        model.presentationId != presentation ||
        !HuaweiMiLinkPresentationIds.hasConfirmedCard(model) ||
        !model.capabilities.noiseControl || NoiseMode.ANC !in model.supportedNoiseModes ||
        noiseMode != NoiseMode.ANC
    ) return null
    return when (presentation) {
        HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5 -> features.get<FreeBudsPro5AncState>()?.level
        HuaweiMiLinkPresentationIds.FREELACE_PRO_2 -> features.get<FreeLacePro2AncState>()?.level
        else -> null
    }
}

internal fun HuaweiAncDepth.label(presentation: MiLinkCardPresentationId): String =
    when (this) {
        HuaweiAncDepth.SMART -> if (presentation == HuaweiMiLinkPresentationIds.FREELACE_PRO_2) "智慧动态" else "智慧双擎"
        HuaweiAncDepth.LIGHT -> "轻度"
        HuaweiAncDepth.BALANCED -> "均衡"
        HuaweiAncDepth.DEEP -> "深度"
    }

/** Same-level reports (including the host's second render) must not restart an animation. */
internal enum class LevelChange { NONE, SHOW, UPDATE, HIDE }

internal fun levelChange(previous: HuaweiAncDepth?, next: HuaweiAncDepth?) = when {
    previous == next -> LevelChange.NONE
    next == null -> LevelChange.HIDE
    previous == null -> LevelChange.SHOW
    else -> LevelChange.UPDATE
}

internal class HuaweiAncLevelRow private constructor(
    private val title: TextView,
    private val parent: LinearLayout,
    private val address: String,
    private val env: MiLinkCardEnvironment,
    private val presentation: MiLinkCardPresentationId,
) {
    private val original = title.layoutParams
    private val frame = FrameLayout(title.context)
    private val dark = Color.luminance(title.currentTextColor) > 0.5f
    private val accent = if (dark) 0xFFABCEFF.toInt() else 0xFF135FCC.toInt()
    private var bound = true
    private var shown: HuaweiAncDepth? = null
    private var popup: PopupWindow? = null
    private val trigger = TextView(title.context).apply {
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        setTextColor(accent)
        maxLines = 1
        setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
        compoundDrawablePadding = dp(5)
        setPaddingRelative(0, 0, dp(8), 0)
        visibility = View.INVISIBLE
        alpha = 0f
        setOnClickListener { openMenu() }
    }

    private fun dp(value: Int) = (value * title.resources.displayMetrics.density).roundToInt()

    private fun matchTitleStyle() {
        // MiLink already applied the host's density and font scale.
        if (trigger.textSize != title.textSize) trigger.setTextSize(TypedValue.COMPLEX_UNIT_PX, title.textSize)
        if (trigger.typeface != title.typeface) trigger.typeface = title.typeface
        if (trigger.letterSpacing != title.letterSpacing) trigger.letterSpacing = title.letterSpacing
        if (trigger.textScaleX != title.textScaleX) trigger.textScaleX = title.textScaleX
        if (trigger.includeFontPadding != title.includeFontPadding) trigger.includeFontPadding = title.includeFontPadding
    }

    private fun install() {
        matchTitleStyle()
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            matchTitleStyle()
            // The title has asymmetric margins. Use layout coordinates, excluding any prior translation.
            trigger.translationY = if (title.baseline >= 0 && trigger.baseline >= 0) {
                title.y + title.baseline - trigger.top - trigger.baseline
            } else 0f
        }
        val index = parent.indexOfChild(title)
        parent.removeViewAt(index)
        // The unmodified title and margins measure the frame. The trailing control is measured
        // against that height afterwards, so even the compact card keeps its native geometry.
        frame.addView(title, FrameLayout.LayoutParams(original as ViewGroup.MarginLayoutParams))
        frame.addView(trigger, FrameLayout.LayoutParams(dp(115), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))
        parent.addView(frame, index, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
    }

    private fun liveLevel(): HuaweiAncDepth? {
        if (!bound || ModuleRuntimeGate.paused || !trigger.isAttachedToWindow || !trigger.isShown) return null
        return env.stateProvider(address).huaweiLevelFor(address, presentation)
    }

    private fun openMenu() {
        if (popup != null || trigger.windowToken == null) return
        val current = liveLevel() ?: return
        val context = title.context
        val menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val window = PopupWindow(context).apply {
            contentView = menu
            width = dp(166)
            height = dp(12 + 46 * HuaweiAncDepth.entries.size)
            isFocusable = true
            isOutsideTouchable = true
            elevation = dp(10).toFloat()
            setBackgroundDrawable(GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(if (dark) 0xFF343538.toInt() else Color.WHITE)
            })
            animationStyle = 0
            enterTransition = Fade(Fade.IN).setDuration(FADE_MS)
            exitTransition = Fade(Fade.OUT).setDuration(FADE_MS)
        }
        for (choice in HuaweiAncDepth.entries) {
            val option = TextView(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                typeface = title.typeface
                textSize = 15f
                setPaddingRelative(dp(14), 0, dp(14), 0)
                contentDescription = choice.label(presentation) + "降噪"
                setOnClickListener {
                    if (popup !== window) return@setOnClickListener
                    val confirmed = liveLevel()
                    window.dismiss()
                    if (confirmed != null && confirmed != choice) {
                        val request = when (presentation) {
                            HuaweiMiLinkPresentationIds.FREELACE_PRO_2 -> SetFreeLacePro2Level(choice)
                            HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5 -> SetFreeBudsPro5Level(choice)
                            else -> return@setOnClickListener
                        }
                        env.controlSender(address, request)
                    }
                }
            }
            menu.addView(option, ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
        }
        popup = window
        window.setOnDismissListener {
            if (popup === window) {
                popup = null
                shown?.let(::setLabel)
            }
        }
        highlight(menu, current)
        setLabel(current)
        runCatching {
            // Anchor above the heading and leave the three native mode buttons unobscured.
            window.showAsDropDown(trigger, 0, -trigger.height - window.height, Gravity.END)
        }.onFailure {
            popup = null
            shown?.let(::setLabel)
            ModuleLog.warn("MiLinkUi", "unable to open Pro 5 level menu", it)
        }
    }

    private fun highlight(menu: LinearLayout, current: HuaweiAncDepth) {
        HuaweiAncDepth.entries.forEachIndexed { index, level ->
            val item = menu.getChildAt(index) as TextView
            val selected = level == current
            item.isSelected = selected
            item.text = level.label(presentation)
            val check = if (selected) symbol(18) {
                moveTo(3f, 8f)
                lineTo(6f, 11f)
                lineTo(13f, 4f)
            } else null
            item.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, check, null)
            item.setTextColor(if (selected) accent else if (dark) Color.WHITE else Color.BLACK)
            item.background = if (selected) GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (dark) 0x274C99FF else 0x152568FF)
            } else null
        }
    }

    // Draw status icons separately so glyph availability and baseline do not depend on the host font.
    private fun symbol(size: Int, path: Path.() -> Unit) =
        ShapeDrawable(PathShape(Path().apply(path), 16f, 16f)).apply {
            intrinsicWidth = dp(size)
            intrinsicHeight = dp(size)
            paint.color = accent
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.8f
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.isAntiAlias = true
        }

    private fun setLabel(level: HuaweiAncDepth) {
        val down = popup == null
        val chevron = symbol(14) {
            moveTo(3f, if (down) 6f else 10f)
            lineTo(8f, if (down) 11f else 5f)
            lineTo(13f, if (down) 6f else 10f)
        }
        trigger.text = level.label(presentation)
        trigger.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, chevron, null)
        trigger.contentDescription = "降噪档位，" + level.label(presentation)
    }

    fun render(state: EarbudState) {
        if (!bound) return
        val current = if (ModuleRuntimeGate.paused) null else state.huaweiLevelFor(address, presentation)
        val change = levelChange(shown, current)
        if (change == LevelChange.NONE) return
        shown = current
        trigger.animate().cancel()
        trigger.isEnabled = current != null
        if (current == null) {
            popup?.dismiss()
            trigger.animate().alpha(0f).setDuration(FADE_MS).withEndAction {
                if (shown == null) trigger.visibility = View.INVISIBLE
            }.start()
        } else {
            setLabel(current)
            (popup?.contentView as? LinearLayout)?.let { highlight(it, current) }
            trigger.visibility = View.VISIBLE
            // Never animate the host title or slide the native mode selection for level changes.
            if (change == LevelChange.UPDATE) trigger.alpha = 0.72f
            trigger.animate().alpha(1f).setDuration(FADE_MS).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    fun unbind() {
        bound = false
        trigger.animate().cancel()
        trigger.setOnClickListener(null)
        popup?.apply {
            setOnDismissListener(null)
            exitTransition = null
            dismiss()
        }
        popup = null
        val index = parent.indexOfChild(frame)
        if (index < 0 || title.parent !== frame) return
        frame.removeView(title)
        parent.removeViewAt(index)
        parent.addView(title, index, original)
    }

    companion object {
        private const val FADE_MS = 140L

        fun attach(
            root: View, address: String, env: MiLinkCardEnvironment, presentation: MiLinkCardPresentationId,
        ): HuaweiAncLevelRow? {
            if (presentation != HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5 &&
                presentation != HuaweiMiLinkPresentationIds.FREELACE_PRO_2
            ) return null
            val title = root.findMiLinkView("anc_card_text") as? TextView ?: return null
            val parent = title.parent as? LinearLayout ?: return null
            if (parent.orientation != LinearLayout.VERTICAL || title.layoutParams !is LinearLayout.LayoutParams ||
                root.findMiLinkView("anc_select_card")?.parent !== parent
            ) return null
            return HuaweiAncLevelRow(title, parent, address, env, presentation).also { it.install() }
        }
    }
}
