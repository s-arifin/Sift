package dev.sift.mobile

import android.graphics.*
import android.net.Uri
import android.provider.MediaStore
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class WorkflowTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context=instrumentation.targetContext
    private fun await(cond:()->Boolean) {
        repeat(300) {
            if(cond()) return
            Thread.sleep(100)
        }
        error("Timed out")
    }
    private fun capture(name:String) {
        if(InstrumentationRegistry.getArguments().getString("screens")!="yes") return
        Thread.sleep(600)
        val screen=instrumentation.uiAutomation.takeScreenshot() ?: return
        File(context.cacheDir,"shot-$name.png").outputStream().use {
            screen.compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
    @Test fun galleryRoundTrip() {
        val video=File(context.cacheDir,"test4k.mp4")
        org.junit.Assume.assumeTrue(video.isFile)
        val photo=File(context.cacheDir,"sample.jpg")
        val before=context.prefs().getString("recent",null)
        val frame=context.readSource(Uri.fromFile(video),Kind.VIDEO).thumb!!
        photo.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG,98,it) }
        val created=mutableListOf<Uri>()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                lateinit var vm:Studio
                activity.onActivity { vm=ViewModelProvider(it)[Studio::class.java]; vm.tree=null }
                capture("home")
                for(file in listOf(photo,video)) {
                    val kind=if(file==photo) Kind.PHOTO else Kind.VIDEO
                    activity.onActivity { vm.pick=kind; vm.open(Uri.fromFile(file)) }
                    await { vm.error!=null || (vm.source!=null && !vm.loading && !vm.preparing) }
                    assertNull(vm.error)
                    capture(kind.name)
                    if(kind==Kind.PHOTO) {
                        activity.onActivity { vm.change(vm.options.copy(format=Format.PNG,colors=32)) }
                        await { !vm.preparing }
                        assertEquals(32,vm.preview?.count)
                        capture("palette")
                    }
                    activity.onActivity { vm.start() }
                    if(kind==Kind.VIDEO) capture("progress")
                    await { vm.error!=null || vm.selected!=null }
                    assertNull(vm.error)
                    val saved=vm.selected!!
                    created+=saved.uri
                    val loaded=context.readSource(saved.uri,kind)
                    assertEquals(saved.after,loaded.bytes)
                    assertEquals(if(kind==Kind.PHOTO) frame.width else 1920,loaded.w)
                    val path=MediaStore.MediaColumns.RELATIVE_PATH
                    context.contentResolver.query(saved.uri,arrayOf(path),null,null,null)!!.use {
                        assertTrue(it.moveToFirst())
                        assertTrue(it.getString(0).endsWith("/Sift/"))
                    }
                    capture("done-$kind")
                    activity.onActivity { vm.reset() }
                }
                capture("recent")
            }
        } finally {
            created.forEach { context.contentResolver.delete(it,null,null) }
            context.prefs().edit().putString("recent",before).commit()
            photo.delete()
        }
    }
}
