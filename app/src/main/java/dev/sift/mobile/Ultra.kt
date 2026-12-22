package dev.sift.mobile

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import kotlin.math.*

data class VideoPlan(
    val side:Int, val fps:Int, val hevc:Boolean, val videoBps:Int, val audioBps:Int,
    val cbr:Boolean, val estimate:Long
)

// Media3 prefers hardware encoders. Advertise HEVC only if a hardware encoder
// supports the output dimensions. Encoders generally see portrait video rotated.
private val encoders by lazy {
    runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder } }.getOrDefault(emptyList())
}
private val supportCache=java.util.concurrent.ConcurrentHashMap<String,Boolean>()
private fun supports(hevc:Boolean,w:Int,h:Int,constant:Boolean):Boolean =
    supportCache.getOrPut("$hevc-${max(w,h)}-${min(w,h)}-$constant") {
        val mime=if(hevc) "video/hevc" else "video/avc"
        val all=encoders.filter { it.supportedTypes.contains(mime) }
        val hardware=all.filter { it.isHardwareAccelerated }
        val eligible=if(hevc || hardware.isNotEmpty()) hardware else all
        eligible.any { codec ->
            runCatching {
                val caps=codec.getCapabilitiesForType(mime)
                val video=caps.videoCapabilities ?: return@runCatching false
                val mode=if(constant) MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
                    else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                video.isSizeSupported(max(w,h),min(w,h)) && caps.encoderCapabilities?.isBitrateModeSupported(mode)==true
            }.getOrDefault(false)
        }
    }

fun Source.videoPlan(o:Options):VideoPlan {
    if(!o.ultra) {
        val bps=(o.mbps*1_000_000).roundToInt()
        val sound=if(!o.muted && audio) 160_000 else 0
        return VideoPlan(o.side,o.fps,o.hevc,bps,sound,false,(bps+sound)*duration/8000)
    }
    val side=minOf(o.ultraSide,short,1080)
    val (width,height)=dimensions(o.copy(side=side))
    val hevc=supports(true,width,height,false)
    // Android can override low VBR requests with a much higher bitrate.
    // Use the requested budget where possible, including on software AVC.
    val cbr=supports(hevc,width,height,true)
    return ultraPlan(o,hevc,cbr)
}

internal fun Source.ultraPlan(o:Options,hevc:Boolean,cbr:Boolean):VideoPlan {
    val side=minOf(o.ultraSide,short,1080)
    val (width,height)=dimensions(o.copy(side=side))
    val frameLimit=30
    val effectiveFps=if(fps>0) min(fps,frameLimit.toFloat()) else 30f
    val pixels=width.toDouble()*height/(1920*1080)
    val scale=pixels.pow(.72)*sqrt(effectiveFps/30.0).coerceIn(.65,1.0)
    val autoRate=(if(hevc) 1_800_000 else 2_050_000)*scale
    val sound=if(audio && !o.muted) 96_000 else 0
    val overhead=1.015
    // MB is decimal, duration is ms. Reserve the audio and MP4 overhead first.
    val targetRate=if(o.targetMb>0) o.targetMb*8e9 / duration.coerceAtLeast(1) / overhead - sound else autoRate
    // A size target is a goal. Short clips should not be padded and long clips
    // should not be forced down to nearly zero bits per frame.
    val ceiling=if(o.targetMb>0) autoRate*1.32 else autoRate
    val floor=max(105_000.0,autoRate*.33)
    val sourceLimit=if(bytes>0 && duration>0) bytes*8000.0/duration*.70-sound else ceiling
    val bps=minOf(ceiling,targetRate,sourceLimit).coerceAtLeast(floor).roundToInt()
    val total=((bps+sound)*duration/8000.0*overhead).roundToLong()
    return VideoPlan(side,frameLimit,hevc,bps,sound,cbr,total)
}
