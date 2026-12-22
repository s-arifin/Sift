package dev.sift.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BatchTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context=instrumentation.targetContext
    private fun waitFor(condition:()->Boolean) {
        repeat(3000) {
            if(condition()) return
            Thread.sleep(60)
        }
        error("Batch test timed out at ${Exports.state.value}")
    }
    private fun capture(label:String) {
        if(InstrumentationRegistry.getArguments().getString("screens")!="yes") return
        Thread.sleep(450)
        val image=instrumentation.uiAutomation.takeScreenshot() ?: return
        File(context.cacheDir,"batch-$label.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
        image.recycle()
    }
    private fun create(name:String,w:Int,h:Int):File {
        val bmp=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bmp)
        val paint=Paint().apply { shader=LinearGradient(0f,0f,w.toFloat(),h.toFloat(),0xff2922b4.toInt(),0xffffd067.toInt(),Shader.TileMode.CLAMP) }
        canvas.drawPaint(paint)
        paint.shader=null
        paint.color=0xffffe9c0.toInt()
        canvas.drawCircle(w*.7f,h*.35f,h*.19f,paint)
        val file=File(context.cacheDir,name)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        bmp.recycle()
        return file
    }

    @Test fun batchWorkflow() {
        val before=context.history()
        val last=context.prefs().getString("lastBatch",null)
        val images=listOf(create("Coast.png",1600,900),create("Dawn.png",1024,1536),create("Sunrise.png",800,600))
        val small=File(context.cacheDir,"small.mp4")
        val large=File(context.cacheDir,"test4k.mp4")
        try {
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                lateinit var vm:Studio
                activity.onActivity { vm=ViewModelProvider(it)[Studio::class.java]; vm.tree=null }
                fun load(kind:Kind,files:List<File>) {
                    activity.onActivity { vm.pick=kind; vm.open(files.map(Uri::fromFile)) }
                    waitFor { vm.error!=null || !vm.loading && vm.source!=null && !vm.preparing }
                    assertNull(vm.error)
                    assertEquals(files.distinct().size,vm.inputs.size)
                }
                fun finish():BatchReport {
                    waitFor { vm.report!=null || vm.error!=null }
                    assertNull(vm.error)
                    val report=vm.report!!
                    assertEquals(report.before-report.after,report.difference)
                    assertEquals(report.completed.sumOf { it.before },report.before)
                    assertEquals(report.completed.sumOf { context.contentResolver.openFileDescriptor(it.uri,"r")!!.use { f->f.statSize } },report.after)
                    assertEquals(report.summary,context.prefs().getString("lastBatch",null))
                    Log.i("SiftBatch","${report.summary} · ${report.before} to ${report.after} · failed ${report.failed} · canceled ${report.remaining}")
                    return report
                }
                load(Kind.PHOTO,images+images.first())
                activity.onActivity { vm.change(vm.options.copy(format=Format.JPEG,quality=71,scale=50)) }
                waitFor { !vm.preparing }
                activity.onActivity { vm.review(vm.inputs,vm.inputs[1]) }
                waitFor { !vm.loading && !vm.preparing }
                assertEquals(71,vm.options.quality)
                assertEquals(1,vm.inputs.count { it.thumb!=null })
                val previewSize=vm.preview!!.file.length()
                capture("photos")
                activity.onActivity { vm.start() }
                val photos=finish()
                assertEquals(images.sumOf { it.length() },photos.before)
                assertEquals(3,photos.completed.size)
                assertEquals(previewSize,photos.completed[1].after)
                assertEquals(listOf(800,512,400),photos.completed.map { context.readSource(it.uri,Kind.PHOTO).w })
                assertTrue(photos.completed.all { it.mime=="image/jpeg" })
                capture("result")
                load(Kind.PHOTO,images)
                activity.onActivity { vm.review(vm.inputs.take(2),vm.inputs.first()) }
                waitFor { !vm.loading && !vm.preparing }
                assertEquals(2,vm.inputs.size)
                activity.onActivity { vm.reset() }
                load(Kind.PHOTO,images)
                images[1].delete()
                activity.onActivity { vm.start() }
                val failed=finish()
                assertEquals(1,failed.failed)
                assertEquals(2,failed.completed.size)
                assertEquals(images[0].length()+images[2].length(),failed.before)
                assertNotNull(failed.items[2].saved)
                if(large.exists() && small.exists()) {
                    load(Kind.VIDEO,listOf(small,large))
                    assertEquals(1080,vm.options.side)
                    activity.onActivity { vm.change(vm.options.copy(muted=true,mbps=3.5f)) }
                    capture("video")
                    activity.onActivity { vm.start() }
                    waitFor { Exports.state.value.position==2 || vm.report!=null }
                    capture("progress")
                    val videos=finish()
                    assertEquals(2,videos.completed.size)
                    assertEquals(large.length()+small.length(),videos.before)
                    val saved=videos.completed.map { context.readSource(it.uri,Kind.VIDEO) }
                    assertEquals(listOf(360,1080),saved.map { it.short })
                    assertTrue(saved.none { it.audio })
                    load(Kind.VIDEO,listOf(small,large))
                    activity.onActivity { vm.start() }
                    waitFor { Exports.state.value.position==2 }
                    activity.onActivity { Exports.cancel() }
                    val partial=finish()
                    assertEquals(1,partial.remaining)
                    assertEquals(1,partial.completed.size)
                    assertEquals(small.length(),partial.before)
                    capture("partial")
                }
            }
        } finally {
            context.history().filterNot { it in before }.forEach { context.contentResolver.delete(it.uri,null,null) }
            val json=org.json.JSONArray()
            before.forEach { json.put(it.json()) }
            context.prefs().edit().putString("recent",json.toString()).putString("lastBatch",last).commit()
            images.forEach { it.delete() }
        }
    }
}
