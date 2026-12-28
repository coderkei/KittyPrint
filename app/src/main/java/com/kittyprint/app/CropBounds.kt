package com.kittyprint.app

import kotlin.math.ceil
import kotlin.math.floor

data class CropPixels(val left:Int,val top:Int,val right:Int,val bottom:Int) {
    val width get()=right-left
    val height get()=bottom-top
}

data class CropBounds(val left:Float=0f,val top:Float=0f,val right:Float=1f,val bottom:Float=1f) {
    val width get()=right-left
    val height get()=bottom-top

    fun pixels(width:Int,height:Int):CropPixels {
        require(width>0 && height>0)
        val x=floor(left*width.toDouble()).toInt().coerceIn(0,width-1)
        val y=floor(top*height.toDouble()).toInt().coerceIn(0,height-1)
        return CropPixels(x,y,ceil(right*width.toDouble()).toInt().coerceIn(x+1,width),
            ceil(bottom*height.toDouble()).toInt().coerceIn(y+1,height))
    }

    fun move(dx:Float,dy:Float):CropBounds {
        val x=dx.coerceIn(-left,1f-right)
        val y=dy.coerceIn(-top,1f-bottom)
        return CropBounds(left+x,top+y,right+x,bottom+y)
    }

    fun resize(dx:Float,dy:Float,horizontal:Int,vertical:Int,minWidth:Float,minHeight:Float)=CropBounds(
        if(horizontal<0)(left+dx).coerceIn(0f,(right-minWidth).coerceAtLeast(0f)) else left,
        if(vertical<0)(top+dy).coerceIn(0f,(bottom-minHeight).coerceAtLeast(0f)) else top,
        if(horizontal>0)(right+dx).coerceIn((left+minWidth).coerceAtMost(1f),1f) else right,
        if(vertical>0)(bottom+dy).coerceIn((top+minHeight).coerceAtMost(1f),1f) else bottom
    )
}
