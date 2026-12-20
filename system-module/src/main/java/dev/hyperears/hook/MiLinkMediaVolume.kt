package dev.hyperears.hook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.widget.SeekBar

private val media by lazy { AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build() }

internal fun AudioManager.soleMediaOutput(address: String): AudioDeviceInfo? =
    getAudioDevicesForAttributes(media).singleOrNull()?.takeIf {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && it.address.equals(address, ignoreCase = true)
    }

/** Only the active media output may change STREAM_MUSIC from a media-only card. */
internal class MiLinkMediaVolume(
    private val bar: SeekBar,
    private val address: String,
    private val active: () -> Boolean,
) : SeekBar.OnSeekBarChangeListener {
    private val context = bar.context
    private val audio = requireNotNull(context.getSystemService(AudioManager::class.java))
    private val stream = AudioManager.STREAM_MUSIC
    private var tracking = false
    private var registered = false
    private val updates = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    private fun routedHere(): Boolean = active() && !audio.isVolumeFixed && audio.soleMediaOutput(address) != null

    fun bind() {
        registered = runCatching {
            context.registerReceiver(updates, IntentFilter().apply {
                addAction("android.media.VOLUME_CHANGED_ACTION")
                addAction("android.media.STREAM_DEVICES_CHANGED_ACTION")
                addAction("android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED")
            }, Context.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        bar.setOnSeekBarChangeListener(this)
        refresh()
    }

    fun refresh() {
        runCatching {
            bar.isEnabled = routedHere()
            if (!tracking) {
                bar.max = audio.getStreamMaxVolume(stream)
                bar.min = audio.getStreamMinVolume(stream)
                bar.progress = if (bar.isEnabled) audio.getStreamVolume(stream) else bar.min
            }
        }.onFailure { bar.isEnabled = false }
        bar.alpha = if (bar.isEnabled) 1f else 0.45f
    }

    override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
        if (!fromUser) return
        runCatching {
            if (routedHere()) audio.setStreamVolume(stream, progress, 0) else refresh()
        }.onFailure { refresh() }
    }

    override fun onStartTrackingTouch(seekBar: SeekBar) { tracking = true }

    override fun onStopTrackingTouch(seekBar: SeekBar) {
        tracking = false
        refresh()
    }

    fun unbind() {
        bar.setOnSeekBarChangeListener(null)
        if (registered) runCatching { context.unregisterReceiver(updates) }
        registered = false
    }
}
