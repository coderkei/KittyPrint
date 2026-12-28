package com.kittyprint.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.google.zxing.BarcodeFormat
import java.util.UUID
import kotlin.math.roundToInt

const val MAX_ROLL_DOTS = 12000
const val MIN_ROLL_DOTS = 80

data class RollBounds(val x:Int,val y:Int,val width:Int,val height:Int) {
    val bottom get()=y+height
    fun moveTo(x:Int,y:Int,pageWidth:Int,pageHeight:Int)=copy(
        x=x.coerceIn(0,(pageWidth-width).coerceAtLeast(0)),
        y=y.coerceIn(0,(pageHeight-height).coerceAtLeast(0)))
    fun maxWidth(pageWidth:Int,pageHeight:Int):Int = minOf(pageWidth-x,((pageHeight-y)/(height.toDouble()/width)).toInt()).coerceAtLeast(1)
    fun resizeTo(w:Int,pageWidth:Int,pageHeight:Int):RollBounds {
        val ratio=height.toDouble()/width
        val maxWidth=maxWidth(pageWidth,pageHeight)
        val newWidth=w.coerceIn(minOf(16,maxWidth),maxWidth)
        return copy(width=newWidth,height=(newWidth*ratio).roundToInt().coerceIn(1,pageHeight-y))
    }
}
data class RollLayer(
    val id:String=UUID.randomUUID().toString(),
    val name:String,
    val source:Bitmap,
    val bounds:RollBounds,
    val kind:String="image",
    val value:String="",
    val tone:Tone=Tone()
)
data class RollDocument(val width:Int,val height:Int=640,val layers:List<RollLayer> = emptyList()) {
    init { require(width in 8..384 && height in MIN_ROLL_DOTS..MAX_ROLL_DOTS) }
    val contentBottom get()=layers.maxOfOrNull{it.bounds.bottom} ?: 0
    fun length(requested:Int)=copy(height=requested.coerceIn(maxOf(MIN_ROLL_DOTS,contentBottom),MAX_ROLL_DOTS))
    fun growToFit(bounds:RollBounds)=copy(height=maxOf(height,bounds.bottom).coerceAtMost(MAX_ROLL_DOTS))
    fun atWidth(newWidth:Int):RollDocument {
        if(width==newWidth)return this
        val scale=newWidth.toFloat()/width
        val newHeight=(height*scale).roundToInt().coerceIn(MIN_ROLL_DOTS,MAX_ROLL_DOTS)
        val mapped=layers.map { layer ->
            val b=layer.bounds
            val x=(b.x*scale).roundToInt().coerceIn(0,newWidth-1)
            val y=(b.y*scale).roundToInt().coerceIn(0,newHeight-1)
            layer.copy(bounds=RollBounds(x,y,(b.width*scale).roundToInt().coerceIn(1,newWidth-x),(b.height*scale).roundToInt().coerceIn(1,newHeight-y)))
        }
        return RollDocument(newWidth,newHeight,mapped)
    }
}
data class RollDraft(val document:RollDocument,val name:String="Custom layout",val savedId:String?=null)
object RollRender {
    fun add(doc:RollDocument,source:Bitmap,name:String,kind:String="image",value:String=""):RollDocument {
        require(doc.layers.size<24) {"A layout can contain up to 24 elements."}
        val w=(doc.width*0.8f).roundToInt().coerceAtLeast(1)
        val scale=minOf(w.toFloat()/source.width,(MAX_ROLL_DOTS-16).toFloat()/source.height)
        val width=(source.width*scale).roundToInt().coerceIn(1,doc.width)
        val height=if(kind=="qr") width else (source.height*scale).roundToInt().coerceIn(1,MAX_ROLL_DOTS-16)
        val y=(doc.contentBottom+8).coerceAtMost(MAX_ROLL_DOTS-height)
        val b=RollBounds((doc.width-width)/2,y,width,height)
        return doc.copy(height=maxOf(doc.height,b.bottom+8).coerceAtMost(MAX_ROLL_DOTS),layers=doc.layers+RollLayer(name=name,source=source,bounds=b,kind=kind,value=value,tone=Tone(if(kind=="image") Dither.FLOYD else Dither.THRESHOLD)))
    }
    fun layer(item:RollLayer):Bitmap {
        val b=item.bounds
        val target=Render.blank(b.width,b.height)
        val canvas=Canvas(target)
        val source=if(item.kind=="qr") Render.code(item.value,BarcodeFormat.QR_CODE,b.width) else item.source
        if(item.kind=="qr"){
            require(source.height<=b.height) {"Make the QR code box larger."}
            canvas.drawBitmap(source,0f,((b.height-source.height)/2).toFloat(),null)
        } else {
            canvas.drawBitmap(source,null,Rect(0,0,b.width,b.height),Paint(Paint.FILTER_BITMAP_FLAG))
        }
        // Convert at final physical size, not at the preview's screen resolution.
        val pixels=IntArray(b.width*b.height)
        target.getPixels(pixels,0,b.width,0,0,b.width,b.height)
        val tone=if(item.kind=="image") item.tone else Tone(Dither.THRESHOLD)
        if(b.width>=8) return Render.bitmap(Mono.convert(b.width,b.height,pixels,tone))
        val padded=IntArray(8*b.height){i->if(i%8<b.width) pixels[(i/8)*b.width+i%8] else Color.WHITE}
        return Bitmap.createBitmap(Render.bitmap(Mono.convert(8,b.height,padded,tone)),0,0,b.width,b.height)
    }
    fun render(doc:RollDocument):Raster {
        val target=Render.blank(doc.width,doc.height)
        val c=Canvas(target)
        doc.layers.forEach { item -> c.drawBitmap(layer(item),item.bounds.x.toFloat(),item.bounds.y.toFloat(),null) }
        return Render.raster(target,Tone(Dither.THRESHOLD))
    }
}
