package com.kittyprint.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun PhotoPreview(raster:Raster?,updating:Boolean,modifier:Modifier=Modifier) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var expanded by remember { mutableStateOf(false) }
    Column(modifier.padding(horizontal=12.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Print preview",style=MaterialTheme.typography.titleMedium)
                Text(if(updating)"Updating…" else raster?.let{"${it.width} × ${it.height} dots"} ?: "No preview",
                    style=MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick={expanded=true},enabled=raster!=null){Text("Full screen")}
        }
        RasterViewport(raster,zoom,Modifier.weight(1f).fillMaxWidth())
        Box(Modifier.fillMaxWidth().height(3.dp)) {
            if(updating)LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        PreviewZoom(zoom,{zoom=it})
    }
    if(expanded) Dialog(
        onDismissRequest={expanded=false},
        properties=DialogProperties(usePlatformDefaultWidth=false)
    ) {
        var fullZoom by remember { mutableFloatStateOf(1f) }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text("Print preview",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                    TextButton(onClick={expanded=false}){Text("Done")}
                }
                RasterViewport(raster,fullZoom,Modifier.fillMaxWidth().weight(1f))
                PreviewZoom(fullZoom,{fullZoom=it})
            }
        }
    }
}

@Composable
private fun PreviewZoom(zoom:Float,onZoom:(Float)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceEvenly) {
        TextButton(onClick={onZoom(0f)},enabled=zoom!=0f){Text("Fit")}
        TextButton(onClick={onZoom((zoom-.5f).coerceAtLeast(1f))},enabled=zoom>1f){Text("−")}
        Text(if(zoom==0f)"Whole image" else "${(zoom*100).toInt()}% width",style=MaterialTheme.typography.labelMedium)
        TextButton(onClick={onZoom(if(zoom==0f)1f else (zoom+.5f).coerceAtMost(4f))},enabled=zoom<4f){Text("+")}
    }
}

@Composable
private fun RasterViewport(raster:Raster?,zoom:Float,modifier:Modifier) {
    val horizontal=rememberScrollState()
    val vertical=rememberScrollState()
    val image=remember(raster){raster?.let{Render.bitmap(it).asImageBitmap()}}
    BoxWithConstraints(modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xffddd6dc)),contentAlignment=Alignment.Center) {
        if(image!=null&&raster!=null) {
            val ratio=raster.width.toFloat()/raster.height
            val w=if(zoom==0f)minOf(maxWidth,maxHeight*ratio) else maxWidth*zoom
            val h=w/ratio
            val viewportWidth=maxWidth
            val viewportHeight=maxHeight
            Box(Modifier.fillMaxSize().horizontalScroll(horizontal).verticalScroll(vertical)) {
                Box(Modifier.size(maxOf(viewportWidth,w),maxOf(viewportHeight,h)),contentAlignment=Alignment.Center) {
                    Image(image,"Exact monochrome print preview",Modifier.size(w,h),
                        contentScale=ContentScale.FillBounds,filterQuality=FilterQuality.None)
                }
            }
        } else Text("Waiting for preview",color=Color.DarkGray,style=MaterialTheme.typography.bodySmall)
    }
}
