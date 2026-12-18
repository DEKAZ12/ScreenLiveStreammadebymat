package com.cath.screencast.model

import android.media.MediaCodecInfo
import android.os.Build

object DeviceUtils {
    val isQuestDevice: Boolean
        get() {
            val model = Build.MODEL ?: ""
            val manufacturer = Build.MANUFACTURER ?: ""
            return manufacturer.equals("Oculus", ignoreCase = true) ||
                   manufacturer.equals("Meta", ignoreCase = true) ||
                   model.contains("Quest", ignoreCase = true)
        }
}

enum class VideoCodec(val displayName: String, val mimeType: String) {
    H264("H.264 / AVC", "video/avc"),
    H265("H.265 / HEVC (پیشنهادی)", "video/hevc")
}

enum class EyeCrop(val displayName: String, val sysPropValue: Int) {
    BOTH("دوچشمی", 2),
    LEFT("چشم چپ", 0),
    RIGHT("چشم راست", 1)
}

data class VideoResolution(val displayName: String, val width: Int, val height: Int, val category: String = "") {
    companion object {
        val DEFAULT = VideoResolution("اندازه اصلی 100%", 0, 0, "")
    }
}

enum class BitrateMode(val displayName: String, val modeInt: Int) {
    CBR("CBR بیت‌ریت ثابت (شبکه پایدار)", MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR),
    VBR("VBR بیت‌ریت متغیر (کم‌مصرف)", MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR),
    CQ("CQ کیفیت ثابت (تصویر پایدار)", MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)
}

enum class TransportProtocol(val displayName: String) {
    TCP("TCP (کم‌افت بسته)"),
    UDP("UDP (با FEC، کم‌تأخیر)")
}

data class StreamConfig(
    val codec: VideoCodec = VideoCodec.H265,
    val bitrateKbps: Int = 16000, // 16 Mbps default
    val bitrateMode: BitrateMode = BitrateMode.VBR, // VBR default
    val frameRate: Int = 0, // 0 = Match Native (72/90/120 FPS)
    val eyeCrop: EyeCrop = EyeCrop.RIGHT, // پیش‌فرض: تک‌چشمی (چشم راست)
    val resolution: VideoResolution = VideoResolution.DEFAULT,
    val targetIp: String = "192.168.1.100",
    val targetPort: Int = 8888,
    val autoDiscover: Boolean = true,
    val protocol: TransportProtocol = TransportProtocol.UDP
)

data class EncoderCapabilities(
    val encoderName: String,
    val isHardwareAccelerated: Boolean,
    val minWidth: Int,
    val maxWidth: Int,
    val minHeight: Int,
    val maxHeight: Int,
    val minBitrate: Int,
    val maxBitrate: Int,
    val maxFrameRate: Int,
    val supportedBitrateModes: List<BitrateMode>
) {
    companion object {
        private val cache = java.util.concurrent.ConcurrentHashMap<Pair<VideoCodec, BitrateMode>, EncoderCapabilities>()

        fun query(codec: VideoCodec, bitrateMode: BitrateMode): EncoderCapabilities {
            return cache.getOrPut(codec to bitrateMode) {
                queryInternal(codec, bitrateMode)
            }
        }

        private fun queryInternal(codec: VideoCodec, bitrateMode: BitrateMode): EncoderCapabilities {
            val mimeType = codec.mimeType
            var selectedInfo: MediaCodecInfo? = null

            try {
                val codecList = android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS)
                
                // 1. If CQ, try to find the specialized CQ encoder first
                if (bitrateMode == BitrateMode.CQ) {
                    for (info in codecList.codecInfos) {
                        if (!info.isEncoder) continue
                        if (info.name.endsWith(".cq", ignoreCase = true)) {
                            val supported = info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
                            if (supported) {
                                selectedInfo = info
                                break
                            }
                        }
                    }
                }
                
                // 2. If not found or not CQ, get the default encoder for the mime type
                if (selectedInfo == null) {
                    for (info in codecList.codecInfos) {
                        if (!info.isEncoder) continue
                        val supported = info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }
                        if (supported) {
                            selectedInfo = info
                            break
                        }
                    }
                }
            } catch (e: Exception) {
                // Safe fallback
            }

            if (selectedInfo == null) {
                return EncoderCapabilities(
                    encoderName = "انکودر پیش‌فرض",
                    isHardwareAccelerated = true,
                    minWidth = 128,
                    maxWidth = 4096,
                    minHeight = 128,
                    maxHeight = 4096,
                    minBitrate = 500 * 1000,
                    maxBitrate = 40 * 1000 * 1000,
                    maxFrameRate = 120,
                    supportedBitrateModes = listOf(BitrateMode.VBR, BitrateMode.CBR, BitrateMode.CQ)
                )
            }

            val name = selectedInfo.name
            val isHW = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                selectedInfo.isHardwareAccelerated
            } else {
                !name.startsWith("OMX.google.", ignoreCase = true) && !name.startsWith("c2.android.", ignoreCase = true)
            }

            var minW = 128
            var maxW = 1920
            var minH = 128
            var maxH = 1080
            var minB = 500000
            var maxB = 40000000
            var maxFps = 120
            val supportedModes = mutableListOf<BitrateMode>()

            try {
                val caps = selectedInfo.getCapabilitiesForType(mimeType)
                val videoCaps = caps.videoCapabilities
                if (videoCaps != null) {
                    minW = videoCaps.supportedWidths.lower
                    maxW = videoCaps.supportedWidths.upper
                    minH = videoCaps.supportedHeights.lower
                    maxH = videoCaps.supportedHeights.upper
                    
                    val bitrateRange = videoCaps.bitrateRange
                    if (bitrateRange != null) {
                        minB = bitrateRange.lower
                        maxB = bitrateRange.upper
                    }
                    
                    val fpsRange = videoCaps.supportedFrameRates
                    if (fpsRange != null) {
                        maxFps = fpsRange.upper
                    }
                }

                val encCaps = caps.encoderCapabilities
                if (encCaps != null) {
                    if (encCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)) {
                        supportedModes.add(BitrateMode.VBR)
                    }
                    if (encCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)) {
                        supportedModes.add(BitrateMode.CBR)
                    }
                    if (encCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)) {
                        supportedModes.add(BitrateMode.CQ)
                    }
                } else {
                    supportedModes.add(BitrateMode.VBR)
                    supportedModes.add(BitrateMode.CBR)
                }
            } catch (e: Exception) {
                supportedModes.add(BitrateMode.VBR)
                supportedModes.add(BitrateMode.CBR)
            }

            return EncoderCapabilities(
                encoderName = name,
                isHardwareAccelerated = isHW,
                minWidth = minW,
                maxWidth = maxW,
                minHeight = minH,
                maxHeight = maxH,
                minBitrate = minB,
                maxBitrate = maxB,
                maxFrameRate = maxFps,
                supportedBitrateModes = if (supportedModes.isEmpty()) listOf(BitrateMode.VBR, BitrateMode.CBR) else supportedModes
            )
        }
    }
}

data class ReceiverConfig(
    val listenPort: Int = 8888,
    val autoAnnounce: Boolean = true,
    val lowLatencyMode: Boolean = false,
    val jitterBufferMs: Int = 2000,
    val protocol: TransportProtocol = TransportProtocol.UDP
)

data class StreamStats(
    val isStreaming: Boolean = false,
    val isReceiving: Boolean = false,
    val fps: Float = 0f,
    val bitrateMbps: Float = 0f,
    val latencyMs: Long = 0,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val codecName: String = "",
    val totalFrames: Long = 0,
    val droppedFrames: Long = 0,
    val packetLossPercent: Float = 0f,
    val lossTimeoutPercent: Float = 0f,
    val lossEvictedPercent: Float = 0f,
    val lossNetworkPercent: Float = 0f,
    val inFlightBytes: Long = 0,
    val statsTimestampMs: Long = 0,
    val rttMs: Int = 0,
    val isTimeoutCounting: Boolean = false,
    val timeoutRemainingSec: Int = 0
)

data class DiscoveredDevice(
    val deviceName: String,
    val ipAddress: String,
    val port: Int,
    val protocol: TransportProtocol = TransportProtocol.UDP,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val pingMs: Int = 5
)
