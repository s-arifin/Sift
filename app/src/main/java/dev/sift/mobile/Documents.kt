package dev.sift.mobile

import android.content.Context
import android.graphics.Bitmap
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.*
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.*
import java.io.File
import java.util.zip.*
import kotlin.math.*

fun Context.pack(s: Source, o: Options, out: File, update: (Int)->Unit) {
    ZipOutputStream(out.outputStream().buffered(65536)).use { zip ->
        zip.setLevel(o.zip)
        zip.putNextEntry(ZipEntry(s.name.substringAfterLast('/').substringAfterLast('\\').takeUnless { it in listOf("",".","..") } ?: "file"))
        requireNotNull(contentResolver.openInputStream(s.uri)).use { input ->
            val data=ByteArray(131072)
            var written=0L
            while(true) {
                val n=input.read(data)
                if(n<0) break
                zip.write(data,0,n)
                written+=n
                update(if(s.bytes>0) (written*100/s.bytes).toInt() else 0)
            }
        }
        zip.closeEntry()
    }
}

fun Context.reducePdf(s: Source,o: Options,out: File, update: (Int)->Unit) {
    PDFBoxResourceLoader.init(applicationContext)
    val policy=MemoryUsageSetting.setupMixed(16L*1024*1024).setTempDir(cacheDir)
    requireNotNull(contentResolver.openInputStream(s.uri)).buffered().use { input ->
        PDDocument.load(input,policy).use { doc ->
            require(!doc.isEncrypted && doc.signatureDictionaries.isEmpty()) { "Choose an unsigned, unlocked PDF." }
            val seen = hashSetOf<COSDictionary>()
            val replacements = hashMapOf<COSStream,PDImageXObject?>()
            fun optimize(image: PDImageXObject): PDImageXObject? {
                val stream = image.cosObject
                if (stream.length<8192 || image.isStencil || stream.containsKey(COSName.SMASK) ||
                    stream.getDictionaryObject(COSName.FILTER).toString().contains("JPXDecode") ||
                    stream.containsKey(COSName.MASK) || stream.containsKey(COSName.DECODE) ||
                    image.bitsPerComponent != 8 || image.width.toLong()*image.height !in 1L..photoLimit() ||
                    image.colorSpace.numberOfComponents !in listOf(1,3)) return null
                val original = image.image ?: return null
                val ratio = min(1f,o.pdfEdge.toFloat()/max(original.width,original.height))
                val scaled = Bitmap.createScaledBitmap(original,max(1,(original.width*ratio).roundToInt()),
                    max(1,(original.height*ratio).roundToInt()),true)
                return try {
                    JPEGFactory.createFromImage(doc,scaled,o.quality/100f).takeIf { it.cosObject.length < stream.length }
                } finally { if(scaled!==original) scaled.recycle() }
            }
            fun scan(resources: PDResources?, page: Int) {
                if(resources==null || !seen.add(resources.cosObject)) return
                for(key in resources.xObjectNames.toList()) {
                    update(page)
                    when(val item=resources.getXObject(key)) {
                        is PDFormXObject -> scan(item.resources,page)
                        is PDImageXObject -> {
                            val ref=item.cosObject
                            if(!replacements.containsKey(ref)) replacements[ref]=try { optimize(item) } catch(_:Exception) { null }
                            replacements[ref]?.let { resources.put(key,it) }
                        }
                    }
                }
            }
            doc.pages.forEachIndexed { i,page ->
                val percent = i*95 / doc.numberOfPages
                update(percent)
                scan(page.resources,percent)
            }
            update(96)
            doc.save(out)
        }
    }
}
