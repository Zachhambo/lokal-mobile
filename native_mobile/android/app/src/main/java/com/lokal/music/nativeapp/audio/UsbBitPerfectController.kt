package com.lokal.music.nativeapp.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import java.util.concurrent.Executor

data class UsbDacInfo(
    val id: Int,
    val name: String,
    val supportsBitPerfectApi: Boolean,
    val bitPerfectRatesHz: List<Int>,
    val bitPerfectBitDepths: List<Int>,
    val allSampleRatesHz: List<Int>
)

data class UsbBitPerfectStatus(
    val active: Boolean = false,
    val verified: Boolean = false,
    val deviceName: String? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val reason: String = "Android OS mixer"
)

/**
 * Verified Android 14+ (API 34+) Bit-Perfect USB DAC controller using Android's official
 * `AudioManager.getSupportedMixerAttributes` / `setPreferredMixerAttributes` API with
 * `MIXER_BEHAVIOR_BIT_PERFECT`.
 *
 * Strictly fail-closed:
 *  - Never reports `verified = true` on API < 34, non-USB routes, lossy codecs, or when any
 *    DSP (EQ, ReplayGain, Crossfade, Skip Silence, Speed != 1.0x) is active.
 *  - Re-verifies `getPreferredMixerAttributes` after setting and listens for revocation events.
 */
class UsbBitPerfectController(
    context: Context,
    private val onRevoked: (String) -> Unit
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { cmd -> mainHandler.post(cmd) }

    private var activeDevice: AudioDeviceInfo? = null
    private var activeAttributes: Any? = null // AudioMixerAttributes on API 34+
    private var activeListener: Any? = null   // AudioManager.OnPreferredMixerAttributesChangedListener on API 34+

    private val mediaAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

    fun enumerateUsbDacs(): List<UsbDacInfo> {
        val am = audioManager ?: return emptyList()
        return runCatching {
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            outputs.filter {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }.map { dev ->
                val rawName = dev.productName?.toString()?.trim().orEmpty()
                val label = rawName.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, ignoreCase = true) }
                    ?: "USB Audio DAC"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val bitPerfectOpts = queryBitPerfectOptions(am, dev)
                    val bpRates = bitPerfectOpts.map { it.format.sampleRate }.filter { it > 0 }.distinct().sorted()
                    val bpDepths = bitPerfectOpts.mapNotNull { encodingToBits(it.format.encoding) }.distinct().sorted()
                    UsbDacInfo(
                        id = dev.id,
                        name = label,
                        supportsBitPerfectApi = bitPerfectOpts.isNotEmpty(),
                        bitPerfectRatesHz = bpRates,
                        bitPerfectBitDepths = bpDepths,
                        allSampleRatesHz = dev.sampleRates.filter { it > 0 }.distinct().sorted()
                    )
                } else {
                    UsbDacInfo(
                        id = dev.id,
                        name = label,
                        supportsBitPerfectApi = false,
                        bitPerfectRatesHz = emptyList(),
                        bitPerfectBitDepths = emptyList(),
                        allSampleRatesHz = dev.sampleRates.filter { it > 0 }.distinct().sorted()
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun configureForTrack(
        controller: Player?,
        sampleRateHz: Int?,
        bitDepth: Int?,
        isLossless: Boolean,
        enabled: Boolean,
        anyDspActive: Boolean
    ): UsbBitPerfectStatus {
        if (!enabled) {
            clear()
            return UsbBitPerfectStatus(reason = "Bit-perfect mode off (Android OS mixer)")
        }
        if (anyDspActive) {
            clear()
            return UsbBitPerfectStatus(reason = "Bypassed: DSP active (EQ, ReplayGain, Crossfade, Skip Silence, or Speed ≠ 1.0×)")
        }
        if (!isLossless) {
            clear()
            return UsbBitPerfectStatus(reason = "Lossy stream — routed via Android OS mixer")
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            clear()
            return UsbBitPerfectStatus(reason = "Requires Android 14+ (API 34) for native bit-perfect USB mixer")
        }
        val am = audioManager ?: run {
            clear()
            return UsbBitPerfectStatus(reason = "AudioManager unavailable")
        }
        val usbDevice = runCatching {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
        }.getOrNull() ?: run {
            clear()
            return UsbBitPerfectStatus(reason = "No USB DAC connected")
        }
        val rate = sampleRateHz ?: 0
        if (rate <= 0) {
            clear()
            return UsbBitPerfectStatus(reason = "Track sample rate unknown — OS mixer fallback")
        }

        return configureApi34(am, usbDevice, rate, bitDepth ?: 16)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun configureApi34(
        am: AudioManager,
        device: AudioDeviceInfo,
        sampleRateHz: Int,
        sourceBits: Int
    ): UsbBitPerfectStatus {
        val label = device.productName?.toString()?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals(Build.MODEL, ignoreCase = true) }
            ?: "USB Audio DAC"
        val minBits = sourceBits.coerceIn(16, 24)
        val candidates = queryBitPerfectOptions(am, device).filter { opt ->
            val fmt = opt.format
            val bits = encodingToBits(fmt.encoding) ?: 0
            fmt.sampleRate == sampleRateHz &&
                fmt.channelMask == AudioFormat.CHANNEL_OUT_STEREO &&
                bits >= minBits
        }.sortedBy { encodingToBits(it.format.encoding) ?: 99 }

        val chosen = candidates.firstOrNull() ?: run {
            clear()
            return UsbBitPerfectStatus(
                deviceName = label,
                reason = "$label does not advertise bit-perfect ${sampleRateHz / 1000.0} kHz / ${minBits}-bit stereo"
            )
        }

        return try {
            unregisterListener(am)
            val ok = am.setPreferredMixerAttributes(mediaAudioAttributes, device, chosen)
            val confirmed = am.getPreferredMixerAttributes(mediaAudioAttributes, device)
            if (!ok || confirmed == null || confirmed.mixerBehavior != AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT ||
                confirmed.format.sampleRate != sampleRateHz
            ) {
                runCatching { am.clearPreferredMixerAttributes(mediaAudioAttributes, device) }
                activeDevice = null
                activeAttributes = null
                return UsbBitPerfectStatus(
                    deviceName = label,
                    reason = "Android declined bit-perfect mixer for $label (${sampleRateHz} Hz)"
                )
            }
            activeDevice = device
            activeAttributes = confirmed
            registerListener(am, device)
            val depth = encodingToBits(confirmed.format.encoding) ?: minBits
            val rateLabel = if (sampleRateHz % 1000 == 0) "${sampleRateHz / 1000} kHz" else "${"%.1f".format(sampleRateHz / 1000.0)} kHz"
            UsbBitPerfectStatus(
                active = true,
                verified = true,
                deviceName = label,
                sampleRateHz = sampleRateHz,
                bitDepth = depth,
                reason = "Verified Bit-Perfect · $rateLabel / ${depth}-bit → $label"
            )
        } catch (t: Throwable) {
            clear()
            UsbBitPerfectStatus(
                deviceName = label,
                reason = "Bit-perfect setup failed: ${t.message ?: "unavailable"}"
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun queryBitPerfectOptions(am: AudioManager, device: AudioDeviceInfo): List<AudioMixerAttributes> {
        return runCatching {
            am.getSupportedMixerAttributes(device).filter {
                it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                    encodingToBits(it.format.encoding) != null
            }
        }.getOrDefault(emptyList())
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerListener(am: AudioManager, device: AudioDeviceInfo) {
        val listener = AudioManager.OnPreferredMixerAttributesChangedListener { attrs, dev, preferred ->
            if (dev.id == device.id && attrs.usage == AudioAttributes.USAGE_MEDIA) {
                if (preferred == null || preferred.mixerBehavior != AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) {
                    activeDevice = null
                    activeAttributes = null
                    unregisterListener(am)
                    onRevoked("Bit-perfect mixer released by Android")
                }
            }
        }
        runCatching {
            am.addOnPreferredMixerAttributesChangedListener(mainExecutor, listener)
            activeListener = listener
        }
    }

    private fun unregisterListener(am: AudioManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            (activeListener as? AudioManager.OnPreferredMixerAttributesChangedListener)?.let { l ->
                runCatching { am.removeOnPreferredMixerAttributesChangedListener(l) }
            }
        }
        activeListener = null
    }

    fun clear() {
        val am = audioManager ?: return
        unregisterListener(am)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activeDevice?.let { dev ->
                runCatching { am.clearPreferredMixerAttributes(mediaAudioAttributes, dev) }
            }
        }
        activeDevice = null
        activeAttributes = null
    }

    fun release() {
        clear()
    }

    private fun encodingToBits(encoding: Int): Int? = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> 16
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
        AudioFormat.ENCODING_PCM_32BIT -> 32
        else -> null
    }
}
