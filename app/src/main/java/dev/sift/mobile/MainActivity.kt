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

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope

class Studio(app:Application):AndroidViewModel(app) {
    var source by mutableStateOf<Source?>(null)
    var inputs by mutableStateOf(emptyList<Source>())
    val batch get()=inputs.size>1
    var report by mutableStateOf<BatchReport?>(null)
    var lastBatch by mutableStateOf(app.prefs().getString("lastBatch",null))
    var reading by mutableStateOf("")
    var options by mutableStateOf(Options())
    var preview by mutableStateOf<Preview?>(null)
    var loading by mutableStateOf(false)
    var preparing by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var tree by mutableStateOf(app.prefs().getString("tree",null)?.let(Uri::parse))
    var recent by mutableStateOf(app.history())
    var screen by mutableStateOf("home")
    var selected by mutableStateOf<Saved?>(null)
    var pick by mutableStateOf(Kind.VIDEO)
    private var job:Job?=null
    private var previewJob:Job?=null
    @OptIn(ExperimentalCoroutinesApi::class)
    private val worker=Dispatchers.IO.limitedParallelism(1)
    fun folder(uri: Uri?) {
        val app=getApplication<Application>()
        try {
            if(uri!=null) app.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            tree?.takeIf { it!=uri }?.let { old ->
                runCatching { app.contentResolver.releasePersistableUriPermission(old,Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            }
            app.prefs().edit().putString("tree",uri?.toString()).apply()
            tree=uri
        } catch(_:SecurityException) { error="Choose another folder that allows Sift to save files." }
    }
    fun reset() {
        job?.cancel()
        previewJob?.cancel()
        loading=false
        preparing=false
        selected=null
        report=null
        inputs=emptyList()
        reading=""
        source=null
        preview?.file?.delete()
        preview=null
        screen="home"
        Exports.state.value=Status()
    }
    fun open(uri:Uri) = open(listOf(uri))
    fun open(uris:List<Uri>) {
        if(uris.isEmpty() || Exports.state.value.running) return
        reset()
        val kind=pick
        val unique=uris.distinct()
        loading=true
        job=viewModelScope.launch {
            try {
                val ready=mutableListOf<Source>()
                val skipped=mutableListOf<String>()
                val app=getApplication<Application>()
                for((i,uri) in unique.withIndex()) {
                    if(unique.size>1) reading="Reading ${i+1} of ${unique.size}"
                    try {
                        val s=withContext(worker) { app.readSource(uri,kind,thumbnail=ready.isEmpty()) }
                        ready.add(s)
                    } catch(e:CancellationException) { throw e }
                    catch(e:Exception) {
                        if(unique.size==1) throw e
                        skipped.add(uri.lastPathSegment?.substringAfterLast('/') ?: "File ${i+1}")
                    }
                }
                require(ready.isNotEmpty()) { "None of these files could be read. Try a different selection." }
                if(skipped.isNotEmpty()) error="Skipped ${skipped.size} unreadable or unsupported files. ${ready.size} ready to compress.\n\n"+skipped.take(4).joinToString("\n")
                inputs=ready.toList()
                source=inputs.first()
                screen="edit"
                change(inputs.sharedSource().defaults())
            } catch(e: CancellationException) { throw e }
            catch(t:Throwable) { error=(t as? IllegalArgumentException)?.message ?: "Could not read this file. Choose a supported file stored on this device." }
            finally { if(isActive) loading=false }
        }
    }
    fun review(items:List<Source>,sample:Source) {
        val old=source ?: return
        val keep=options
        val originalVideo=old.kind==Kind.VIDEO && keep.side==inputs.sharedSource().short
        job?.cancel()
        previewJob?.cancel()
        reading="Loading preview…"
        loading=true
        job=viewModelScope.launch {
            try {
                val next=if(old.uri==sample.uri) old else withContext(worker) {
                    getApplication<Application>().readSource(sample.uri,sample.kind)
                }
                inputs=items.map { if(it.uri==next.uri) next else it.copy(thumb=null) }
                if(old.uri!=next.uri) { preview?.file?.delete(); preview=null }
                source=next
                val maxSide=inputs.sharedSource().short
                change(if(next.kind==Kind.VIDEO) keep.copy(side=if(originalVideo) maxSide else minOf(keep.side,maxSide)) else keep)
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { error="Couldn’t load this preview."; change(keep) }
            finally { if(isActive) loading=false }
        }
    }
    fun change(o:Options) {
        options=o
        val s=source ?: return
        if(s.kind!=Kind.PHOTO) return
        previewJob?.cancel()
        preparing=true
        previewJob=viewModelScope.launch {
            var next: Preview?=null
            try {
                delay(230)
                withContext(worker) {
                    next=getApplication<Application>().makePreview(s,o) { ensureActive() }
                }
                preview?.file?.delete()
                preview=next
                next=null
                preparing=false
            } catch(e:CancellationException) { throw e }
            catch(t:Throwable) {
                preparing=false
                preview?.file?.delete()
                preview=null
                error=if(t is IllegalArgumentException) t.message else "Try reducing the image dimensions."
            } finally { next?.file?.delete() }
        }
    }
    fun start() {
        val s=source ?: return
        if(preparing || loading) return
        val queue=inputs.map { item ->
            Request(item.copy(thumb=null),options,tree,preview?.file?.takeIf { item.uri==s.uri })
        }
        Exports.start(getApplication(),queue)
    }
    fun clearRecent() {
        getApplication<Application>().prefs().edit().remove("recent").remove("lastBatch").apply()
        lastBatch=null
        recent=emptyList()
    }
}

class MainActivity:ComponentActivity() {
    private val vm by viewModels<Studio>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT),
            androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT))
        setContent { Sift(vm) }
    }
}
val Ink=Color(0xff171929)
val Muted=Color(0xff676B80)
val Purple=Color(0xff5945E9)
val Cloud=Color(0xffF7F8FC)
val Lilac=Color(0xffEDEAFF)
val Line=Color(0xffE7E8F0)
val Green=Color(0xff08765A)
val Round=RoundedCornerShape(22.dp)
val Bold=FontWeight.Bold
val Semi=FontWeight.SemiBold

@Composable fun Sift(vm:Studio) {
    val context=LocalContext.current
    val state by Exports.state.collectAsState()
    val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if(it!=null) vm.open(it) }
    val multi=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.open(it) }
    val folder=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if(it!=null) vm.folder(it) }
    val choose={ folder.launch(vm.tree) }
    val askNotifications=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.start() }
    val go={
        if((vm.batch || vm.source?.kind==Kind.VIDEO) && android.os.Build.VERSION.SDK_INT>=33 &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED &&
            !context.prefs().getBoolean("asked",false)) {
            context.prefs().edit().putBoolean("asked",true).apply()
            askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else vm.start()
    }
    LaunchedEffect(state.result,state.error,state.batch) {
        if(state.result!=null || state.batch!=null) {
            vm.recent=context.history()
            vm.lastBatch=context.prefs().getString("lastBatch",null)
            vm.selected=state.result
            vm.report=state.batch
            vm.inputs=emptyList()
            vm.screen="done"
            vm.preview?.file?.delete()
            vm.preview=null
            vm.source=null
            Exports.state.value=Status()
        }
        if(state.error!=null) { vm.error=state.error; Exports.state.value=Status() }
    }
    var confirm by remember { mutableStateOf(false) }
    val back:()->Unit={
        when {
            state.running -> confirm=true
            vm.screen=="settings" && vm.source!=null -> vm.screen="edit"
            vm.screen=="details" -> { vm.selected=null; vm.screen=if(vm.report==null) "home" else "done" }
            else -> vm.reset()
        }
    }
    BackHandler(state.running || vm.screen!="home" || vm.loading,onBack=back)
    MaterialTheme(colorScheme=lightColorScheme(primary=Purple,onPrimary=Color.White,background=Cloud,surface=Color.White,
        onSurface=Ink,onBackground=Ink,secondary=Purple,primaryContainer=Lilac)) {
        Surface(Modifier.fillMaxSize(),color=Cloud) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(),contentAlignment=Alignment.TopCenter) {
                Box(Modifier.widthIn(max=610.dp).fillMaxSize()) {
                    when {
                        state.running -> Processing(state) { confirm=true }
                        vm.loading -> Column(Modifier.align(Alignment.Center),horizontalAlignment=Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Small(vm.reading,Modifier.padding(top=16.dp))
                            TextButton(onClick=vm::reset) { Text("Cancel") }
                        }
                        vm.screen=="settings" -> Settings(vm,back,choose)
                        vm.selected!=null -> Result(vm.selected!!,vm.screen=="done",back)
                        vm.report!=null -> BatchResult(vm.report!!,back) { vm.selected=it; vm.screen="details" }
                        vm.source!=null -> Editor(vm,back,go)
                        else -> Home(vm) { kind ->
                            vm.pick=kind
                            when(kind) {
                                Kind.PHOTO -> multi.launch(arrayOf("image/*"))
                                Kind.VIDEO -> multi.launch(arrayOf("video/*"))
                                else -> open.launch(arrayOf("*/*"))
                            }
                        }
                    }
                }
            }
        }
        if(vm.error!=null) AlertDialog(onDismissRequest={ vm.error=null },title={ Text("Couldn’t finish") },
            text={ Text(vm.error!!) },confirmButton={ TextButton(onClick={ vm.error=null }) { Text("OK") } })
        if(confirm && state.running) AlertDialog(onDismissRequest={ confirm=false },title={ Text("Cancel export?") },
            text={ Text(if(state.total>1) "Completed exports will stay saved. Sift will stop processing the remaining files." else "Your original file will stay untouched.") },
            confirmButton={ TextButton(onClick={ confirm=false; Exports.cancel() }) { Text("Cancel export") } },
            dismissButton={ TextButton(onClick={ confirm=false }) { Text("Keep going") } })
    }
}

@Composable fun Top(title:String,back:()->Unit,action:@Composable ()->Unit={}) {
    Row(Modifier.fillMaxWidth().heightIn(min=66.dp).padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
        IconButton(onClick=back) { Icon(Icons.Default.KeyboardArrowLeft,"Back",Modifier.size(31.dp)) }
        Text(title,Modifier.weight(1f),fontSize=21.sp,fontWeight=Bold,letterSpacing=(-.5).sp)
        action()
    }
}
@Composable fun Primary(label:String, enabled:Boolean=true, action:()->Unit) {
    Button(action,Modifier.fillMaxWidth().heightIn(min=55.dp),enabled=enabled,shape=RoundedCornerShape(17.dp)) {
        Text(label,fontSize=16.sp,fontWeight=Semi)
    }
}
@Composable fun Small(label:String,modifier:Modifier=Modifier,color:Color=Muted) {
    Text(label,modifier,color,fontSize=13.sp,lineHeight=19.sp)
}
@Composable fun Settings(vm:Studio,back:()->Unit,choose:()->Unit) {
    Column {
        Top("Settings",back)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(22.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Text("Save location",fontSize=18.sp,fontWeight=Semi)
            Column(Modifier.fillMaxWidth().clip(Round).background(Color.White).padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(folderName(vm.tree),fontWeight=Semi)
                Small(if(vm.tree==null) "Photos and videos appear in the Sift album in your gallery. PDFs and ZIPs go to Downloads/Sift."
                    else "All new exports will go to this folder. Gallery visibility depends on the folder you chose.")
                Primary("Choose a folder",action=choose)
                if(vm.tree!=null) TextButton(onClick={ vm.folder(null) }) { Text("Use default folders") }
            }
            Text("Recent exports",fontSize=18.sp,fontWeight=Semi)
            Small("Sift remembers your last 25 exports on this device. Clearing the list keeps the files.")
            OutlinedButton({ vm.clearRecent() },enabled=vm.recent.isNotEmpty()) { Text("Clear history") }
            HorizontalDivider(color=Line)
            Small("Sift 1.2  •  All compression runs on this device. Originals are left untouched.")
        }
    }
}
@Composable fun Processing(status:Status,cancel:()->Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
        Box(Modifier.size(176.dp),contentAlignment=Alignment.Center) {
            if(status.percent==0) CircularProgressIndicator(Modifier.fillMaxSize(),strokeWidth=9.dp,trackColor=Lilac)
            else CircularProgressIndicator({status.percent/100f},Modifier.fillMaxSize(),strokeWidth=9.dp,trackColor=Lilac)
            Text("${status.percent}%",fontSize=38.sp,fontWeight=Bold,letterSpacing=(-1).sp)
        }
        Spacer(Modifier.height(36.dp))
        Text(if(status.total>1) "${status.stage} ${status.position} of ${status.total}" else status.stage,fontSize=25.sp,fontWeight=Bold)
        if(status.total>1) {
            Text(status.name,Modifier.padding(top=8.dp),color=Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(savings(status.delta)+" so far",Modifier.padding(top=20.dp),fontWeight=Semi,color=if(status.delta<0) Ink else Green)
            if(status.failed>0) Small("${status.failed} failed")
        }
        Small("You can use other apps while Sift works.",Modifier.padding(vertical=12.dp))
        TextButton(onClick=cancel) { Text("Cancel export") }
    }
}

@Composable fun Result(s:Saved,done:Boolean,back:()->Unit) {
    val context=LocalContext.current
    fun launch(share:Boolean) {
        try {
            val intent=if(share) Intent(Intent.ACTION_SEND).setType(s.mime).putExtra(Intent.EXTRA_STREAM,s.uri)
                else Intent(Intent.ACTION_VIEW).setDataAndType(s.uri,s.mime)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(if(share) Intent.createChooser(intent,"Share export") else intent)
        } catch(_:Exception) { Toast.makeText(context,"File or compatible app unavailable",Toast.LENGTH_LONG).show() }
    }
    Column {
        Top(if(done) "Export complete" else "Export details",back)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)) {
            Spacer(Modifier.height(14.dp))
            Icon(Icons.Default.CheckCircle,null,Modifier.size(72.dp),tint=Green)
            Text(change(s.before,s.after),fontSize=32.sp,fontWeight=Bold,letterSpacing=(-1).sp)
            Text("${bytes(s.before)}  →  ${bytes(s.after)}",color=Muted)
            Column(Modifier.fillMaxWidth().clip(Round).background(Color.White).padding(20.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Text(s.file,fontWeight=Semi)
                Small(s.detail)
                HorizontalDivider(color=Line)
                Small("Saved to ${s.location}")
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                OutlinedButton({launch(false)},Modifier.weight(1f).height(50.dp)) { Text("Open") }
                OutlinedButton({launch(true)},Modifier.weight(1f).height(50.dp)) { Icon(Icons.Default.Share,null,Modifier.size(17.dp)); Text("  Share") }
            }
            Primary(if(done) "Done" else "Back",action=back)
        }
    }
}
