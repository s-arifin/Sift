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

import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.drawscope.*

@Composable fun Home(vm:Studio,choose:(Kind)->Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=21.dp)) {
        Row(Modifier.fillMaxWidth().padding(top=14.dp,bottom=29.dp),verticalAlignment=Alignment.CenterVertically) {
            Canvas(Modifier.size(36.dp)) {
                scale(size.width/36,size.height/36,Offset.Zero) {
                    poly(Purple, 2,16, 15,3, 34,3, 25,12, 16,12, 12,16)
                    poly(Color(0xFF9085FF), 2,16, 12,16, 24,20, 34,20, 24,23, 12,20)
                    poly(Purple, 34,20, 21,33, 2,33, 11,24, 20,24, 24,20)
                }
            }
            Text("Sift",Modifier.padding(start=7.dp).weight(1f),fontSize=29.sp,letterSpacing=(-1.2).sp,fontWeight=Bold)
            IconButton({vm.screen="settings"},Modifier.size(46.dp).background(Color.White,CircleShape).border(1.dp,Line,CircleShape)) {
                Icon(Icons.Default.Settings,"Settings",Modifier.size(22.dp))
            }
        }
        Text("Compress files",fontSize=31.sp,fontWeight=Bold,letterSpacing=(-1.2).sp)
        Small("Choose one or more photos or videos.",Modifier.padding(top=4.dp,bottom=17.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Brush.linearGradient(listOf(Color(0xff6952FA),Color(0xff4E3BDE)))).clickable { choose(Kind.VIDEO) }) {
            Art(Kind.VIDEO,Modifier.align(Alignment.CenterEnd).fillMaxWidth(.54f).height(170.dp))
            Column(Modifier.padding(21.dp).heightIn(min=123.dp),verticalArrangement=Arrangement.SpaceBetween) {
                Column {
                    Text("Video",fontSize=25.sp,letterSpacing=(-.7).sp,fontWeight=Bold,color=Color.White)
                    Text("Standard or Ultra",fontSize=14.sp,color=Color.White.copy(.88f))
                }
                Arrow(true)
            }
        }
        Spacer(Modifier.height(13.dp))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(13.dp)) {
            listOf(Kind.PHOTO,Kind.FILE).forEach { k ->
                val photo=k==Kind.PHOTO
                Column(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(if(photo) Color(0xffD7F4E9) else Color(0xffFFE6D6)).clickable { choose(k) }.padding(17.dp)) {
                    Box(Modifier.fillMaxWidth().height(86.dp)) {
                        Art(k,Modifier.align(Alignment.TopStart).width(90.dp).height(77.dp))
                        Box(Modifier.align(Alignment.TopEnd)) { Arrow(false) }
                    }
                    Text(if(photo) "Photo" else "Document",fontSize=20.sp,fontWeight=Bold,letterSpacing=(-.7).sp)
                    Text(if(photo) "JPG, PNG, WebP" else "PDF & other files",fontSize=13.sp,color=if(photo) Color(0xff34665A) else Color(0xff85553B))
                }
            }
        }
        Spacer(Modifier.height(29.dp))
        Text("Recent exports",fontSize=20.sp,fontWeight=Bold,letterSpacing=(-.5).sp)
        if(vm.lastBatch!=null && vm.recent.isNotEmpty()) Small(vm.lastBatch!!,Modifier.padding(top=5.dp))
        Spacer(Modifier.height(14.dp))
        Column(Modifier.fillMaxWidth().clip(Round).background(Color.White).border(1.dp,Line,Round),horizontalAlignment=Alignment.CenterHorizontally) {
            if(vm.recent.isEmpty()) {
                Spacer(Modifier.height(23.dp))
                Canvas(Modifier.size(56.dp,44.dp)) {
                    scale(size.width/56,size.height/44,Offset.Zero) {
                        rect(Color(0xffDDD9FF),9,5,38,32,7)
                        rect(Color(0xffB4AAFF),5,11,46,29,8)
                        poly(Purple, 1,21, 18,21, 22,27, 34,27, 38,21, 55,21, 52,38, 49,41, 7,41, 4,38)
                        drawLine(Color.White,Offset(22f,33f),Offset(34f,33f),2.5f,StrokeCap.Round)
                    }
                }
                Spacer(Modifier.height(11.dp))
                Text("No exports yet",fontSize=16.sp,fontWeight=Semi)
                Small("Compressed files will appear here.",Modifier.padding(top=3.dp,bottom=24.dp))
            }
            vm.recent.forEachIndexed { i,item ->
                if(i!=0) HorizontalDivider(Modifier.padding(horizontal=16.dp),color=Line)
                Row(Modifier.fillMaxWidth().clickable { vm.selected=item; vm.screen="details" }.padding(14.dp),verticalAlignment=Alignment.CenterVertically) {
                    val k=when(item.mime.substringBefore('/')) { "image" -> Kind.PHOTO; "video" -> Kind.VIDEO; else -> Kind.FILE }
                    Art(k,Modifier.size(48.dp).background(if(k==Kind.VIDEO) Purple else Cloud,RoundedCornerShape(13.dp)).padding(4.dp))
                    Column(Modifier.padding(horizontal=12.dp).weight(1f)) {
                        Text(item.file,fontWeight=Semi,fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Small("${bytes(item.after)}  ·  ${change(item.before,item.after)}")
                    }
                    Icon(Icons.Default.KeyboardArrowRight,null,tint=Muted)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}
@Composable private fun Arrow(hero:Boolean) {
    Box(Modifier.size(if(hero) 37.dp else 32.dp).background(Color.White.copy(if(hero) 1f else .72f),CircleShape),contentAlignment=Alignment.Center) {
        Icon(Icons.Default.ArrowForward,null,Modifier.size(if(hero) 22.dp else 19.dp).rotate(-38f),tint=if(hero) Purple else Ink)
    }
}
private fun DrawScope.poly(c:Color,vararg xy:Int) {
    drawPath(Path().apply {
        moveTo(xy[0].toFloat(),xy[1].toFloat())
        for(i in 2 until xy.size step 2) lineTo(xy[i].toFloat(),xy[i+1].toFloat())
        close()
    },c)
}
private fun DrawScope.rect(c:Color,x:Int,y:Int,w:Int,h:Int,r:Int) =
    drawRoundRect(c,Offset(x.toFloat(),y.toFloat()),Size(w.toFloat(),h.toFloat()),CornerRadius(r.toFloat()))
@Composable fun Art(kind:Kind,modifier:Modifier) {
    Canvas(modifier) {
        val f=min(size.width/180,size.height/152)
        translate((size.width-180*f)/2,(size.height-152*f)/2) {
            scale(f,f,Offset.Zero) {
                when(kind) {
                    Kind.VIDEO -> {
                        rotate(10f,Offset(97f,75f)) {
                            rect(Color(0xff3524AD),28,31,138,100,16)
                            rect(Color(0xff978BFA),28,26,138,100,16)
                            rect(Color(0xffC1BAFF),38,35,118,82,11)
                        }
                        rotate(-11f,Offset(88f,78f)) {
                            rect(Color(0xff402AB7),14,31,142,102,17)
                            rect(Color(0xffF1EFFF),14,26,142,102,17)
                            drawRoundRect(Brush.linearGradient(listOf(Color(0xffB5A8FF),Color(0xff7663F9)),Offset(40f,28f),Offset(114f,120f)),Offset(21f,33f),Size(128f,88f),CornerRadius(12f))
                            drawCircle(Color(0xff4F39DF),26f,Offset(85f,75f))
                            drawCircle(Color.White,26f,Offset(85f,72f))
                            val play=Path().apply { moveTo(78f,61f); quadraticTo(78f,58f,81f,60f); lineTo(98f,70f); quadraticTo(101f,72f,98f,74f); lineTo(81f,84f); quadraticTo(78f,86f,78f,83f);close() }
                            drawPath(play,Purple)
                            rect(Color.White.copy(.42f),33,107,104,4,2)
                            rect(Color.White,33,107,42,4,2)
                            drawCircle(Color.White,4.5f,Offset(75f,109f))
                        }
                    }
                    Kind.PHOTO -> {
                        rotate(10f,Offset(83f,80f)) {
                            rect(Color(0xff49B796),25,17,124,110,18)
                            rect(Color(0xff91E1C4),25,12,124,110,18)
                        }
                        rotate(-11f,Offset(80f,84f)) {
                            rect(Color(0xff75C8AE),9,35,128,106,16)
                            rect(Color.White,9,29,128,106,16)
                            rect(Color(0xff9EE4DC),17,37,112,90,10)
                            drawCircle(Color(0xffFFEF9F),13f,Offset(48f,62f))
                            poly(Color(0xff39B38F),17,105, 44,79, 83,113, 97,121, 17,118)
                            poly(Color(0xff158468),38,119,92,66,129,101,129,118,119,127,53,127)
                            rect(Color(0xff158468),17,104,112,23,9)
                            poly(Color(0xff39B38F),17,104,44,79,72,103,49,127,26,127,17,118)
                        }
                    }
                    else -> {
                        rotate(9f,Offset(84f,75f)) { rect(Color(0xffFFB384),30,14,103,120,14) }
                        rotate(-9f,Offset(70f,78f)) {
                            rect(Color(0xffE98A57),16,24,100,119,14)
                            rect(Color.White,16,18,100,119,14)
                            poly(Color(0xffFFDECA),77,18,116,57,116,18)
                            poly(Color(0xffFFE6D6),77,18,119,15,118,57)
                            poly(Color(0xffFF985D),77,18,116,57,85,57,77,51)
                            rect(Color(0xffFFBE96),32,45,32,7,3)
                            rect(Color(0xffFFBE96),32,64,65,7,3)
                            rect(Color(0xffFFBE96),32,81,53,7,3)
                            rect(Color(0xffF37940),53,97,87,36,9)
                            for(i in 0..4) rect(Color.White,63+i*14,110,7,9,2)
                        }
                    }
                }
            }
        }
    }
}
