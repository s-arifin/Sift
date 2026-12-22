package dev.sift.mobile

import android.content.*
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlin.math.*

import android.graphics.Bitmap
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*

@Composable fun Editor(vm:Studio,back:()->Unit,go:()->Unit) {
    val s=vm.source ?: return
    val o=vm.options
    val photo=s.kind==Kind.PHOTO
    val video=s.kind==Kind.VIDEO
    val result=vm.preview
    val batch=vm.batch
    val files=vm.inputs
    val shared=remember(files) { files.sharedSource() }
    val total=remember(files) { if(files.any { it.bytes<0 }) -1L else files.sumOf { it.bytes } }
    val videoPlans=remember(files,o) {
        if(video) files.map { it.videoPlan(o) } else emptyList()
    }
    var review by remember { mutableStateOf(false) }
    var sample by remember(s.uri,o) { mutableStateOf(false) }
    if(sample) UltraPreview(s,o) { sample=false }
    if(review) Review(files,s,close={ review=false }) { items,sample ->
        review=false
        vm.review(items,sample)
    }
    val output=when(s.kind) {
        Kind.PHOTO -> if(vm.preparing) null else result?.file?.length()
        Kind.VIDEO -> videoPlans.sumOf { it.estimate }
        else -> null
    }
    Column(Modifier.fillMaxSize()) {
        Top(if(batch) "Batch compression" else when(s.kind) { Kind.FILE -> "Create ZIP"; else -> "Compress ${s.kind.label.lowercase()}" },back) {
            TextButton(onClick={vm.change(shared.defaults())}) { Text("Reset") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=19.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            if(batch) {
                Row(Modifier.fillMaxWidth().clip(Round).background(Lilac).clickable { review=true }.padding(horizontal=16.dp,vertical=13.dp),verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${files.size} ${if(photo) "photos" else "videos"}  ·  ${bytes(total)}",fontWeight=Semi)
                        Small("These settings apply to all files.")
                    }
                    Text("Review",color=Purple,fontWeight=Semi,fontSize=14.sp)
                    Icon(Icons.Default.KeyboardArrowRight,null,tint=Purple)
                }
            }
            if(photo || video) {
                Box(Modifier.fillMaxWidth().height(if(batch) 175.dp else if(photo) 242.dp else 176.dp).clip(Round).background(Color(0xff171828)),contentAlignment=Alignment.Center) {
                    if(photo && result!=null) Compare(s.thumb!!,result.bitmap)
                    else s.thumb?.let { Image(it.asImageBitmap(),s.name,Modifier.fillMaxSize(),contentScale=ContentScale.Fit) }
                    if(video) {
                        val ctx=LocalContext.current
                        IconButton({
                            try { ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(s.uri,"video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                            catch(_:Exception) { Toast.makeText(ctx,"No video player available",Toast.LENGTH_SHORT).show() }
                        },Modifier.background(Color.Black.copy(.46f),CircleShape)) {
                            Icon(Icons.Default.PlayArrow,"Play original",tint=Color.White)
                        }
                        BadgeText(time(s.duration),Modifier.align(Alignment.BottomEnd).padding(10.dp))
                        if(o.ultra) {
                            Button({ sample=true },Modifier.align(Alignment.BottomStart).padding(start=9.dp,bottom=4.dp),
                                shape=RoundedCornerShape(13.dp),contentPadding=PaddingValues(horizontal=13.dp,vertical=6.dp),
                                colors=ButtonDefaults.buttonColors(containerColor=Color.White,contentColor=Purple)) {
                                Text("Preview Ultra",fontSize=13.sp,fontWeight=Semi)
                            }
                        }
                    }
                    if(vm.preparing) CircularProgressIndicator(Modifier.align(Alignment.TopCenter).padding(13.dp).size(19.dp),color=Color.White,strokeWidth=2.dp)
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically) {
                if(!photo && !video) Art(s.kind,Modifier.size(64.dp).padding(end=8.dp))
                Column(Modifier.weight(1f)) {
                    Text((if(batch) "Preview  ·  " else "")+s.name,fontWeight=Semi,maxLines=1,overflow=TextOverflow.Ellipsis)
                    val dimensions=if(s.w>0) "  ·  ${s.w} × ${s.h}" else ""
                    val frames=if(s.fps>0) "  ·  ${s.fps.roundToInt()} fps" else ""
                    Small(bytes(s.bytes)+dimensions+frames)
                }
            }
            Column(Modifier.fillMaxWidth().clip(Round).background(Color.White).padding(17.dp),verticalArrangement=Arrangement.spacedBy(15.dp)) {
                when(s.kind) {
                    Kind.VIDEO -> {
                        Section("Compression")
                        Choices(listOf("Standard","Ultra"),if(o.ultra) 1 else 0) { mode ->
                            vm.change(o.copy(ultra=mode==1,ultraSide=if(mode==1 && !o.ultra) min(1080,o.side) else o.ultraSide))
                        }
                        if(o.ultra) UltraOptions(shared,s,o,videoPlans,vm::change) { sample=true }
                        else VideoOptions(shared,o,vm::change,batch)
                    }
                    Kind.PHOTO -> {
                        PhotoOptions(s,o,vm.preview?.count,vm::change,shared.defaults().scale,shared.alpha)
                        ColorCount(s,result,vm.preparing)
                    }
                    Kind.PDF -> {
                        Section("Embedded images")
                        Small("Recompresses images while keeping text and vector graphics. Signed or password-protected PDFs aren’t supported.")
                        Control("Image quality","${o.quality}%",o.quality.toFloat(),20f..95f) { vm.change(o.copy(quality=it.roundToInt())) }
                        Section("Maximum long edge")
                        Choices(listOf("900 px","1400 px","1800 px","2400 px"),listOf(900,1400,1800,2400).indexOf(o.pdfEdge)) { vm.change(o.copy(pdfEdge=listOf(900,1400,1800,2400)[it])) }
                    }
                    Kind.FILE -> {
                        Section("ZIP compression")
                        Choices(listOf("Fast","Balanced","Maximum"),listOf(1,6,9).indexOf(o.zip)) { vm.change(o.copy(zip=listOf(1,6,9)[it])) }
                        Small("Unzip to restore the exact original. Already compressed files, including most Office documents, can stay the same size or get larger.")
                    }
                }
            }
            Row(Modifier.fillMaxWidth().clip(Round).clickable { vm.screen="settings" }.background(Color.White).padding(horizontal=17.dp,vertical=18.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Save to",fontWeight=Semi)
                Text(folderName(vm.tree,s.kind),Modifier.weight(1f).padding(horizontal=10.dp),color=Purple,textAlign=TextAlign.End,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=14.sp)
                Icon(Icons.Default.KeyboardArrowRight,null,Modifier.size(19.dp),tint=Muted)
            }
            Spacer(Modifier.height(4.dp))
        }
        Column(Modifier.fillMaxWidth().background(Color.White).padding(horizontal=19.dp,vertical=12.dp)) {
            if(photo || video) Row(Modifier.fillMaxWidth().padding(bottom=9.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                val before=if(video) total else s.bytes
                val prefix=when { batch && photo -> "Preview only  "; batch -> "Est. total  "; video -> "Estimated "; else -> "Output  " }
                Small(if(output==null) (if(vm.preparing) "Updating preview…" else "Preview unavailable") else prefix+bytes(output),Modifier.weight(1f),color=Ink)
                if(output!=null && before>0) Text(change(before,output),color=if(output<before) Green else Color(0xffAA5224),fontSize=13.sp,fontWeight=Semi)
            }
            Primary(if(batch) "Compress ${files.size} ${if(photo) "photos" else "videos"}" else when(s.kind) { Kind.FILE -> "Create ZIP"; Kind.PHOTO -> "Save photo"; Kind.PDF -> "Compress PDF"; Kind.VIDEO -> "Compress video" },
                !photo || ((result!=null || batch) && !vm.preparing),go)
        }
    }
}
@Composable fun Section(label:String,value:String?=null) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
        Text(label,fontSize=15.sp,fontWeight=Semi)
        if(value!=null) Text(value,color=Purple,fontSize=14.sp,fontWeight=Semi)
    }
}
@Composable fun Control(label:String,value:String,amount:Float,range:ClosedFloatingPointRange<Float>,onChange:(Float)->Unit) {
    Column {
        Section(label,value)
        Slider(amount,onChange,Modifier.fillMaxWidth().semantics { contentDescription=label },valueRange=range,
            colors=SliderDefaults.colors(inactiveTrackColor=Lilac))
    }
}
@Composable fun Choices(labels:List<String>,selected:Int,choose:(Int)->Unit) {
    Row(Modifier.fillMaxWidth().background(Cloud,RoundedCornerShape(14.dp)).padding(4.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
        labels.forEachIndexed { i,label ->
            val active=selected==i
            Box(Modifier.weight(1f).heightIn(min=41.dp).clip(RoundedCornerShape(11.dp)).background(if(active) Purple else Color.Transparent)
                .semantics { this.selected=active }.clickable { choose(i) }.padding(vertical=7.dp),contentAlignment=Alignment.Center) {
                Text(label,fontSize=13.sp,fontWeight=Semi,color=if(active) Color.White else Muted,textAlign=TextAlign.Center)
            }
        }
    }
}
@Composable fun Toggle(label:String,checked:Boolean,action:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),fontWeight=Semi,fontSize=15.sp)
        Switch(checked,action)
    }
}
@Composable fun VideoOptions(s:Source,o:Options,change:(Options)->Unit,batch:Boolean=false) {
    val (w,h)=s.dimensions(o)
    Section(if(batch) "Resolution limit" else "Resolution",if(batch) (if(o.side==s.short) "Originals" else "${o.side}p") else "$w × $h")
    val sides=(listOf(s.short)+listOf(2160,1440,1080,720,480,360).filter { it<s.short }).distinct()
    sides.chunked(4).forEach { row ->
        Choices(row.map { if(it==s.short) "Original" else "${it}p" },row.indexOf(o.side)) { change(s.suggest(o.copy(side=row[it]))) }
    }
    if(batch) Small("Each video keeps its aspect ratio. Smaller videos won’t be enlarged.")
    Section("Video codec","MP4")
    Choices(listOf("H.264","H.265 / HEVC"),if(o.hevc)1 else 0) { change(s.suggest(o.copy(hevc=it==1))) }
    Small(if(o.hevc) "Efficient at lower bitrates. Some older devices can’t play HEVC." else "Compatible with most devices. Sift uses hardware encoding when available.")
    val maximum=max(o.mbps,when { o.side>1440 -> 80f; o.side>1080 -> 42f; o.side>720 -> 24f; else -> 12f })
    Control("Video bitrate","%.1f Mbps".format(o.mbps),o.mbps,.2f..maximum) { change(o.copy(mbps=(it*10).roundToInt()/10f)) }
    val rates=listOf(0)+listOf(60,30,24).filter { s.fps==0f || s.fps>it+0.1f }
    if(rates.size>1) {
        Section("Frame rate limit")
        Choices(rates.map { if(it==0) "Original" else "$it fps" },rates.indexOf(o.fps)) { change(s.suggest(o.copy(fps=rates[it]))) }
    }
    if(s.audio) Toggle("Keep audio",!o.muted) { change(o.copy(muted=!it)) }
    Small("Size is an estimate. Your device may adjust the codec or dimensions. Re-encoding can reduce detail.")
}
@Composable fun PhotoOptions(s:Source,o:Options,count:Int?,change:(Options)->Unit,maxScale:Int,alpha:Boolean) {
    val (w,h)=s.dimensions(o)
    Section("Format")
    Choices(Format.entries.map { it.name },o.format.ordinal) { change(o.copy(format=Format.entries[it],colors=0)) }
    if(o.format!=Format.PNG) {
        Control("Quality","${o.quality}%",o.quality.toFloat(),5f..100f) { change(o.copy(quality=it.roundToInt())) }
    } else {
        Toggle("Limit colors",o.colors>0) { change(o.copy(colors=if(it) 128 else 0)) }
        if(o.colors>0) {
            Control("Palette limit","${o.colors} colors",o.colors.toFloat(),2f..256f) { change(o.copy(colors=it.roundToInt())) }
            if(count!=null && count>0) Small("Preview palette contains $count colors.")
        } else Small("Full-color PNG keeps the decoded pixels at your selected size.")
    }
    if(maxScale>1) Control("Resize","$w × $h  ·  ${o.scale}%",o.scale.toFloat(),1f..maxScale.toFloat()) { change(o.copy(scale=it.roundToInt())) }
    if(maxScale<100) Small("This phone can process up to $maxScale% of the original dimensions.")
    if(o.format!=Format.PNG) Small("Choose PNG to limit the number of colors.")
    if(alpha && (o.format==Format.JPEG || o.colors>0)) Small("Transparent areas will be white.")
    Small("Drag the divider to compare. Double-tap a detail to zoom in or out. The saved photo omits EXIF and location data.")
}
@Composable fun ColorCount(s: Source,preview: Preview?,preparing:Boolean) {
    val context=LocalContext.current
    var active by remember(s) { mutableStateOf(false) }
    var original by remember(s) { mutableStateOf<Int?>(null) }
    var summary by remember(preview) { mutableStateOf<String?>(null) }
    LaunchedEffect(active,preview,preparing) {
        if(!active || preparing || preview==null) return@LaunchedEffect
        try {
            if(original==null && s.w.toLong()*s.h<=photoLimit()) {
                original=withContext(Dispatchers.Default) { context.rgbCount(s.uri) }
            }
            val n=withContext(Dispatchers.Default) { context.rgbCount(Uri.fromFile(preview.file)) }
            summary=if(original!=null) "%,d → %,d unique RGB colors".format(original,n)
                else "%,d unique RGB colors in the output".format(n)
        } catch(e:CancellationException) { throw e }
        catch(t:Throwable) { summary="Color count unavailable for this image." }
    }
    Toggle("Count RGB colors",active) { active=it }
    if(active) Small(if(preparing) "Updating…" else summary ?: "Counting colors…",color=Purple)
}
@Composable fun BadgeText(text:String,modifier:Modifier) {
    Text(text,modifier.background(Color.Black.copy(.56f),RoundedCornerShape(9.dp)).padding(horizontal=10.dp,vertical=5.dp),color=Color.White,fontSize=12.sp,fontWeight=Semi)
}
@Composable fun Compare(before:Bitmap,after:Bitmap) {
    var fraction by remember(before) { mutableFloatStateOf(.5f) }
    var zoom by remember(before) { mutableStateOf<Offset?>(null) }
    val view=Modifier.drawWithContent {
        val point=zoom
        if(point==null) drawContent()
        else scale(3f,3f,Offset(point.x*size.width,point.y*size.height)) { this@drawWithContent.drawContent() }
    }
    Box(Modifier.fillMaxSize().semantics {
        contentDescription="Photo comparison divider"
        progressBarRangeInfo=ProgressBarRangeInfo(fraction,0f..1f)
        setProgress { fraction=it.coerceIn(0f,1f); true }
    }.pointerInput(Unit) {
        detectTapGestures(onDoubleTap={
            zoom=if(zoom!=null) null else Offset(it.x/size.width,it.y/size.height)
        }) { fraction=(it.x/size.width).coerceIn(0f,1f) }
    }.pointerInput(Unit) {
        detectHorizontalDragGestures { p,_ -> p.consume(); fraction=(p.position.x/size.width).coerceIn(0f,1f) }
    }) {
        Image(before.asImageBitmap(),null,Modifier.fillMaxSize().then(view),contentScale=ContentScale.Fit)
        Image(after.asImageBitmap(),null,Modifier.fillMaxSize().drawWithContent {
            clipRect(left=size.width*fraction) {
                drawRect(Color(0xff171828))
                this@drawWithContent.drawContent()
            }
        }.then(view),contentScale=ContentScale.Fit)
        BadgeText("Before",Modifier.align(Alignment.TopStart).padding(10.dp))
        BadgeText("After",Modifier.align(Alignment.TopEnd).padding(10.dp))
        BadgeText(if(zoom==null) "1×" else "3×",Modifier.align(Alignment.BottomEnd).padding(10.dp).clickable {
            zoom=if(zoom==null) Offset(.5f,.5f) else null
        })
        Canvas(Modifier.fillMaxSize()) {
            val x=fraction*size.width
            drawLine(Color.White,Offset(x,0f),Offset(x,size.height),2.dp.toPx())
            drawCircle(Color.White,16.dp.toPx(),Offset(x,center.y))
            for(i in listOf(-1,1)) for(j in listOf(-1,1))
                drawLine(Ink,Offset(x+i*7.dp.toPx(),center.y),Offset(x+i*3.dp.toPx(),center.y+j*4.dp.toPx()),1.8.dp.toPx(),StrokeCap.Round)
        }
    }
}
