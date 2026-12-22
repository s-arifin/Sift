package dev.sift.mobile

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.media.MediaMetadataRetriever.*
import android.net.Uri
import android.provider.OpenableColumns
import androidx.media3.common.*
import androidx.media3.effect.*
import androidx.media3.transformer.*
import kotlinx.coroutines.*
import java.io.File
import java.util.Locale
import kotlin.math.*

enum class Kind(val label: String) { VIDEO("Video"), PHOTO("Photo"), PDF("PDF"), FILE("File") }
data class Source(
    val uri: Uri, val name: String, val bytes: Long, val kind: Kind,
    val w: Int = 0, val h: Int = 0, val duration: Long = 0, val fps: Float = 0f,
    val thumb: Bitmap? = null, val audio: Boolean = false, val alpha: Boolean = false
) {
    val short get() = min(w,h)
    val rate get() = if (duration > 0) bytes * .008f / duration else 0f
    fun dimensions(o: Options): Pair<Int,Int> {
        val ratio = when (kind) {
            Kind.VIDEO -> min(1f, o.side.toFloat() / short)
            Kind.PHOTO -> o.scale / 100f
            else -> return 0 to 0
        }
        fun fit(n: Int) = if (kind == Kind.VIDEO) (n * ratio / 2).roundToInt().coerceAtLeast(1) * 2
            else (n * ratio).roundToInt().coerceAtLeast(1)
        return fit(w) to fit(h)
    }
}
enum class Format(val ext: String, val mime: String) {
    JPEG("jpg","image/jpeg"), WebP("webp","image/webp"), PNG("png","image/png")
}
data class Options(
    val side: Int = 1080, val mbps: Float = 8f, val hevc: Boolean = false,
    val fps: Int = 0, val muted: Boolean = false,
    val quality: Int = 85, val scale: Int = 100, val format: Format = Format.JPEG,
    val colors: Int = 0, val pdfEdge: Int = 1800, val zip: Int = 6,
    val ultra:Boolean=false, val targetMb:Int=0, val ultraSide:Int=1080
)
fun Source.suggest(o: Options): Options {
    val (x,y) = dimensions(o)
    val frames = if (fps > 0) fps else 30f
    val goal = 8f * x / 1920 * y / 1080 * sqrt((if (o.fps > 0) min(o.fps.toFloat(), frames) else frames) / 30f) * (if(o.hevc) .76f else 1f)
    val limit = if(rate > 0) rate * .76f else 80f
    return o.copy(mbps = (min(goal,limit)*10).roundToInt().coerceIn(2,800)/10f)
}
fun Source.defaults() = when(kind) {
    Kind.VIDEO -> suggest(Options(side = min(short,1080)))
    Kind.PHOTO -> Options(format = if(alpha) Format.WebP else Format.JPEG,
        scale = min(100, (100 * sqrt(photoLimit() / (w.toDouble()*h))).toInt()).coerceAtLeast(1))
    Kind.PDF -> Options(quality=75)
    Kind.FILE -> Options()
}
fun photoLimit() = (Runtime.getRuntime().maxMemory() / 18).coerceIn(5_000_000L, 36_000_000L)
fun bytes(value: Long): String {
    if (value < 0) return "Unknown size"
    if (value < 1000) return "$value B"
    val i = (log10(value.toDouble())/3).toInt().coerceIn(1,4)
    return String.format(Locale.US, "%.1f %s", value/1000.0.pow(i), listOf("B","KB","MB","GB","TB")[i])
}
fun time(ms: Long) = "%d:%02d".format(ms/60000, ms/1000%60)
fun change(a: Long, b: Long): String {
    if (a <= 0) return bytes(b)
    val n = (100.0 * abs(a-b) / a).roundToInt()
    return if(a == b) "Same size" else (if(n==0) "<1" else "$n") + "% " + (if (a>b) "smaller" else "larger")
}
fun Context.readSource(uri: Uri, requested: Kind, thumbnail:Boolean=true): Source {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: requested.label
    var size = -1L
    contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),null,null,null)?.use {
        if (it.moveToFirst()) {
            name = it.getString(0) ?: name
            if (!it.isNull(1)) size = it.getLong(1)
        }
    }
    if (size < 0) size = contentResolver.openFileDescriptor(uri,"r")?.use { it.statSize } ?: -1
    val s = Source(uri,name,size,requested)
    return when(requested) {
        Kind.VIDEO -> MediaMetadataRetriever().use { m ->
            m.setDataSource(this,uri)
            fun n(key: Int) = m.extractMetadata(key)?.toLongOrNull() ?: 0L
            val rot = n(METADATA_KEY_VIDEO_ROTATION)%180 != 0L
            val a = n(METADATA_KEY_VIDEO_WIDTH).toInt()
            val b = n(METADATA_KEY_VIDEO_HEIGHT).toInt()
            val ms = n(METADATA_KEY_DURATION)
            require(a>0 && b>0 && ms>0) { "Choose a playable video." }
            val w = if(rot) b else a
            val h = if(rot) a else b
            val scale = min(1f, 960f/max(w,h))
            s.copy(w=w,h=h,duration=ms,fps=n(METADATA_KEY_VIDEO_FRAME_COUNT)*1000f/ms,
                audio=m.extractMetadata(METADATA_KEY_HAS_AUDIO)=="yes",
                thumb=if(!thumbnail) null else runCatching { m.getScaledFrameAtTime(0, OPTION_CLOSEST_SYNC,(w*scale).roundToInt(),(h*scale).roundToInt()) }.getOrNull())
        }
        Kind.PHOTO -> {
            var w = 0
            var h = 0
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)) { d,info,_ ->
                require(!info.isAnimated) { "Choose a still photo. Animated images are unsupported." }
                w = info.size.width
                h = info.size.height
                val factor = if(thumbnail) min(1f,1440f/max(w,h)) else 0f
                d.setTargetSize(max(1,(w*factor).roundToInt()),max(1,(h*factor).roundToInt()))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val result=s.copy(w=w,h=h,thumb=bitmap.takeIf { thumbnail },alpha=bitmap.hasAlpha())
            if(!thumbnail) bitmap.recycle()
            result
        }
        else -> if(name.endsWith(".pdf",true) || contentResolver.getType(uri)=="application/pdf") s.copy(kind=Kind.PDF) else s
    }
}

@androidx.media3.common.util.UnstableApi
suspend fun Context.convertVideo(s: Source, o: Options, out: File, sample:Boolean=false, progress: (Int)->Unit): ExportResult {
    val plan=s.videoPlan(o)
    val candidates=buildList {
        add(plan)
        if(plan.cbr) add(plan.copy(cbr=false))
        if(o.ultra && plan.hevc) add(plan.copy(hevc=false,cbr=false))
    }
    for((i,candidate) in candidates.withIndex()) {
        currentCoroutineContext().ensureActive()
        try { return encode(s,o,candidate,out,sample,progress) }
        catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            val cause=e.cause as? ExportException
            if(i==candidates.lastIndex || cause?.errorCode !in listOf(
                    ExportException.ERROR_CODE_ENCODER_INIT_FAILED,
                    ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
                    ExportException.ERROR_CODE_ENCODING_FAILED)) throw e
            out.delete()
        }
    }
    error("No suitable encoder.")
}

@androidx.media3.common.util.UnstableApi
private suspend fun Context.encode(s:Source,o:Options,plan:VideoPlan,out:File,sample:Boolean,progress:(Int)->Unit):ExportResult =
    withContext(Dispatchers.Main) {
        val done = CompletableDeferred<ExportResult>()
        val videoSettings=VideoEncoderSettings.Builder().setBitrate(plan.videoBps)
        if(o.ultra) {
            videoSettings.setiFrameIntervalSeconds(5f)
            if(plan.cbr) videoSettings.setBitrateMode(android.media.MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
        }
        val factory = DefaultEncoderFactory.Builder(this@encode)
            .setRequestedVideoEncoderSettings(videoSettings.build())
            .apply {
                if(o.ultra && plan.audioBps>0)
                    setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(plan.audioBps).build())
            }
            .setEnableFallback(true).build()
        val transformer = Transformer.Builder(this@encode)
            .setVideoMimeType(if(plan.hevc) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(factory)
            .addListener(object: Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    done.complete(exportResult)
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    done.completeExceptionally(IllegalStateException("Video export failed (${exportException.errorCodeName}). Try H.264 at a lower resolution.",exportException))
                }
            }).build()
        val effects = mutableListOf<Effect>()
        if (plan.fps > 0 && (s.fps == 0f || s.fps > plan.fps+0.1f))
            effects += FrameDropEffect.createDefaultFrameDropEffect(plan.fps.toFloat())
        if (plan.side < s.short) effects += Presentation.createForShortSide(plan.side)
        val media=MediaItem.Builder().setUri(s.uri)
        if(sample && s.duration>5000) {
            val start=(s.duration-5000)/3
            media.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(start).setEndPositionMs(start+5000).build())
        }
        val input = EditedMediaItem.Builder(media.build())
            .setRemoveAudio(o.muted).setEffects(Effects(emptyList(),effects)).build()
        val holder = ProgressHolder()
        try {
            transformer.start(input,out.absolutePath)
            while(!done.isCompleted) {
                delay(180)
                if(transformer.getProgress(holder)==Transformer.PROGRESS_STATE_AVAILABLE) progress(holder.progress)
            }
            done.await()
        } finally { if (!done.isCompleted) transformer.cancel() }
    }
