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

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

// Use the largest input to set limits. A different preview must not change any settings.
fun List<Source>.sharedSource():Source {
    if(size==1) return first()
    return when(first().kind) {
        Kind.VIDEO -> maxBy { it.short }.copy(
            fps=if(any { it.fps==0f }) 0f else maxOf { it.fps },
            audio=any { it.audio }
        )
        Kind.PHOTO -> maxBy { it.w.toLong()*it.h }.copy(alpha=any { it.alpha })
        else -> first()
    }
}

@Composable fun Review(files:List<Source>,current:Source,close:()->Unit,apply:(List<Source>,Source)->Unit) {
    var selected by remember { mutableStateOf(current) }
    var kept by remember { mutableStateOf(files) }
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.widthIn(max=560.dp).fillMaxWidth().padding(16.dp).fillMaxHeight(.8f),shape=Round,color=Color.White) {
            Column(Modifier.padding(17.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("${kept.size} selected",Modifier.weight(1f),fontSize=22.sp,fontWeight=Bold)
                    TextButton(onClick=close) { Text("Cancel") }
                }
                Small("Tap a file to preview it. Removing it from this list keeps the original.")
                Spacer(Modifier.height(14.dp))
                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    items(kept,key={it.uri.toString()}) { file ->
                        val active=selected.uri==file.uri
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(if(active) Lilac else Cloud)
                            .clickable { selected=file }.padding(start=12.dp,top=11.dp,bottom=11.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            RadioButton(active,null,Modifier.size(20.dp))
                            Column(Modifier.weight(1f).padding(start=10.dp)) {
                                Text(file.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontSize=15.sp,fontWeight=Semi)
                                Small("${bytes(file.bytes)}  ·  ${file.w} × ${file.h}")
                            }
                            IconButton(onClick={
                                kept=kept.filterNot { it.uri==file.uri }
                                if(active) selected=kept.first()
                            },enabled=kept.size>1) { Icon(Icons.Default.Close,"Remove ${file.name}",Modifier.size(20.dp)) }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Primary("Apply selection") {
                    if(kept==files && selected==current) close() else apply(kept,selected)
                }
            }
        }
    }
}

@Composable fun BatchResult(report:BatchReport,back:()->Unit,details:(Saved)->Unit) {
    val done=report.completed.size
    val color=if(report.difference>=0) Green else Color(0xffAB4E28)
    val title=when {
        report.remaining>0 -> "Batch stopped"
        done==0 -> "No files exported"
        report.failed>0 -> "Batch finished"
        else -> "Batch complete"
    }
    Column(Modifier.fillMaxSize()) {
        Top(title,back)
        LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(start=19.dp,end=19.dp,bottom=16.dp),
            verticalArrangement=Arrangement.spacedBy(9.dp)) {
            item {
                Column(Modifier.fillMaxWidth().background(Color.White,Round).padding(20.dp),
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(9.dp)) {
                    Text("$done of ${report.total} exported",fontWeight=Semi,color=Muted)
                    Text(savings(report.difference),fontWeight=Bold,fontSize=30.sp,letterSpacing=(-.9).sp,color=color,textAlign=TextAlign.Center)
                    if(done>0) {
                        Text("${bytes(report.before)}  →  ${bytes(report.after)}",fontSize=18.sp,fontWeight=Semi)
                        Small(change(report.before,report.after)+"  ·  "+report.completed.first().location)
                        HorizontalDivider(color=Line)
                        Text("Compared with the originals for these $done exports. Originals are still on your device.",
                            fontSize=13.sp,color=Muted,textAlign=TextAlign.Center,lineHeight=18.sp)
                    }
                    if(report.failed>0 || report.remaining>0) Small(
                        listOfNotNull(if(report.failed>0) "${report.failed} failed" else null,
                            if(report.remaining>0) "${report.remaining} canceled" else null).joinToString("  ·  "),
                        color=Color(0xff995122))
                }
            }
            if(report.items.isNotEmpty()) item { Text("Files",Modifier.padding(top=9.dp,bottom=2.dp),fontWeight=Bold,fontSize=19.sp) }
            items(report.items) { item ->
                val saved=item.saved
                Row(Modifier.fillMaxWidth().background(Color.White,Round).clip(Round)
                    .clickable(enabled=saved!=null) { saved?.let(details) }.padding(horizontal=15.dp,vertical=14.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Icon(if(saved==null) Icons.Default.Warning else Icons.Default.CheckCircle,null,Modifier.size(21.dp),
                        tint=if(saved==null) Color(0xffB56024) else Green)
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        Text(item.name,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=Semi,fontSize=15.sp)
                        if(saved==null) Small(item.failure ?: "Export failed")
                        else Small("${bytes(saved.before)} → ${bytes(saved.after)}  ·  ${change(saved.before,saved.after)}")
                    }
                    if(saved!=null) Icon(Icons.Default.KeyboardArrowRight,null,tint=Muted)
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(18.dp)) { Primary("Done",action=back) }
    }
}
