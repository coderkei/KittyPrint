package com.kittyprint.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
fun ImageCropDialog(uri:Uri,canvasImage:Boolean=false,onDismiss:()->Unit,onImported:(Bitmap)->Unit) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var preview by remember(uri){mutableStateOf<Bitmap?>(null)}
    var region by remember(uri){mutableStateOf(CropBounds())}
    var busy by remember(uri){mutableStateOf(true)}
    var error by remember(uri){mutableStateOf("")}

    LaunchedEffect(uri) {
        try { preview=withContext(Dispatchers.IO){Render.image(ctx,uri,maxWidth=1600,maxHeight=1600)} }
        catch(e:CancellationException){throw e}
        catch(e:Exception){error=e.message ?: "Could not open image"}
        finally {busy=false}
    }

    fun importImage(crop:CropBounds) {
        if(busy)return
        scope.launch {
            busy=true;error=""
            try {
                val bitmap=withContext(Dispatchers.IO){
                    Render.image(ctx,uri,crop,if(canvasImage)768 else 4096,if(canvasImage)6000 else 4096)
                }
                onImported(bitmap)
            } catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message ?: "Could not import image"}
            finally {busy=false}
        }
    }

    Dialog(onDismissRequest={if(!busy)onDismiss()}) {
        Surface(shape=MaterialTheme.shapes.extraLarge) {
            Column(Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text("Crop image",style=MaterialTheme.typography.headlineSmall)
                Text("Drag the corners or edges to resize. Drag inside the grid to move the crop.",style=MaterialTheme.typography.bodySmall)
                preview?.let { image ->
                    CropGrid(image,region,{region=it},enabled=!busy)
                }
                if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    TextButton(onClick=onDismiss,enabled=!busy){Text("Cancel")}
                    TextButton(onClick={region=CropBounds()},enabled=!busy&&preview!=null){Text("Reset crop")}
                }
                OutlinedButton(onClick={importImage(CropBounds())},enabled=!busy&&preview!=null,modifier=Modifier.fillMaxWidth()){Text("Import whole image")}
                Button(onClick={importImage(region)},enabled=!busy&&preview!=null,modifier=Modifier.fillMaxWidth()){Text("Import crop")}
            }
        }
    }
}

@Composable
private fun CropGrid(bitmap:Bitmap,region:CropBounds,onChange:(CropBounds)->Unit,enabled:Boolean) {
    val latestRegion by rememberUpdatedState(region)
    val change by rememberUpdatedState(onChange)
    val image=remember(bitmap){bitmap.asImageBitmap()}
    BoxWithConstraints(Modifier.fillMaxWidth().height(320.dp),contentAlignment=Alignment.Center) {
        val ratio=bitmap.width.toFloat()/bitmap.height
        val w=minOf(maxWidth,maxHeight*ratio)
        val h=w/ratio
        Box(Modifier.size(w,h)) {
            Image(image,"Original image",Modifier.fillMaxSize(),contentScale=ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize().semantics{contentDescription="Crop selection. Drag corners or edges to resize, or drag inside to move."}
                .pointerInput(bitmap,enabled) {
                    if(!enabled)return@pointerInput
                    var horizontal=0
                    var vertical=0
                    var moving=false
                    var current=latestRegion
                    detectDragGestures(onDragStart={start->
                        current=latestRegion
                        val x=start.x/size.width
                        val y=start.y/size.height
                        val hitX=minOf(24.dp.toPx(),current.width*size.width/4)
                        val hitY=minOf(24.dp.toPx(),current.height*size.height/4)
                        val left=abs(x-current.left)*size.width
                        val right=abs(x-current.right)*size.width
                        val top=abs(y-current.top)*size.height
                        val bottom=abs(y-current.bottom)*size.height
                        val nearX=y>=current.top-hitY/size.height&&y<=current.bottom+hitY/size.height
                        val nearY=x>=current.left-hitX/size.width&&x<=current.right+hitX/size.width
                        horizontal=if(nearX&&minOf(left,right)<=hitX)if(left<=right)-1 else 1 else 0
                        vertical=if(nearY&&minOf(top,bottom)<=hitY)if(top<=bottom)-1 else 1 else 0
                        moving=horizontal==0&&vertical==0&&x in current.left..current.right&&y in current.top..current.bottom
                    }) { event,delta ->
                        if(moving||horizontal!=0||vertical!=0) {
                            event.consume()
                            val dx=delta.x/size.width
                            val dy=delta.y/size.height
                            current=if(moving)current.move(dx,dy) else current.resize(dx,dy,horizontal,vertical,
                                (12.dp.toPx()/size.width).coerceIn(.01f,.25f),(12.dp.toPx()/size.height).coerceIn(.01f,.25f))
                            change(current)
                        }
                    }
                }) {
                val l=region.left*size.width;val r=region.right*size.width
                val t=region.top*size.height;val b=region.bottom*size.height
                val shade=Color.Black.copy(alpha=.55f)
                drawRect(shade,Offset.Zero,Size(size.width,t))
                drawRect(shade,Offset(0f,b),Size(size.width,size.height-b))
                drawRect(shade,Offset(0f,t),Size(l,b-t))
                drawRect(shade,Offset(r,t),Size(size.width-r,b-t))
                drawRect(Color.White,Offset(l,t),Size(r-l,b-t),style=Stroke(2.dp.toPx()))
                for(i in 1..2) {
                    val x=l+(r-l)*i/3
                    val y=t+(b-t)*i/3
                    drawLine(Color.White.copy(alpha=.8f),Offset(x,t),Offset(x,b),1.dp.toPx())
                    drawLine(Color.White.copy(alpha=.8f),Offset(l,y),Offset(r,y),1.dp.toPx())
                }
                for(x in listOf(l,r))for(y in listOf(t,b)) {
                    val handle=minOf(6.dp.toPx(),size.width/2,size.height/2)
                    val centre=Offset(x.coerceIn(handle,size.width-handle),y.coerceIn(handle,size.height-handle))
                    drawCircle(Color.Black,handle+1.dp.toPx(),centre)
                    drawCircle(Color.White,handle,centre)
                }
            }
        }
    }
}
