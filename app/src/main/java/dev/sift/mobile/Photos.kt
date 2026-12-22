package dev.sift.mobile

import android.content.Context
import android.graphics.*
import kotlinx.coroutines.*
import java.io.*
import java.util.zip.*
import kotlin.math.*

data class Preview(val file: File, val bitmap: Bitmap, val count: Int, val options: Options)

// Count distinct decoded RGB values using one bit per possible 24-bit color.
suspend fun Context.rgbCount(uri: android.net.Uri): Int {
    val bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)) { d,info,_ ->
        require(info.size.width.toLong()*info.size.height<=photoLimit())
        d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
        d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }
    try {
        val seen=java.util.BitSet(1 shl 24)
        val row=IntArray(bitmap.width)
        for(y in 0 until bitmap.height) {
            if(y%64==0) currentCoroutineContext().ensureActive()
            bitmap.getPixels(row,0,row.size,0,y,row.size,1)
            for(pixel in row) seen.set(pixel and 0xffffff)
        }
        return seen.cardinality()
    } finally { bitmap.recycle() }
}

fun Context.photo(s: Source, o: Options, out: File, check: ()->Unit): Int {
    val (w,h) = s.dimensions(o)
    require(w.toLong()*h <= photoLimit()) { "Choose a smaller resolution to fit this phone’s memory." }
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,s.uri)) { d,_,_ ->
        d.setTargetSize(w,h)
        d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        d.isMutableRequired = true
    }
    try {
        check()
        if ((o.format == Format.JPEG || o.colors > 0) && bitmap.hasAlpha()) {
            Canvas(bitmap).drawColor(Color.WHITE,PorterDuff.Mode.DST_OVER)
            bitmap.setHasAlpha(false)
        }
        var count = 0
        out.outputStream().buffered(65536).use { stream ->
            if(o.colors > 0) {
                count = indexed(bitmap,o.colors,DataOutputStream(stream),check)
            } else {
                val format = when(o.format) {
                    Format.JPEG -> Bitmap.CompressFormat.JPEG
                    Format.WebP -> if(android.os.Build.VERSION.SDK_INT>=30) Bitmap.CompressFormat.WEBP_LOSSY else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                    Format.PNG -> Bitmap.CompressFormat.PNG
                }
                require(bitmap.compress(format,o.quality,stream)) { "Cannot encode this image." }
            }
        }
        return count
    } finally { bitmap.recycle() }
}

fun Context.makePreview(s: Source,o: Options,check: ()->Unit): Preview {
    val out = File.createTempFile("sift-preview-", ".${o.format.ext}",cacheDir)
    try {
        val n = photo(s,o,out,check)
        check()
        val (w,h) = s.dimensions(o)
        var sample = 1
        while (max(w,h)/sample > 2000) sample *= 2
        val image = BitmapFactory.decodeFile(out.path,BitmapFactory.Options().apply { inSampleSize=sample })
            ?: error("Could not render preview.")
        return Preview(out,image,n,o)
    } catch(t: Throwable) { out.delete(); throw t }
}

// Weighted median cut on 5-bit RGB bins. A lookup table avoids a per-pixel palette search.
private fun indexed(b: Bitmap, limit: Int, output: DataOutputStream, check: ()->Unit): Int {
    val w = b.width
    val h = b.height
    val hist = IntArray(32768)
    val red = LongArray(hist.size)
    val green = LongArray(hist.size)
    val blue = LongArray(hist.size)
    val row = IntArray(w)
    fun bin(c: Int) = ((c ushr 9) and 31744) or ((c ushr 6) and 992) or ((c ushr 3) and 31)
    for(y in 0 until h) {
        if(y%64==0) check()
        b.getPixels(row,0,w,0,y,w,1)
        for(c in row) {
            val i = bin(c)
            hist[i]++
            red[i] += ((c ushr 16) and 255).toLong()
            green[i] += ((c ushr 8) and 255).toLong()
            blue[i] += (c and 255).toLong()
        }
    }
    class Box(val keys: List<Int>) {
        val weight = keys.sumOf { hist[it] }
        var axis = 0
        var range = 0
        init {
            for(shift in intArrayOf(5,10,0)) {
                val span = keys.maxOf { (it shr shift) and 31 } - keys.minOf { (it shr shift) and 31 }
                if(span>range) { axis=shift; range=span }
            }
        }
        val score get() = range * sqrt(weight.toDouble())
    }
    val boxes = mutableListOf(Box(hist.indices.filter { hist[it]>0 }))
    while(boxes.size < limit) {
        val box = boxes.maxBy { it.score }
        if(box.range==0) break
        val freq = IntArray(32)
        fun component(i:Int) = (i shr box.axis) and 31
        for(i in box.keys) freq[component(i)] += hist[i]
        var sum=0
        var cut=0
        var best=Int.MAX_VALUE
        for(i in 0..30) {
            sum += freq[i]
            val diff = abs(2*sum-box.weight)
            if(sum>0 && sum<box.weight && diff<best) { best=diff; cut=i }
        }
        val (left,right) = box.keys.partition { component(it)<=cut }
        boxes.remove(box)
        boxes.add(Box(left)); boxes.add(Box(right))
    }
    val lookup = ByteArray(hist.size)
    val palette = ByteArray(boxes.size*3)
    boxes.forEachIndexed { index,box ->
        for(i in box.keys) lookup[i] = index.toByte()
        listOf(red,green,blue).forEachIndexed { j,values ->
            palette[index*3+j] = (box.keys.sumOf { values[it] } / box.weight).toByte()
        }
    }
    fun chunk(tag:String, data:ByteArray, size:Int = data.size) {
        val key = tag.toByteArray(Charsets.US_ASCII)
        val crc = CRC32().apply { update(key); update(data,0,size) }
        output.writeInt(size); output.write(key); output.write(data,0,size); output.writeInt(crc.value.toInt())
    }
    output.writeLong(0x89504E470D0A1A0AuL.toLong())
    val header = ByteArrayOutputStream()
    DataOutputStream(header).run { writeInt(w); writeInt(h); write(byteArrayOf(8,3,0,0,0)) }
    chunk("IHDR",header.toByteArray())
    chunk("PLTE",palette)
    val deflater = Deflater(4)
    val buffer = ByteArray(65536)
    val indices = ByteArray(w+1)
    fun drain() {
        val n = deflater.deflate(buffer)
        if(n>0) chunk("IDAT",buffer,n)
    }
    try {
        for(y in 0 until h) {
            if(y%64==0) check()
            b.getPixels(row,0,w,0,y,w,1)
            for(x in row.indices) indices[x+1] = lookup[bin(row[x])]
            deflater.setInput(indices)
            while(!deflater.needsInput()) drain()
        }
        deflater.finish()
        while(!deflater.finished()) drain()
    } finally { deflater.end() }
    chunk("IEND",ByteArray(0))
    return boxes.size
}
