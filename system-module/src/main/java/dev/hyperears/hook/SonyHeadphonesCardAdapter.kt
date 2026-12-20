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
import dev.hyperears.integration.EarbudState
import dev.hyperears.integration.NoiseMode
import dev.hyperears.integration.SonyMiLinkPresentationIds
import dev.hyperears.integration.StandardControlRequest
import kotlin.math.roundToInt

/** The native Bluetooth card has a disconnect action but no ANC row. HeadSetsDetail has the inverse. */
internal object SonyHeadphonesCardAdapter : MiLinkCardAdapter {
    override val presentationId = SonyMiLinkPresentationIds.HEADPHONES
    private val modes = listOf(
        Triple(NoiseMode.TRANSPARENCY, "headset_transparency_selector", "clear"),
        Triple(NoiseMode.ANC, "headset_noise_cancel_selector", "noise_cancel"),
        Triple(NoiseMode.OFF, "headset_anc_off_selector", "off"),
    )

    internal fun supports(state: EarbudState, address: String, mode: NoiseMode): Boolean {
        val adapter = state.adapter ?: return false
        return state.address.equals(address, ignoreCase = true) && state.connected &&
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
        val battery = template.findMiLinkView("single_headset_battery_view") ?: return null
        val setBattery = battery.javaClass.getMethod("setBattery", Int::class.javaObjectType, Boolean::class.javaPrimitiveType)
        val volume = template.findMiLinkView("volume_bar") ?: return null
        val slider = volume.findMiLinkView("volume_row_sliderr") as? SeekBar ?: return null
        val label = template.findMiLinkView("anc_card_text") ?: return null
        val row = template.findMiLinkView("anc_select_card") as? LinearLayout ?: return null
        if (row.isNotEmpty() || row.javaClass.name != NativeAncModeLayout.SELECT_CARD_CLASS) return null
        val addItem = row.javaClass.declaredMethods.single {
            it.returnType.name == NativeAncModeLayout.SELECT_CARD.itemClassName &&
                it.parameterTypes.contentEquals(arrayOf(Integer.TYPE, Integer.TYPE))
        }.apply { isAccessible = true }
        val buttons = modes.associate { (mode, selector, text) ->
            val item = addItem.invoke(row, resource(selector, "drawable"),
                resource("circulate_headset_control_anc_$text", "string")) as View
            item.setOnClickListener {
                if (supports(env.stateProvider(address), address, mode)) {
                    env.controlSender(address, StandardControlRequest.SetNoiseMode(mode))
                }
            }
            mode to item
        }
        val controls = LinearLayout(root.context).apply { orientation = LinearLayout.VERTICAL }
        listOf(volume, label, row).forEach { view ->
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
        val spatial = MiLinkSpatialAudio.create(root, address, env.stateProvider, template)?.takeIf {
            controls.addView(it.section)
            if (measureControls() <= limit) true else {
                controls.removeView(it.section)
                false
            }
        }
        val extra = if (spatial == null) base else controls.measuredHeight
        val audio = MiLinkMediaVolume(slider, address) { env.stateProvider(address).sessionActive }
        (battery.parent as ViewGroup).removeView(battery)
        header.addView(battery)
        container.addView(controls, container.indexOfChild(icon) + 1,
            LinearLayout.LayoutParams(width, extra).apply { gravity = Gravity.CENTER_HORIZONTAL })
        val expanded = height + extra
        root.layoutParams = root.layoutParams.apply { this.height = expanded }
        audio.bind()
        spatial?.bind(root)
        val output = MiLinkMediaButton.attach(root.findMiLinkView("circulate_card_btn_disconnect_icon_container"),
            address, env) {
            audio.refresh()
            spatial?.refresh()
        }
        return object : MiLinkCardBinding {
            override val panelHeight: Int = expanded
            override fun render(state: EarbudState) {
                val level = state.battery.overall.percent
                battery.visibility = if (level == null) View.GONE else View.VISIBLE
                if (level != null) runCatching { setBattery.invoke(battery, level, false) }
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
                if (!state.sessionActive || state.adapter?.presentationId != presentationId) return@setOnClickListener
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
            MiLinkSpatialAudio.create(root, address, env.stateProvider)?.also {
                content.addView(it.section, content.indexOfChild(settings))
                it.bind(root)
            }
        } else null
        val output = MiLinkMediaButton.attach(button, address, env) { spatial?.refresh() }
        return object : MiLinkCardBinding {
            override fun render(state: EarbudState) {
                button.isEnabled = state.sessionActive && state.address.equals(address, ignoreCase = true)
                output?.refresh()
                spatial?.refresh()
            }

            override fun unbind() {
                output?.unbind()
                spatial?.unbind(root)
                if (row.parent !== parent || header.parent !== row) return
                row.removeView(header)
                parent.removeView(row)
                parent.addView(header, index.coerceAtMost(parent.childCount), originalParams)
            }
        }
    }
}
