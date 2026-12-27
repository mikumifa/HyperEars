package dev.hyperears.hook

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isNotEmpty
import dev.hyperears.bridge.HeadsetSettingsNavigator
import dev.hyperears.bridge.ModuleRuntimeGate
import dev.hyperears.integration.ControlOwnership
import dev.hyperears.integration.EarbudBattery
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import dev.hyperears.integration.MiLinkCardPresentationId
import dev.hyperears.settings.ModuleSettingsRuntime
import dev.hyperears.integration.NoiseMode
import dev.hyperears.integration.SonyMiLinkPresentationIds
import dev.hyperears.integration.StandardControlRequest
import kotlin.math.roundToInt

internal object SonyHeadphonesCardAdapter : MediaHeadsetCardAdapter(SonyMiLinkPresentationIds.HEADPHONES)

internal object FreeClip2CardAdapter : MediaHeadsetCardAdapter(
    HuaweiMiLinkPresentationIds.FREECLIP_2, componentBattery = true, noiseRow = false,
)

internal object FreeBudsPro5CardAdapter : MediaHeadsetCardAdapter(
    HuaweiMiLinkPresentationIds.FREEBUDS_PRO_5, componentBattery = true,
)

internal object FreeLacePro2CardAdapter : MediaHeadsetCardAdapter(HuaweiMiLinkPresentationIds.FREELACE_PRO_2)

internal fun EarbudBattery.compactLevels(): String = buildList {
    if (displayAggregate) {
        add("耳机 ${overall.percent}%")
    } else {
        left.percent?.let { add("左 $it%") }
        right.percent?.let { add("右 $it%") }
    }
    case.percent?.let { add("盒 $it%") }
}.joinToString("  ")

/** The basic card provides disconnect, the full card provides battery and volume. */
internal abstract class MediaHeadsetCardAdapter(
    final override val presentationId: MiLinkCardPresentationId,
    private val componentBattery: Boolean = false,
    private val noiseRow: Boolean = true,
) : MiLinkCardAdapter {
    private fun bindLevels(root: View, address: String, env: MiLinkCardEnvironment) =
        HuaweiAncLevelRow.attach(root, address, env, presentationId)

    private val huaweiCard get() = componentBattery || presentationId == HuaweiMiLinkPresentationIds.FREELACE_PRO_2

    private fun fitHuaweiTitle(title: TextView): (() -> Unit)? {
        if (!huaweiCard) return null
        // The two header buttons reduce the space left for a long retail name.
        val originalSize = title.textSize
        val fitTitle = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val space = title.width - title.compoundPaddingLeft - title.compoundPaddingRight
            val measured = title.paint.measureText(title.text.toString())
            if (space > 0 && measured > space && title.textSize > originalSize * 0.75f) {
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                    (title.textSize * (space - 2) / measured).coerceAtLeast(originalSize * 0.75f))
            }
        }
        title.addOnLayoutChangeListener(fitTitle)
        return {
            title.removeOnLayoutChangeListener(fitTitle)
            title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, originalSize)
        }
    }

    private val modes = listOf(
        Triple(NoiseMode.TRANSPARENCY, "headset_transparency_selector", "clear"),
        Triple(NoiseMode.ANC, "headset_noise_cancel_selector", "noise_cancel"),
        Triple(NoiseMode.OFF, "headset_anc_off_selector", "off"),
    )

    internal fun supports(state: EarbudState, address: String, mode: NoiseMode): Boolean {
        val adapter = state.adapter ?: return false
        if (presentationId == HuaweiMiLinkPresentationIds.FREELACE_PRO_2 &&
            (!state.handshakeAccepted || !state.privateChannelConnected ||
                state.lifecycle.controlOwnership != ControlOwnership.MODULE ||
                !HuaweiMiLinkPresentationIds.hasConfirmedCard(adapter))
        ) return false
        return noiseRow && state.address.equals(address, ignoreCase = true) && state.connected &&
            adapter.presentationId == presentationId && adapter.capabilities.noiseControl &&
            mode in adapter.supportedNoiseModes
    }

    override fun bind(root: View, address: String, environment: MiLinkCardEnvironment): MiLinkCardBinding? =
        runCatching {
            if (root.findMiLinkView("circulate_card_btn_disconnect") != null) {
                compact(root, address, environment)
            } else {
                full(root, address, environment)
            }
        }.onFailure { ModuleLog.debug("MiLinkUi", "optional headphone controls unavailable") }.getOrNull()

    @SuppressLint("DiscouragedApi", "InflateParams")
    private fun compact(root: View, address: String, env: MiLinkCardEnvironment): MiLinkCardBinding? {
        val icon = root.findMiLinkView("device_item") as? ImageView ?: return null
        val container = icon.parent as? LinearLayout ?: return null
        val title = root.findMiLinkView("device_name") as? TextView ?: return null
        val header = title.parent as? LinearLayout ?: return null
        if (container.orientation != LinearLayout.VERTICAL || header.orientation != LinearLayout.VERTICAL) return null
        val width = icon.layoutParams.width
        if (width <= 0 || root.resources.configuration.orientation !=
            android.content.res.Configuration.ORIENTATION_PORTRAIT
        ) return null

        // Inflate a detached host layout. Only transplant the verified rows, never attach a
        // second headset controller or synthesize an HFP service to get the larger card.
        fun resource(name: String, type: String) =
            root.resources.getIdentifier(name, type, "com.milink.service").also { require(it != 0) }
        // During inflation layoutParams still belongs to the placeholder ViewStub.
        val height = root.resources.getDimensionPixelSize(resource("circulate_bluetooth_port_height", "dimen"))
        val template = LayoutInflater.from(root.context).inflate(
            resource("circulate_headset_detail_root_layout", "layout"), null,
        )
        val battery = if (componentBattery) TextView(root.context).apply {
            setTextColor(title.textColors)
            textSize = 12f
            setSingleLine()
            setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        } else template.findMiLinkView("single_headset_battery_view") ?: return null
        val setBattery = if (componentBattery) null else
            battery.javaClass.getMethod("setBattery", Int::class.javaObjectType, Boolean::class.javaPrimitiveType)
        val volume = template.findMiLinkView("volume_bar") ?: return null
        val slider = volume.findMiLinkView("volume_row_sliderr") as? SeekBar ?: return null
        val rows = mutableListOf(volume)
        val buttons = if (!noiseRow) emptyMap() else {
            val label = template.findMiLinkView("anc_card_text") ?: return null
            val row = template.findMiLinkView("anc_select_card") as? LinearLayout ?: return null
            if (row.isNotEmpty() || row.javaClass.name != NativeAncModeLayout.SELECT_CARD_CLASS) return null
            val addItem = row.javaClass.declaredMethods.single {
                it.returnType.name == NativeAncModeLayout.SELECT_CARD.itemClassName &&
                    it.parameterTypes.contentEquals(arrayOf(Integer.TYPE, Integer.TYPE))
            }.apply { isAccessible = true }
            rows.addAll(listOf(label, row))
            modes.associate { (mode, selector, text) ->
                val item = addItem.invoke(row, resource(selector, "drawable"),
                    resource("circulate_headset_control_anc_$text", "string")) as View
                item.setOnClickListener {
                    if (supports(env.stateProvider(address), address, mode)) {
                        env.controlSender(address, StandardControlRequest.SetNoiseMode(mode))
                    }
                }
                mode to item
            }
        }
        val controls = LinearLayout(root.context).apply { orientation = LinearLayout.VERTICAL }
        rows.forEach { view ->
            (view.parent as ViewGroup).removeView(view)
            view.visibility = View.VISIBLE
            controls.addView(view)
        }
        fun measureControls(): Int {
            controls.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            return controls.measuredHeight
        }
        val limit = root.resources.displayMetrics.heightPixels - height
        val base = measureControls()
        if (base <= 0 || base > limit) return null
        val spatial = MiLinkSpatialAudio.create(root, address, env, template)?.takeIf {
            controls.addView(it.section)
            if (measureControls() <= limit) true else {
                controls.removeView(it.section)
                false
            }
        }
        val extra = if (spatial == null) base else controls.measuredHeight
        val audio = MiLinkMediaVolume(slider, address) {
            val state = env.stateProvider(address)
            state.sessionActive && state.address.equals(address, true) && state.adapter?.presentationId == presentationId
        }
        (battery.parent as? ViewGroup)?.removeView(battery)
        header.addView(battery)
        container.addView(controls, container.indexOfChild(icon) + 1,
            LinearLayout.LayoutParams(width, extra).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val expanded = height + extra
        root.layoutParams = root.layoutParams.apply { this.height = expanded }
        // The basic card's stock listener goes directly to system Bluetooth settings.
        val settings = if (huaweiCard) root.findMiLinkView("circulate_bluetooth_card_more_setting") else null
        val restoreTitle = fitHuaweiTitle(title)
        // Keep the original button and listener available for host rebinds.
        val replacement = (settings as? android.widget.Button)?.let { original ->
            val parent = original.parent as? ViewGroup ?: return@let null
            val index = parent.indexOfChild(original)
            val copy = template.findMiLinkView("headset_more_settings") as? android.widget.Button ?: return@let null
            (copy.parent as ViewGroup).removeView(copy)
            val visibility = original.visibility
            copy.visibility = visibility
            copy.text = original.text
            copy.setOnClickListener {
                val state = env.stateProvider(address)
                if (!ModuleRuntimeGate.paused && state.sessionActive && state.address.equals(address, true) &&
                    state.adapter?.presentationId == presentationId
                ) {
                    HeadsetSettingsNavigator(root.context).open(address, state, ModuleSettingsRuntime.current.moreSettingsTarget)
                }
            }
            parent.addView(copy, index, original.layoutParams)
            original.visibility = View.GONE
            val restore: () -> Unit = {
                parent.removeView(copy)
                original.visibility = visibility
            }
            restore
        }
        audio.bind()
        spatial?.bind(root)
        val output = MiLinkMediaButton.attach(root.findMiLinkView("circulate_card_btn_disconnect_icon_container"),
            address, env) {
            audio.refresh()
            spatial?.refresh()
        }
        val levels = bindLevels(root, address, env)
        return object : MiLinkCardBinding {
            override val panelHeight: Int = expanded
            override fun render(state: EarbudState) {
                levels?.render(state)
                if (componentBattery) {
                    val reading = state.batteryForDisplay.compactLevels()
                    (battery as TextView).text = reading
                    battery.visibility = if (reading.isEmpty()) View.GONE else View.VISIBLE
                } else {
                    val level = state.battery.overall.percent
                    battery.visibility = if (level == null) View.GONE else View.VISIBLE
                    if (level != null) runCatching { setBattery?.invoke(battery, level, state.battery.overall.charging) }
                }
                buttons.forEach { (mode, button) ->
                    button.isEnabled = supports(state, address, mode)
                    button.alpha = if (button.isEnabled) 1f else 0.5f
                    if (button.isSelected != (state.noiseMode == mode)) button.isSelected = state.noiseMode == mode
                }
                audio.refresh()
                spatial?.refresh()
                output?.refresh()
            }

            override fun unbind() {
                levels?.unbind()
                restoreTitle?.invoke()
                replacement?.invoke()
                audio.unbind()
                output?.unbind()
                spatial?.unbind(root)
                container.removeView(controls)
                header.removeView(battery)
                root.layoutParams = root.layoutParams.apply { this.height = height }
            }
        }
    }

    @SuppressLint("DiscouragedApi")
    private fun full(root: View, address: String, env: MiLinkCardEnvironment): MiLinkCardBinding? {
        val title = root.findMiLinkView("headset_device_name") ?: return null
        val header = title.parent as? LinearLayout ?: return null
        val parent = header.parent as? LinearLayout ?: return null
        if (parent.orientation != LinearLayout.VERTICAL || header.orientation != LinearLayout.VERTICAL) return null
        val controllerField = root.javaClass.declaredFields.singleOrNull {
            it.type.name == "com.miui.circulate.api.protocol.headset.HeadsetServiceController"
        }?.apply { isAccessible = true } ?: return null
        val info = root.javaClass.getDeclaredMethod("getHeadsetInfo").apply { isAccessible = true }
        val disconnect = controllerField.type.getMethod("disconnectBluetoothDevice", info.returnType)
        fun drawable(name: String) = root.resources.getIdentifier(name, "drawable", "com.milink.service")
        val icon = drawable("circulate_bluetooth_disconnect_icon_os4")
        val backgroundId = drawable("circulate_bluetooth_disconnect_icon_bg")
        if (icon == 0 || backgroundId == 0) return null
        val edge = (46 * root.resources.displayMetrics.density).roundToInt()
        val button = ImageButton(root.context).apply {
            setBackgroundResource(backgroundId)
            setImageResource(icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val inset = edge / 4
            setPadding(inset, inset, inset, inset)
            contentDescription = "断开连接"
            setOnClickListener {
                val state = env.stateProvider(address)
                if (ModuleRuntimeGate.paused || !state.sessionActive || !state.address.equals(address, true) ||
                    state.adapter?.presentationId != presentationId
                ) return@setOnClickListener
                val success = runCatching {
                    val service = info.invoke(root) ?: return@runCatching false
                    val current = getObjectField(service, "deviceId") as? String
                    current.equals(address, ignoreCase = true) &&
                        disconnect.invoke(controllerField.get(root), service) == true
                }.getOrDefault(false)
                if (!success) Toast.makeText(context, "无法断开连接", Toast.LENGTH_SHORT).show()
            }
        }
        val row = LinearLayout(root.context).apply { gravity = Gravity.CENTER_VERTICAL }
        val index = parent.indexOfChild(header)
        val originalParams = header.layoutParams
        parent.removeView(header)
        row.addView(header, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(button, edge, edge)
        parent.addView(row, index, originalParams)
        val settings = root.findMiLinkView("headset_more_settings")
        val content = settings?.parent as? LinearLayout
        val spatial = if (content?.orientation == LinearLayout.VERTICAL) {
            MiLinkSpatialAudio.create(root, address, env)?.also {
                content.addView(it.section, content.indexOfChild(settings))
                it.bind(root)
            }
        } else null
        val restoreTitle = (title as? TextView)?.let(::fitHuaweiTitle)
        val output = MiLinkMediaButton.attach(button, address, env) { spatial?.refresh() }
        val levels = bindLevels(root, address, env)
        return object : MiLinkCardBinding {
            override fun render(state: EarbudState) {
                levels?.render(state)
                button.isEnabled = state.sessionActive && state.address.equals(address, ignoreCase = true)
                output?.refresh()
                spatial?.refresh()
            }

            override fun unbind() {
                levels?.unbind()
                output?.unbind()
                spatial?.unbind(root)
                restoreTitle?.invoke()
                if (row.parent !== parent || header.parent !== row) return
                row.removeView(header)
                parent.removeView(row)
                parent.addView(header, index.coerceAtMost(parent.childCount), originalParams)
            }
        }
    }
}
