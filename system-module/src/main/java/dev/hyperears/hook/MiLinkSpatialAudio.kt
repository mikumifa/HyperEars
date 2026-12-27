package dev.hyperears.hook

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.Spatializer
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.allViews
import androidx.core.view.isEmpty
import dev.hyperears.bridge.ModuleRuntimeGate
import dev.hyperears.bridge.ProcessStateStore
import dev.hyperears.integration.SonyAdapterRegistry
import dev.hyperears.integration.SonyMiLinkPresentationIds
import dev.hyperears.integration.HuaweiMiLinkPresentationIds
import java.lang.ref.WeakReference
import java.util.WeakHashMap

internal enum class SpatialMode { IMMERSIVE, TRACKING, OFF }

internal data class SpatialReadback(val enabled: Boolean, val tracker: HeadTrackerState?) {
    val waitingForTracking get() = enabled && tracker?.enabled == true && !tracker.active
    val mode: SpatialMode get() = when {
        !enabled -> SpatialMode.OFF
        tracker?.enabled == true -> SpatialMode.TRACKING
        else -> SpatialMode.IMMERSIVE
    }
}

/** A Xiaomi headset's tracking command must never be sent to a Sony device. */
internal class SpatialEffectControl(
    private val eligible: () -> Boolean,
    private val read: () -> Boolean,
    private val write: (Boolean) -> Unit,
    private val tracker: () -> HeadTrackerState? = { null },
    private val setTracker: (Boolean) -> Unit = { error("no tracker") },
) {
    fun current(): SpatialReadback? = runCatching {
        if (eligible()) SpatialReadback(read(), tracker()) else null
    }.getOrNull()

    fun select(mode: SpatialMode): Boolean = runCatching {
        val current = current() ?: return false
        val tracking = mode == SpatialMode.TRACKING
        if (tracking && current.tracker == null) return false
        val enabled = mode != SpatialMode.OFF
        if (!enabled && current.enabled && current.tracker?.enabled == true) {
            if (!eligible() || tracker() == null) return false
            setTracker(false)
        }
        if (current.enabled != enabled) {
            if (!eligible()) return false
            write(enabled)
        }
        if (enabled && current.tracker != null && (current.tracker.enabled != tracking ||
                tracking && !current.tracker.active)) {
            if (!eligible() || tracker() == null) return false
            setTracker(tracking)
        }
        true
    }.getOrDefault(false)
}

/** Same HyperOS service and effect as MiLink's phone-side VolumeController. */
private class PhoneSpatialEffect(context: Context) {
    // Vendor extension on the HyperOS boot class path. A missing API skips only this optional row.
    @SuppressLint("PrivateApi")
    private val type = Class.forName("android.media.audiofx.AudioEffectCenter")
    private val effect = type.getField("EFFECT_SPATIAL_AUDIO").get(null) as String
    private val center = requireNotNull(type.getMethod("getInstance", Context::class.java)
        .invoke(null, context.applicationContext))
    private val available = type.getMethod("isEffectAvailable", String::class.java)
    private val active = type.getMethod("isEffectActive", String::class.java)
    private val setActive = type.getMethod("setEffectActive", String::class.java, Boolean::class.javaPrimitiveType)

    init {
        require(type.getMethod("isEffectSupported", String::class.java).invoke(center, effect) == true)
    }

    fun available() = available.invoke(center, effect) == true
    fun read() = active.invoke(center, effect) as Boolean
    fun write(enabled: Boolean) { setActive.invoke(center, effect, enabled) }
}

internal class MiLinkSpatialAudio private constructor(
    val section: LinearLayout,
    private val title: TextView,
    private val routed: () -> Boolean,
    private val buttons: Map<SpatialMode, View>,
    private val control: SpatialEffectControl,
    private val canStartTracking: Boolean,
    private val nativeRow: View?,
    private val huawei: HuaweiSpatialControl?,
) {
    private val context = section.context
    private val spatialLabel = if (huawei == null) null else
        buttons[SpatialMode.IMMERSIVE]?.allViews?.filterIsInstance<TextView>()?.firstOrNull()
    private val originalLabel = spatialLabel?.text
    private var earbudRow = false
    // AudioEffectCenter can acknowledge a write before isEffectActive changes. Do not block MiLink.
    private val phoneReadback = object : Runnable {
        override fun run() {
            val controller = huawei ?: return
            if (!bound || !section.isShown || !controller.waitingForPhone) {
                controller.cancelWait()
                return
            }
            if (controller.advance()) scheduleHuaweiReadback()
            refresh()
        }
    }
    private val phoneTimeout = Runnable {
        section.removeCallbacks(phoneReadback)
        if (bound && section.isShown && huawei?.waitingForPhone == true) {
            Toast.makeText(context, "手机沉浸声未关闭，请重试", Toast.LENGTH_SHORT).show()
        }
        huawei?.cancelWait()
        refresh()
    }
    private val earbudTimeout = Runnable {
        if (huawei?.status()?.pending == true && bound && section.isShown) {
            Toast.makeText(context, "耳机未确认空间音频模式", Toast.LENGTH_SHORT).show()
        }
        huawei?.cancelWait()
        refresh()
    }
    private val titleText = title.text
    private var bound = false
    private var registered = false
    private var awaitingSensor = false
    private val availability = Spatializer.OnHeadTrackerAvailableListener { _, available ->
        if (available) finishTrackingRequest()
        refresh()
    }
    private var observed: Spatializer? = null
    private val playback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: List<AudioPlaybackConfiguration>) {
            // Playback can start or stop the pose controller without changing the selected mode.
            if (bound) scheduleReadback()
        }
    }
    private val updates = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    fun bind(root: View) {
        bound = true
        if (nativeRow != null) {
            fullCards[root] = WeakReference(this)
            reserveHeight(root)
        }
        registered = runCatching {
            context.registerReceiver(updates, IntentFilter().apply {
                addAction("miui.intent.action.ACTION_AUDIO_EFFECT_CHANGED")
                addAction("miui.intent.action.ACTION_AUDIO_EFFECT_REFRESH")
                addAction("android.media.STREAM_DEVICES_CHANGED_ACTION")
                addAction("android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED")
            }, Context.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        if (huawei == null && SpatialMode.TRACKING in buttons) {
            runCatching { context.getSystemService(AudioManager::class.java)?.registerAudioPlaybackCallback(playback, null) }
            observed = runCatching {
                requireNotNull(context.getSystemService(AudioManager::class.java)).spatializer.also {
                    it.addOnHeadTrackerAvailableListener(context.mainExecutor, availability)
                }
            }.getOrNull()
        }
        buttons.forEach { (mode, button) ->
            button.setOnClickListener {
                if (!bound || !section.isShown) return@setOnClickListener
                if (huawei != null) {
                    // Never reinterpret a tap on a phone effect as an earbud request or vice versa.
                    if (earbudRow != huawei.hasReport()) {
                        refresh()
                        return@setOnClickListener
                    }
                    if (earbudRow) {
                        cancelHuaweiCallbacks()
                        if (huawei.select(mode)) {
                            if (huawei.waitingForPhone) section.postDelayed(phoneTimeout, 1600)
                            scheduleHuaweiReadback()
                        } else {
                            Toast.makeText(context, "空间音频切换失败，请重试", Toast.LENGTH_SHORT).show()
                        }
                        refresh()
                        return@setOnClickListener
                    }
                }
                val current = control.current()
                // On this ROM the sensor appears only after the phone effect has started.
                awaitingSensor = mode == SpatialMode.TRACKING && canStartTracking &&
                    current?.enabled == false && current.tracker == null
                if (!control.select(if (awaitingSensor) SpatialMode.IMMERSIVE else mode)) {
                    awaitingSensor = false
                    Toast.makeText(context, "当前媒体输出无法切换空间音频", Toast.LENGTH_SHORT).show()
                }
                section.removeCallbacks(sensorTimeout)
                if (awaitingSensor) section.postDelayed(sensorTimeout, 1500)
                refresh()
                scheduleReadback()
            }
        }
        refresh()
    }

    private fun finishTrackingRequest() {
        if (!awaitingSensor || !bound || !section.isShown) return
        val current = control.current() ?: return
        if (!current.enabled || current.tracker == null) return
        awaitingSensor = false
        section.removeCallbacks(sensorTimeout)
        if (!control.select(SpatialMode.TRACKING)) {
            Toast.makeText(context, "系统未能开启头部追踪", Toast.LENGTH_SHORT).show()
        }
        scheduleReadback()
    }

    private val sensorTimeout = Runnable {
        finishTrackingRequest()
        awaitingSensor = false
        refresh()
    }
    private val readback = Runnable { refresh() }

    private fun scheduleReadback() {
        section.removeCallbacks(readback)
        section.postDelayed(readback, 600)
    }

    private fun cancelHuaweiCallbacks() {
        section.removeCallbacks(phoneReadback)
        section.removeCallbacks(phoneTimeout)
        section.removeCallbacks(earbudTimeout)
    }

    private fun scheduleHuaweiReadback() {
        if (huawei?.waitingForPhone == true) {
            section.postDelayed(phoneReadback, 100)
        } else {
            section.removeCallbacks(phoneTimeout)
            section.postDelayed(earbudTimeout, 2200)
            scheduleReadback()
        }
    }

    private fun refreshHuawei(): Boolean {
        val controller = huawei ?: return false
        earbudRow = controller.hasReport()
        buttons[SpatialMode.TRACKING]?.visibility = if (earbudRow) View.VISIBLE else View.GONE
        spatialLabel?.let {
            val text = if (earbudRow) "固定" else originalLabel
            if (it.text != text) it.text = text
        }
        if (!earbudRow) {
            cancelHuaweiCallbacks()
            controller.cancelWait()
            return false
        }
        val status = controller.status()
        if (status?.pending != true) cancelHuaweiCallbacks()
        val label = when {
            status == null && !runCatching(routed).getOrDefault(false) -> "空间音频 · 请先切换媒体输出"
            status == null -> "空间音频 · 暂不可用"
            controller.waitingForPhone -> "空间音频 · 正在关闭沉浸声"
            status.pending -> "空间音频 · 等待耳机确认"
            else -> "空间音频"
        }
        if (title.text != label) title.text = label
        buttons.forEach { (mode, button) ->
            button.isEnabled = status != null && !status.pending
            button.alpha = if (button.isEnabled || status?.pending == true) 1f else 0.45f
            val selected = status?.mode == mode && !status.phoneActive
            if (button.isSelected != selected) button.isSelected = selected
        }
        return true
    }

    fun refresh() {
        if (!bound || section.visibility != View.VISIBLE) {
            awaitingSensor = false
            cancelHuaweiCallbacks()
            huawei?.cancelWait()
            return
        }
        if (refreshHuawei()) return
        val current = control.current()
        if (current == null) awaitingSensor = false
        val label = when {
            current == null && !runCatching(routed).getOrDefault(false) -> "$titleText · 请先切换媒体输出"
            current == null -> "$titleText · 当前音效不可用"
            awaitingSensor -> "$titleText · 正在连接追踪器"
            current.waitingForTracking -> "$titleText · 已选追踪，等待生效"
            current.enabled && current.tracker?.active == true -> "$titleText · 追踪中"
            current.enabled && current.tracker == null && huawei == null && SpatialMode.TRACKING in buttons ->
                "$titleText · 追踪器不可用"
            else -> titleText
        }
        if (title.text != label) title.text = label
        buttons.forEach { (mode, button) ->
            button.isEnabled = current != null && (mode != SpatialMode.TRACKING ||
                current.tracker != null || !current.enabled && canStartTracking)
            button.alpha = if (button.isEnabled) 1f else 0.45f
            if (button.isSelected != (current?.mode == mode)) button.isSelected = current?.mode == mode
        }
    }

    fun unbind(root: View) {
        bound = false
        cancelHuaweiCallbacks()
        huawei?.cancelWait()
        awaitingSensor = false
        section.removeCallbacks(sensorTimeout)
        section.removeCallbacks(readback)
        if (huawei == null && SpatialMode.TRACKING in buttons) {
            runCatching { context.getSystemService(AudioManager::class.java)?.unregisterAudioPlaybackCallback(playback) }
        }
        if (registered) runCatching { context.unregisterReceiver(updates) }
        runCatching { observed?.removeOnHeadTrackerAvailableListener(availability) }
        observed = null
        buttons.values.forEach { it.setOnClickListener(null) }
        if (nativeRow != null) {
            fullCards.remove(root)
            reserveHeight(root)
        }
        (section.parent as? ViewGroup)?.removeView(section)
    }

    private fun reserveHeight(root: View) {
        runCatching {
            root.javaClass.getMethod("setMiAudioEffectVisible", Boolean::class.javaPrimitiveType)
                .invoke(root, nativeRow?.visibility == View.VISIBLE)
        }
    }

    companion object {
        private val fullCards = WeakHashMap<View, WeakReference<MiLinkSpatialAudio>>()

        /** The host first shows/hides its real row, then tells the panel how much room to reserve. */
        fun showFallback(root: View, nativeVisible: Boolean): Boolean {
            val binding = fullCards[root]?.get() ?: return false
            binding.section.visibility = if (nativeVisible) View.GONE else View.VISIBLE
            if (!nativeVisible) binding.refresh()
            return !nativeVisible
        }

        @SuppressLint("DiscouragedApi", "InflateParams")
        fun create(root: View, address: String, env: MiLinkCardEnvironment, template: View? = null) = runCatching {
            val state = env.stateProvider
            val context = root.context
            val audio = requireNotNull(context.getSystemService(AudioManager::class.java))
            val effect = PhoneSpatialEffect(context)
            fun resource(name: String, type: String) =
                root.resources.getIdentifier(name, type, "com.milink.service").also { require(it != 0) }
            val native = if (template == null) requireNotNull(root.findMiLinkView("mi_audio_effect_select_card")) else null
            val layout = template ?: LayoutInflater.from(context).inflate(
                resource("circulate_headset_detail_root_layout", "layout"), null,
            )
            val title = layout.findMiLinkView("mi_audio_effect_card_text") as TextView
            title.setText(resource("circulate_headset_control_audio_effect_card_title", "string"))
            val row = layout.findMiLinkView("mi_audio_effect_select_card") as LinearLayout
            require(row.isEmpty() && row.javaClass.name == NativeAncModeLayout.SELECT_CARD_CLASS)
            val addItem = row.javaClass.declaredMethods.single {
                it.returnType.name == NativeAncModeLayout.SELECT_CARD.itemClassName &&
                    it.parameterTypes.contentEquals(arrayOf(Integer.TYPE, Integer.TYPE))
            }.apply { isAccessible = true }
            val candidate = state(address).adapter?.let(SonyAdapterRegistry::hasHeadTrackerCandidate) == true
            val tracker = if (candidate) runCatching { MiLinkHeadTracker(audio, address) }.getOrNull() else null
            val huaweiModel = state(address).adapter?.let(HuaweiMiLinkPresentationIds::supportsIndependentSpatial) == true
            val order = if (huaweiModel) {
                listOf(SpatialMode.OFF, SpatialMode.IMMERSIVE, SpatialMode.TRACKING)
            } else SpatialMode.entries.filter { it != SpatialMode.TRACKING || candidate }
            val buttons = order.associateWith {
                val (mode, icon) = when (it) {
                    SpatialMode.IMMERSIVE -> "spatial" to "headset_audio_effect_spatial_selector"
                    SpatialMode.TRACKING -> "head_tracking" to "headset_head_tracking_selector"
                    SpatialMode.OFF -> "off" to "headset_audio_effect_off_selector"
                }
                addItem.invoke(row, resource(icon, "drawable"),
                    resource("circulate_headset_control_mi_audio_effect_$mode", "string")) as View
            }
            val section = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                listOf(title, row).forEach { child ->
                    (child.parent as ViewGroup).removeView(child)
                    child.id = View.NO_ID
                    child.visibility = View.VISIBLE
                    addView(child)
                }
                if (native?.visibility == View.VISIBLE) visibility = View.GONE
            }
            val control = SpatialEffectControl({
                val current = state(address)
                !ModuleRuntimeGate.paused && current.sessionActive && current.address.equals(address, true) &&
                    (current.adapter?.presentationId == SonyMiLinkPresentationIds.HEADPHONES ||
                        current.adapter?.let(HuaweiMiLinkPresentationIds::supportsMediaShortcut) == true) &&
                    native?.visibility != View.VISIBLE && audio.soleMediaOutput(address) != null && effect.available()
            }, effect::read, effect::write, { tracker?.read() }, { requireNotNull(tracker).set(it) })
            val huawei = if (!huaweiModel) null else HuaweiSpatialControl(
                report = { state(address).huaweiSpatialFor(address) },
                eligible = {
                    !ModuleRuntimeGate.paused && native?.visibility != View.VISIBLE &&
                        audio.soleMediaOutput(address) != null
                },
                phoneActive = effect::read,
                disablePhone = { control.select(SpatialMode.OFF) },
                session = { ProcessStateStore.sessionToken(address) },
                send = { env.controlSender(address, it) },
            )
            MiLinkSpatialAudio(section, title, { audio.soleMediaOutput(address) != null }, buttons, control,
                tracker != null, native, huawei)
        }.onFailure { ModuleLog.debug("MiLinkUi", "phone spatial effect unavailable: ${it.javaClass.simpleName}") }.getOrNull()
    }
}
