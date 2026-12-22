package dev.sift.mobile

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.*
import android.provider.*
import androidx.media3.common.MimeTypes
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.*
import java.io.File

data class Request(val source:Source,val options:Options,val tree:Uri?, val preview:File? = null)
data class Saved(val uri:Uri,val file:String,val mime:String,val before:Long,val after:Long,val location:String,val detail:String) {
    fun json() = JSONArray().put(uri.toString()).put(file).put(mime).put(before).put(after).put(location).put(detail)
    constructor(a:JSONArray):this(Uri.parse(a.getString(0)),a.getString(1),a.getString(2),a.getLong(3),a.getLong(4),a.getString(5),a.getString(6))
}
fun Context.prefs() = getSharedPreferences("sift",Context.MODE_PRIVATE)
fun Context.history():List<Saved> {
    val items=JSONArray(prefs().getString("recent","[]"))
    return List(items.length()) { Saved(items.getJSONArray(it)) }
}
fun folderName(tree:Uri?,k:Kind?=null) = if(tree!=null) DocumentsContract.getTreeDocumentId(tree).substringAfter(':').substringAfterLast('/').ifBlank { "Custom folder" }
    else when(k) {
        Kind.FILE,Kind.PDF -> "Downloads / Sift"
        Kind.VIDEO,Kind.PHOTO -> "Gallery / Sift"
        null -> "Sift folders"
    }
data class Outcome(val name:String,val saved:Saved?=null,val failure:String?=null)
data class BatchReport(val total:Int,val items:List<Outcome>) {
    val completed=items.mapNotNull { it.saved }
    val failed=items.size-completed.size
    val remaining=total-items.size
    val before=completed.sumOf { it.before }
    val after=completed.sumOf { it.after }
    val difference=before-after
    val summary="Last batch  ·  ${completed.size} of $total exported  ·  ${savings(difference)}"
}
fun savings(delta:Long)=when {
    delta>0 -> "${bytes(delta)} saved"
    delta<0 -> "${bytes(-delta)} larger"
    else -> "0 B saved"
}
data class Status(
    val running:Boolean=false,val percent:Int=0,val stage:String="Preparing",
    val result:Saved?=null,val error:String?=null,val batch:BatchReport?=null,
    val position:Int=1,val total:Int=1,val name:String="",val delta:Long=0,val failed:Int=0
)
object Exports {
    val state= MutableStateFlow(Status())
    var requests:List<Request>?=null
    var task:Job?=null
    fun start(context:Context, queue:List<Request>) {
        if(state.value.running || queue.isEmpty()) return
        requests=queue
        state.value=Status(true,total=queue.size,name=queue.first().source.name)
        try { context.startForegroundService(Intent(context, ExportService::class.java)) }
        catch(e:Exception) {
            requests=null
            state.value=Status(error="Could not start the export. Keep Sift open and try again.")
        }
    }
    fun cancel() { task?.cancel() }
}

class ExportService:Service() {
    private var lastNotification=0L
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    override fun onBind(intent:Intent?) = null
    private fun notification(status:Status): Notification {
        val flags=PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return Notification.Builder(this,"export").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Sift  •  ${status.stage}").setOnlyAlertOnce(true)
            .setContentText(if(status.total>1) "File ${status.position} of ${status.total}  ·  ${savings(status.delta)}" else status.name)
            .setContentIntent(PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),flags))
            .setProgress(100,status.percent,status.percent==0).setOngoing(true)
            .addAction(Notification.Action.Builder(null,"Cancel",PendingIntent.getService(this,1,Intent(this,ExportService::class.java).setAction("cancel"),flags)).build())
            .build()
    }
    override fun onStartCommand(intent: Intent?, flags:Int, startId:Int):Int {
        if(intent?.action=="cancel") { Exports.cancel(); if(Exports.task==null) stopSelf(); return START_NOT_STICKY }
        val queue=Exports.requests ?: run { stopSelf(); return START_NOT_STICKY }
        if (Exports.task!=null) return START_NOT_STICKY
        manager.createNotificationChannel(NotificationChannel("export","Compression progress",NotificationManager.IMPORTANCE_LOW))
        startForeground(8,notification(Exports.state.value),if(Build.VERSION.SDK_INT>=35)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        val job = scope.launch(start=CoroutineStart.UNDISPATCHED) {
            val final=try { yield(); runQueue(queue) }
                catch(_:CancellationException) { Status() }
                catch(_:Exception) { Status(error="Export interrupted. Completed files are still saved.") }
            withContext(NonCancellable + Dispatchers.Main) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                Exports.requests=null
                Exports.task=null
                Exports.state.value=final
            }
        }
        Exports.task=job
        return START_NOT_STICKY
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private suspend fun runQueue(queue:List<Request>):Status {
        // A process kill can leave an unfinished file. This service owns a single
        // queue, so files from earlier runs are stale when a new queue starts.
        val staging=File(noBackupFilesDir,"exports").apply { mkdirs() }
        staging.listFiles()?.filter { it.isFile && it.name.startsWith("sift-export.") }?.forEach { it.delete() }
        val outcomes=mutableListOf<Outcome>()
        var delta=0L
        var failed=0
        for((index,request) in queue.withIndex()) {
            val source=request.source
            val base=Status(true,position=index+1,total=queue.size,name=source.name,delta=delta,failed=failed)
            val outcome=try {
                currentCoroutineContext().ensureActive()
                val saved=export(request,base,staging)
                Outcome(source.name,saved)
            } catch(_:CancellationException) { break }
            catch(_:OutOfMemoryError) { Outcome(source.name,failure="Insufficient memory. Try smaller dimensions.") }
            catch(t:Exception) {
                android.util.Log.e("Sift","Export failed",t)
                Outcome(source.name,failure=when(t) {
                    is SecurityException -> "Choose the source or save folder again to restore access."
                    else -> t.message ?: "Could not export. Check free space and try again."
                })
            }
            outcomes.add(outcome)
            val result=outcome.saved
            if(result==null) failed++ else {
                delta+=result.before-result.after
                val list=JSONArray()
                (listOf(result)+history()).take(25).forEach { list.put(it.json()) }
                prefs().edit().putString("recent",list.toString()).apply()
            }
        }
        if(queue.size==1) return Status(result=outcomes.firstOrNull()?.saved,error=outcomes.firstOrNull()?.failure)
        val report=BatchReport(queue.size,outcomes.toList())
        if(report.completed.isNotEmpty()) prefs().edit().putString("lastBatch",report.summary).apply()
        return Status(batch=report)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun export(r:Request,progress:Status,staging:File):Saved {
        val (s,o,tree)=r
        val coroutine=currentCoroutineContext()
        fun report(percent:Int,stage:String="Compressing") {
            coroutine.ensureActive()
            val overall=((progress.position-1L)*100+percent.coerceIn(0,99))/progress.total
            val status=progress.copy(percent=overall.toInt(),stage=stage)
            if(Exports.state.value==status) return
            Exports.state.value=status
            if(SystemClock.elapsedRealtime()-lastNotification>800) {
                lastNotification=SystemClock.elapsedRealtime()
                manager.notify(8,notification(status))
            }
        }
        val (ext,mime)=when(s.kind) {
            Kind.PHOTO -> o.format.ext to o.format.mime
            Kind.VIDEO -> "mp4" to "video/mp4"
            Kind.PDF -> "pdf" to "application/pdf"
            Kind.FILE -> "zip" to "application/zip"
        }
        val preview=r.preview?.takeIf { it.exists() }
        // Android can evict cache files during a long encode under storage pressure.
        val tmp=preview ?: File(staging,"sift-export.$ext").apply { delete() }
        try {
            report(0)
            val detail=when(s.kind) {
                Kind.VIDEO -> {
                    val info=convertVideo(s,o,tmp) { report(it*95/100) }
                    val codec=if(info.videoMimeType==MimeTypes.VIDEO_H265) "H.265" else "H.264"
                    val outcome=readSource(Uri.fromFile(tmp),Kind.VIDEO,thumbnail=false)
                    (if(o.ultra) "Ultra  ·  " else "")+"${outcome.w} × ${outcome.h}  ·  $codec  ·  ${time(outcome.duration)}"
                }
                Kind.PHOTO -> {
                    if(preview==null) photo(s,o,tmp) { coroutine.ensureActive() }
                    val (w,h)=s.dimensions(o)
                    "$w × $h  ·  ${o.format.name}"
                }
                Kind.PDF -> {
                    reducePdf(s,o,tmp) { report(it*95/100) }
                    require(s.bytes<=0 || tmp.length()<s.bytes) { "This PDF is already compact. Try a lower image quality or a smaller image size. No copy was saved." }
                    "PDF"
                }
                Kind.FILE -> { pack(s,o,tmp) { report(it*95/100) }; "ZIP archive" }
            }
            report(95,"Saving")
            require(tmp.length()>0) { "The encoder returned an empty file." }
            val base=s.name.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N}_ .-]"),"_").take(58).trim().ifBlank { "Export" }
            val name="${base}_sift_${System.currentTimeMillis().toString().takeLast(7)}.$ext"
            val before=if(s.bytes>0 || progress.total==1) s.bytes else {
                // Some document providers don't report a byte count.
                requireNotNull(contentResolver.openInputStream(s.uri)).use { input ->
                    val buffer=ByteArray(256*1024)
                    var count=0L
                    while(true) {
                        coroutine.ensureActive()
                        val n=input.read(buffer)
                        if(n<0) break
                        count+=n
                    }
                    count
                }
            }
            coroutine.ensureActive()
            val uri=publish(tmp,tree,s.kind,name,mime) { report(95+it*4/100,"Saving") }
            return Saved(uri,name,mime,before,tmp.length(),folderName(tree,s.kind),detail)
        } finally { if(preview==null) tmp.delete() }
    }
}

fun Context.publish(file: File,tree:Uri?,kind:Kind,name:String,mime:String,progress:(Int)->Unit): Uri {
    val res=contentResolver
    val target=if(tree!=null) {
        val parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
        DocumentsContract.createDocument(res,parent,mime,name)
    } else {
        val (collection,path)=when(kind) {
            Kind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
            Kind.PHOTO -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
        }
        res.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,name)
            put(MediaStore.MediaColumns.MIME_TYPE,mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH,"$path/Sift/")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        })
    } ?: error("Could not create a file in this folder.")
    try {
        requireNotNull(res.openOutputStream(target,"w")).use { output ->
            file.inputStream().use { input ->
                var written=0L
                val data=ByteArray(512*1024)
                while(true) {
                    val n=input.read(data)
                    if(n<0) break
                    output.write(data,0,n)
                    written+=n
                    progress((100L*written/file.length()).toInt())
                }
            }
        }
        if(tree==null) require(res.update(target,ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) },null,null)>0)
        return target
    } catch(t:Throwable) {
        runCatching { if(tree==null) res.delete(target,null,null) else DocumentsContract.deleteDocument(res,target) }
        throw t
    }
}
