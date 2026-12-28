package com.kittyprint.app

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import kotlin.math.roundToInt

data class TextStyleOptions(val font: String = "sans-serif", val size: Int = 26, val bold: Boolean = false, val italic: Boolean = false, val underline: Boolean = false, val align: String = "Left", val margin: Int = 16, val spacing: Float = 1.15f, val border: Boolean = false, val separator: Boolean = false, val length: Int = 0)
object Render {
    fun blank(w: Int,h: Int) = Bitmap.createBitmap(w,h.coerceIn(1,12000),Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
    fun text(value: String, width: Int, options: TextStyleOptions, image: Bitmap? = null): Bitmap {
        val margin = options.margin.coerceIn(0,width/3)
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color=Color.BLACK; textSize=options.size.toFloat()
            typeface=Typeface.create(options.font, (if(options.bold) Typeface.BOLD else 0) or (if(options.italic) Typeface.ITALIC else 0))
            isUnderlineText=options.underline
        }
        val layout = StaticLayout.Builder.obtain(value,0,value.length,p,width-2*margin)
            .setAlignment(when(options.align){"Centre" -> Layout.Alignment.ALIGN_CENTER; "Right" -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL})
            .setLineSpacing(0f,options.spacing).setIncludePad(true).build()
        val imgH = image?.let { ((width-2*margin).toFloat()*it.height/it.width).roundToInt().coerceAtMost(2000) } ?: 0
        val h = maxOf(options.length, layout.height+2*margin+imgH+(if(options.separator) 16 else 0),16)
        require(h<=12000) { "Text is too long for one print. Split it into shorter sections." }
        val b=blank(width,h); val c=Canvas(b)
        c.save(); c.translate(margin.toFloat(),margin.toFloat()); layout.draw(c); c.restore()
        if(options.separator) c.drawLine(margin.toFloat(),(margin+layout.height+6).toFloat(),(width-margin).toFloat(),(margin+layout.height+6).toFloat(),Paint().apply { strokeWidth=2f })
        if(image!=null) c.drawBitmap(image,null,Rect(margin,margin+layout.height+(if(options.separator) 16 else 0),width-margin,margin+layout.height+(if(options.separator) 16 else 0)+imgH),Paint(Paint.FILTER_BITMAP_FLAG))
        if(options.border) c.drawRect(2f,2f,width-3f,h-3f,Paint().apply { style=Paint.Style.STROKE; strokeWidth=3f; color=Color.BLACK })
        return b
    }
    fun image(ctx: Context,uri: Uri,crop: CropBounds=CropBounds(),maxWidth:Int=4096,maxHeight:Int=4096): Bitmap {
        fun scaleFor(region:CropPixels)=minOf(1.0,maxWidth.toDouble()/region.width,maxHeight.toDouble()/region.height)
        if(android.os.Build.VERSION.SDK_INT>=28) return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver,uri)){ decoder, info, _ ->
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            val width=info.size.width
            val height=info.size.height
            // Downsample according to the selected area, not the entire original photo.
            val scale=scaleFor(crop.pixels(width,height))
            val w=(width*scale).roundToInt().coerceAtLeast(1)
            val h=(height*scale).roundToInt().coerceAtLeast(1)
            if(w!=width||h!=height)decoder.setTargetSize(w,h)
            val region=crop.pixels(w,h)
            if(crop!=CropBounds())decoder.setCrop(Rect(region.left,region.top,region.right,region.bottom))
        }
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it,null,bounds) }
        require(bounds.outWidth>0&&bounds.outHeight>0) { "Unsupported image" }
        val region=crop.pixels(bounds.outWidth,bounds.outHeight)
        var sample=1
        val scale=scaleFor(region)
        while(sample*2<=1.0/scale)sample*=2
        val options=BitmapFactory.Options().apply { inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888 }
        val bitmap=if(crop==CropBounds()) {
            ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it,null,options) }
        } else {
            // Region decoding avoids allocating an entire high-resolution photo on older Android versions.
            val decoded=runCatching {
                ctx.contentResolver.openInputStream(uri)!!.use { stream ->
                    val decoder=requireNotNull(BitmapRegionDecoder.newInstance(stream,false))
                    try {decoder.decodeRegion(Rect(region.left,region.top,region.right,region.bottom),options)}
                    finally {decoder.recycle()}
                }
            }.getOrNull()
            decoded ?: run {
                // Some formats, such as GIF, do not support region decoding.
                while((bounds.outWidth.toLong()/sample)*(bounds.outHeight.toLong()/sample)>16_000_000L)sample*=2
                options.inSampleSize=sample
                val full=ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it,null,options) }
                    ?: error("Unsupported image")
                val area=crop.pixels(full.width,full.height)
                Bitmap.createBitmap(full,area.left,area.top,area.width,area.height)
            }
        } ?: error("Unsupported image")
        val finalScale=scaleFor(CropBounds().pixels(bitmap.width,bitmap.height))
        return if(finalScale<1)Bitmap.createScaledBitmap(bitmap,(bitmap.width*finalScale).roundToInt().coerceAtLeast(1),
            (bitmap.height*finalScale).roundToInt().coerceAtLeast(1),true) else bitmap
    }
    fun fit(source: Bitmap,width: Int,margin: Int=0,scale: Float=1f,rotation: Int=0,crop: Float=0f): Bitmap {
        val dx=(source.width*crop.coerceIn(0f,.4f)).toInt()
        val dy=(source.height*crop.coerceIn(0f,.4f)).toInt()
        val trimmed=Bitmap.createBitmap(source,dx,dy,source.width-2*dx,source.height-2*dy)
        val rotated=if(rotation%360==0) trimmed else Bitmap.createBitmap(trimmed,0,0,trimmed.width,trimmed.height,Matrix().apply { postRotate(rotation.toFloat()) },true)
        val w=((width-2*margin.coerceIn(0,width/3))*scale.coerceIn(.2f,1f)).roundToInt().coerceAtLeast(1)
        val h=(w.toDouble()*rotated.height/rotated.width).roundToInt().coerceAtLeast(1)
        require(h+2*margin<=12000) { "Image is too long. Reduce scale or crop it into sections." }
        val b=blank(width,h+2*margin); val x=(width-w)/2
        Canvas(b).drawBitmap(rotated,null,Rect(x,margin,x+w,margin+h),Paint(Paint.FILTER_BITMAP_FLAG))
        return b
    }
    fun raster(b: Bitmap,tone: Tone): Raster {
        val px=IntArray(b.width*b.height)
        b.getPixels(px,0,b.width,0,0,b.width,b.height)
        return Mono.convert(b.width,b.height,px,tone)
    }
    fun bitmap(r: Raster)=Bitmap.createBitmap(Mono.pixels(r),r.width,r.height,Bitmap.Config.ARGB_8888)
    fun code(value: String,format: BarcodeFormat,width: Int): Bitmap {
        require(value.isNotBlank()) { "Enter a value first" }
        val qr=format==BarcodeFormat.QR_CODE
        val hints=mapOf(EncodeHintType.MARGIN to if(qr) 4 else 20, EncodeHintType.CHARACTER_SET to "UTF-8")
        val natural=MultiFormatWriter().encode(value,format,1,if(qr) 1 else 80,hints)
        val w=width-16
        require(natural.width*2<=w) { "Code is too wide for reliable two-dot modules. Shorten the value." }
        val scale=w/natural.width
        val targetW=natural.width*scale
        val targetH=if(qr) natural.height*scale else 96
        val b=blank(width,targetH+16)
        val c=Canvas(b); val p=Paint().apply { color=Color.BLACK }
        for(y in 0 until if(qr) natural.height else 1) for(x in 0 until natural.width) if(natural[x,y]) {
            val left=(width-targetW)/2+x*scale
            c.drawRect(left.toFloat(),(8+y*scale).toFloat(),(left+scale).toFloat(),(if(qr) 8+(y+1)*scale else 8+targetH).toFloat(),p)
        }
        return b
    }
    fun pdf(ctx: Context,uri: Uri, page: Int,width: Int,margin: Int): Pair<Bitmap,Int> {
        val file=ctx.contentResolver.openFileDescriptor(uri,"r") ?: error("Cannot open PDF")
        PdfRenderer(file).use { renderer ->
            require(page in 0 until renderer.pageCount) { "Choose a page from 1 to ${renderer.pageCount}" }
            renderer.openPage(page).use { p ->
                val w=width-2*margin
                val h=(w.toDouble()*p.height/p.width).roundToInt().coerceIn(1,12000)
                val b=blank(w,h); p.render(b,null,null,PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                return fit(b,width,margin) to renderer.pageCount
            }
        }
    }
    fun test(width: Int): Bitmap {
        val b=blank(width,110); val c=Canvas(b)
        val p=Paint().apply { color=Color.BLACK; textSize=22f; typeface=Typeface.create("sans-serif",Typeface.BOLD); isAntiAlias=false }
        c.drawRect(2f,2f,width-2f,4f,p); c.drawRect(2f,106f,width-2f,108f,p)
        c.drawRect(2f,2f,4f,108f,p); c.drawRect(width-4f,2f,width-2f,108f,p)
        c.drawText("KittyPrint  •  ${width} dots",12f,30f,p)
        p.textSize=15f; c.drawText("LEFT  →  RIGHT",12f,52f,p)
        for(i in 0..7) { val x=12+i*(width-24)/8; for(j in 0..5) for(k in 0..5) if((j+k+i)%2==0) c.drawRect((x+j*3).toFloat(),(68+k*3).toFloat(),(x+j*3+3).toFloat(),(71+k*3).toFloat(),p) }
        return b
    }
}
