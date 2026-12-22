package dev.sift.mobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlin.math.*

import android.widget.VideoView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File

@Composable fun UltraOptions(shared:Source,sample:Source,o:Options,plans:List<VideoPlan>,change:(Options)->Unit,preview:()->Unit) {
    val batch=plans.size>1
    val plan=remember(sample,o) { sample.videoPlan(o) }
    val codec=when {
        plans.all { it.hevc } -> "HEVC"
        plans.none { it.hevc } -> "H.264"
        else -> "HEVC or H.264"
    }
    Column(Modifier.fillMaxWidth().background(Lilac,RoundedCornerShape(15.dp)).padding(14.dp),
        verticalArrangement=Arrangement.spacedBy(5.dp)) {
        Text("$codec  ·  Up to 30 fps",fontWeight=Semi,color=Purple,fontSize=15.sp)
        Small(if(o.targetMb==0) "Auto adjusts the bitrate for each clip. Fast motion and small text may lose detail."
            else "Sift uses the duration of each video to choose a bitrate. Larger targets keep more detail.",color=Ink)
    }
    Section(if(batch) "Target per video" else "Target size")
    val targets=listOf(0,20,30,50)
    Choices(targets.map { if(it==0) "Auto" else "$it MB" },targets.indexOf(o.targetMb)) {
        change(o.copy(targetMb=targets[it]))
    }
    val over=o.targetMb>0 && plans.any { it.estimate>o.targetMb*1_000_000L*1.02 }
    val low=o.targetMb>0 && plans.any { it.videoBps < 1_050_000 && it.side>=1000 }
    Small(when {
        over -> "This target is very low for the duration. Choose a lower resolution or allow more space."
        low -> "At this bitrate, 720p may look clearer in motion. Try a preview."
        else -> "Sizes are estimates. Short clips may use much less space."
    },color=if(over || low) Color(0xff9B511E) else Muted)
    val sizes=(listOf(min(1080,shared.short))+listOf(720,480,360).filter { it<shared.short }).distinct()
    val (w,h)=sample.dimensions(o.copy(side=plan.side))
    Section(if(batch) "Resolution limit" else "Resolution",if(batch) "No upscaling" else "$w × $h")
    if(sizes.size>1) Choices(sizes.map { "${it}p" },sizes.indexOf(min(o.ultraSide,shared.short))) {
        change(o.copy(ultraSide=sizes[it]))
    }
    if(shared.audio) Toggle("Keep audio",!o.muted) { change(o.copy(muted=!it)) }
    val bitrates=plans.map { it.videoBps }
    val min=bitrates.min()/1e6
    val max=bitrates.max()/1e6
    val range=if(min==max) "%.2f".format(min) else "%.2f–%.2f".format(min,max)
    Small("Video  $range Mbps"+if(plans.any { it.audioBps>0 }) "   ·   AAC 96 kbps" else "")
    OutlinedButton(preview,Modifier.fillMaxWidth().heightIn(min=47.dp),shape=RoundedCornerShape(14.dp)) {
        Icon(Icons.Default.PlayArrow,null,Modifier.size(20.dp))
        Text(if(sample.duration>5000) "Preview 5 seconds" else "Preview compressed clip")
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable fun UltraPreview(s:Source,o:Options,close:()->Unit) {
    val context=LocalContext.current.applicationContext
    var ready by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    LaunchedEffect(s.uri,o) {
        var file:File?=null
        try {
            val sample=File(context.cacheDir,"ultra-sample-${System.nanoTime()}.mp4")
            file=sample
            context.convertVideo(s,o,sample,sample=true) { progress=it }
            ensureActive()
            ready=sample
            awaitCancellation()
        } catch(e:CancellationException) { throw e }
        catch(_:Exception) { error="Preview unavailable. Try a lower resolution." }
        finally { file?.delete() }
    }
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.widthIn(max=580.dp).fillMaxWidth().padding(14.dp),shape=Round,color=Color.White) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(15.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text("Ultra preview",fontSize=19.sp,fontWeight=Bold)
                val sample=ready
                Box(Modifier.fillMaxWidth().heightIn(min=120.dp,max=365.dp).aspectRatio(s.w.toFloat()/s.h)
                    .background(Color.Black),contentAlignment=Alignment.Center) {
                    when {
                        error!=null -> Small(error!!,Modifier.padding(14.dp),Color.White)
                        sample==null -> Column(horizontalAlignment=Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color=Color.White)
                            Small(if(progress>0) "Encoding  $progress%" else "Encoding sample…",Modifier.padding(top=12.dp),Color.White)
                        }
                        else -> AndroidView(factory={ ctx ->
                            VideoView(ctx).apply {
                                setOnPreparedListener { player ->
                                    player.isLooping=true
                                    player.setVolume(0f,0f)
                                    start()
                                }
                                setOnErrorListener { _,_,_ -> error="This player can’t show the preview."; true }
                                setVideoPath(sample.path)
                            }
                        },modifier=Modifier.fillMaxSize(),onRelease={ it.stopPlayback() },update={})
                    }
                }
                Text(s.name,Modifier.fillMaxWidth(),fontSize=13.sp,color=Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(sample!=null && error==null) {
                    Small("Muted preview  ·  ${bytes(sample.length())} for this sample")
                    if(s.duration>5000) {
                        val projected=(sample.length()*(s.duration/5000.0)).roundToLong()
                        Small("About ${bytes(projected)} for this video if the rest compresses like this sample.",color=Ink)
                    }
                }
                Primary(if(sample==null && error==null) "Cancel" else "Back to settings",action=close)
            }
        }
    }
}
