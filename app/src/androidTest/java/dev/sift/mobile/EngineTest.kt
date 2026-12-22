package dev.sift.mobile

import android.graphics.*
import android.net.Uri
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.graphics.image.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile
import kotlin.random.Random

class EngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir get() = context.cacheDir
    @Test fun photosAndDocs() {
        val b = Bitmap.createBitmap(1250,920,Bitmap.Config.ARGB_8888)
        val random = Random(5)
        b.setPixels(IntArray(b.width*b.height) { random.nextInt() or Color.BLACK },0,b.width,0,0,b.width,b.height)
        b.setHasAlpha(false)
        val original=File(dir,"engine.png")
        original.outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
        val out=File(dir,"result.bin")
        val image=Source(Uri.fromFile(original),original.name,original.length(),Kind.PHOTO,b.width,b.height)
        for(format in Format.entries) {
            val count=context.photo(image,Options(format=format,colors=if(format==Format.PNG) 32 else 0,scale=50),out) {}
            val decoded = BitmapFactory.decodeFile(out.path)
            assertEquals(625,decoded.width)
            assertEquals(460,decoded.height)
            if(format==Format.PNG) {
                val pixels=IntArray(625*460)
                decoded.getPixels(pixels,0,625,0,0,625,460)
                assertTrue(pixels.distinct().size in 2..32)
                assertEquals(32,count)
            }
            Log.i("SiftTest","$format ${original.length()} -> ${out.length()}")
        }
        context.pack(image,Options(),out) {}
        ZipFile(out).use { z -> assertArrayEquals(original.readBytes(),z.getInputStream(z.getEntry(original.name)).readBytes()) }
        PDFBoxResourceLoader.init(context)
        val pdf=File(dir,"sample.pdf")
        PDDocument().use { doc ->
            val page=PDPage()
            doc.addPage(page)
            PDPageContentStream(doc,page).use { it.drawImage(JPEGFactory.createFromImage(doc,b,.99f),0f,0f,500f,400f) }
            doc.save(pdf)
        }
        val input=Source(Uri.fromFile(pdf),pdf.name,pdf.length(),Kind.PDF)
        context.reducePdf(input,Options(pdfEdge=900,quality=67),out) {}
        Log.i("SiftTest","PDF ${pdf.length()} -> ${out.length()}")
        assertTrue(out.length()<pdf.length())
        PDDocument.load(out).use { doc ->
            val r=doc.getPage(0).resources
            assertEquals(900,(r.getXObject(r.xObjectNames.first()) as PDImageXObject).image.width)
        }
        listOf(pdf,original,out).forEach { it.delete() }
    }
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun video() = runBlocking {
        val original=File(dir,"test4k.mp4")
        org.junit.Assume.assumeTrue(original.exists())
        val input=context.readSource(Uri.fromFile(original),Kind.VIDEO)
        for(hevc in listOf(false,true)) {
            val out=File(dir,if(hevc) "h265.mp4" else "h264.mp4")
            out.delete()
            val options=input.suggest(input.defaults().copy(hevc=hevc,muted=hevc))
            val start=System.nanoTime()
            val result=context.convertVideo(input,options,out) {}
            val ms=(System.nanoTime()-start)/1000000
            val after=context.readSource(Uri.fromFile(out),Kind.VIDEO)
            Log.i("SiftTest","Video ${result.videoEncoderName} ${after.w}x${after.h} ${after.duration} ms, ${result.videoFrameCount} frames, audio ${after.audio}, ${original.length()} -> ${out.length()} in $ms ms")
            assertEquals(1920,after.w)
            assertEquals(1080,after.h)
            assertEquals(!hevc,after.audio)
            assertTrue(out.length() in 1 until original.length())
            assertTrue(kotlin.math.abs(after.duration-input.duration)<150)
        }
    }
}
