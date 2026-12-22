package dev.sift.mobile

import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class UltraTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val ctx=instrumentation.targetContext
    private val dir=ctx.noBackupFilesDir
    private fun input(long:Boolean=false):Source {
        val file=File(dir,if(long) "long.mp4" else "ultra.mp4")
        assumeTrue(file.exists())
        return ctx.readSource(Uri.fromFile(file),Kind.VIDEO)
    }
    @Test fun sizes() {
        val s=Source(Uri.EMPTY,"video.mp4",350000000,Kind.VIDEO,1920,1080,180000,60f,audio=true)
        val options=s.defaults().copy(ultra=true)
        assertEquals(8_000_000,s.copy(fps=30f).videoPlan(Options()).videoBps)
        for(hevc in listOf(true,false)) {
            val auto=s.ultraPlan(options,hevc,false)
            assertTrue(auto.estimate in 38_000_000L..50_000_000L)
            assertEquals(96_000,auto.audioBps)
            assertEquals(30,auto.fps)
            for(target in listOf(20,30,50)) {
                val plan=s.ultraPlan(options.copy(targetMb=target),hevc,true)
                assertTrue(abs(plan.estimate-target*1000000L)<200)
                assertTrue(plan.cbr)
            }
            val muted=s.ultraPlan(options.copy(muted=true),hevc,false)
            assertEquals(0,muted.audioBps)
            val smaller=s.copy(w=640,h=360).ultraPlan(options,hevc,false)
            assertEquals(360,smaller.side)
            assertTrue(smaller.videoBps < auto.videoBps)
            val low=s.copy(bytes=30000000L).ultraPlan(options,hevc,false)
            assertTrue(low.estimate<23000000L)
            val portrait=s.copy(w=1600,h=2560)
            assertEquals(1080 to 1728,portrait.dimensions(options.copy(side=1080)))
        }
    }
    private suspend fun convert(s:Source,o:Options,name:String,sample:Boolean=false):Source {
        val out=File(dir,"$name.mp4").apply { delete() }
        val start=System.nanoTime()
        var previous=-1
        val info=ctx.convertVideo(s,o,out,sample) { percent->
            if(percent/10>previous) {
                previous=percent/10
                Log.i("SiftUltra","$name $percent%")
            }
        }
        val output=ctx.readSource(Uri.fromFile(out),Kind.VIDEO)
        Log.i("SiftUltra","$name: ${info.videoEncoderName}, ${output.w}x${output.h}, ${output.duration} ms, ${info.videoFrameCount} frames, ${info.averageAudioBitrate} bps audio, ${s.bytes} to ${out.length()}, estimate ${s.videoPlan(o).estimate} in ${(System.nanoTime()-start)/1000000} ms")
        assertEquals(1080,output.short)
        assertEquals(!o.muted,output.audio)
        assertTrue(abs(output.duration-(if(sample) 5000 else s.duration))<250)
        assertTrue(output.bytes in 1 until s.bytes)
        return output
    }
    @Test fun shortClip() = runBlocking {
        val s=input()
        val o=s.defaults().copy(ultra=true)
        val auto=convert(s,o,"auto")
        val sample=convert(s,o,"sample",true)
        assertTrue(sample.bytes<auto.bytes)
    }
    @Test fun threeMinutes() = runBlocking {
        val s=input(true)
        val o=s.defaults().copy(ultra=true,targetMb=30)
        val out=convert(s,o,"target30")
        assertTrue(out.bytes<60_000_000L)
    }
    @Test fun gallery() {
        val s=input()
        val previous=ctx.prefs().getString("recent",null)
        var saved:Saved?=null
        try {
            ActivityScenario.launch(MainActivity::class.java).use { a ->
                lateinit var vm:Studio
                a.onActivity { vm=ViewModelProvider(it)[Studio::class.java]; vm.pick=Kind.VIDEO; vm.tree=null; vm.open(s.uri) }
                for(i in 0..200) { if(!vm.loading) break; Thread.sleep(100) }
                assertNotNull(vm.source)
                a.onActivity { vm.change(vm.options.copy(ultra=true)); vm.start() }
                for(i in 0..2400) { if(vm.error!=null || vm.selected!=null) break; Thread.sleep(100) }
                assertNull(vm.error)
                val result=requireNotNull(vm.selected)
                saved=result
                val out=ctx.readSource(result.uri,Kind.VIDEO)
                assertTrue(result.detail.startsWith("Ultra"))
                assertEquals(1080,out.short)
                assertTrue(out.audio)
                assertTrue(out.bytes in 1 until s.bytes)
                assertTrue(File(dir,"exports").listFiles().orEmpty().isEmpty())
                val copy=File(dir,"gallery.mp4")
                ctx.contentResolver.openInputStream(result.uri)!!.use { stream ->
                    copy.outputStream().use { stream.copyTo(it) }
                }
                Log.i("SiftUltra","Gallery: ${s.bytes} to ${out.bytes}, ${result.detail}")
            }
        } finally {
            saved?.let { ctx.contentResolver.delete(it.uri,null,null) }
            ctx.prefs().edit().putString("recent",previous).commit()
        }
    }
    private fun node(text:String,attempts:Int=100):AccessibilityNodeInfo {
        fun search(view:AccessibilityNodeInfo):AccessibilityNodeInfo? {
            if(view.text?.toString()==text || view.contentDescription?.toString()==text) return view
            for(i in 0 until view.childCount) {
                val child=view.getChild(i) ?: continue
                search(child)?.let { return it }
            }
            return null
        }
        repeat(attempts) {
            val root=instrumentation.uiAutomation.rootInActiveWindow
            val hit=root?.let(::search)
            if(hit!=null) return hit
            Thread.sleep(150)
        }
        error("Missing control: $text")
    }
    private fun click(text:String) {
        var hit=node(text)
        while(!hit.isClickable) hit=requireNotNull(hit.parent)
        assertTrue(hit.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        Thread.sleep(300)
    }
    @Test fun editor() {
        val s=input()
        ActivityScenario.launch(MainActivity::class.java).use { a ->
            lateinit var vm:Studio
            a.onActivity { vm=ViewModelProvider(it)[Studio::class.java]; vm.pick=Kind.VIDEO; vm.open(s.uri) }
            for(i in 0..200) { if(!vm.loading) break; Thread.sleep(100) }
            assertNotNull(vm.source)
            click("Ultra")
            Thread.sleep(1000)
            assertTrue(vm.options.ultra)
            val image=instrumentation.uiAutomation.takeScreenshot()
            File(dir,"ultra-editor.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
            image.recycle()
            click("Preview Ultra")
            node("Back to settings",1000)
            Thread.sleep(1000)
            val preview=instrumentation.uiAutomation.takeScreenshot()
            File(dir,"ultra-player.png").outputStream().use { preview.compress(Bitmap.CompressFormat.PNG,100,it) }
            preview.recycle()
            click("Back to settings")
            click("30 MB")
            Thread.sleep(300)
            assertEquals(30,vm.options.targetMb)
            click("Standard")
            Thread.sleep(300)
            assertFalse(vm.options.ultra)
            assertTrue(ctx.cacheDir.listFiles().orEmpty().none { it.name.startsWith("ultra-sample-") })
        }
    }
}
