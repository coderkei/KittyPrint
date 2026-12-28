package com.kittyprint.app

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import kotlinx.coroutines.*
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable fun CanvasEditor(mod:Modifier,vm:KittyModel,settings:PrintSettings,opened:Saved?,permit:((()->Unit))->Unit) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val transfer by vm.ble.transfer.collectAsState()
    var draft by remember { mutableStateOf((vm.rollDraft ?: RollDraft(RollDocument(settings.width))).let{it.copy(document=it.document.atWidth(settings.width))}) }
    val doc=draft.document
    var selected by remember { mutableStateOf<String?>(null) }
    var lengthText by remember { mutableStateOf((doc.height/8f).toString()) }
    var entry by remember { mutableStateOf<String?>(null) }
    var entryText by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var newDialog by remember { mutableStateOf(false) }
    var processing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var showPreview by remember { mutableStateOf<Raster?>(null) }
    var treatment by remember { mutableStateOf(false) }
    var geometry by remember { mutableStateOf(false) }
    var zoom by remember { mutableFloatStateOf(1f) }
    val scroll=rememberScrollState()
    val current=doc.layers.firstOrNull{it.id==selected}
    fun change(d:RollDocument) { draft=draft.copy(document=d);vm.rollDraft=draft;lengthText=(d.height/8f).toString() }
    fun updateLayer(id:String,fn:(RollLayer)->RollLayer) {
        val document=draft.document
        val updated=document.layers.firstOrNull{it.id==id}?.let(fn) ?: return
        change(document.growToFit(updated.bounds).copy(layers=document.layers.map{if(it.id==id)updated else it}))
    }
    fun add(source:Bitmap,name:String,kind:String="image",value:String="") {
        runCatching{ RollRender.add(draft.document,source,name,kind,value) }.onSuccess { change(it);selected=it.layers.last().id;error="" }.onFailure{error=it.message.orEmpty()}
    }
    LaunchedEffect(opened?.id,settings.width) {
        if(opened!=null&&opened.id!=draft.savedId) {
            processing=true
            try {
                val loaded=withContext(Dispatchers.IO){vm.projects.loadCanvas(opened.id)}
                draft=RollDraft(loaded.atWidth(settings.width),opened.name,opened.id);vm.rollDraft=draft;lengthText=(draft.document.height/8f).toString();selected=null
            } catch(e:Exception) { error=e.message ?: "Could not open layout" }
            finally { processing=false }
        } else if(doc.width!=settings.width) change(doc.atWidth(settings.width))
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)){uris->
        if(uris.isNotEmpty())scope.launch {
            processing=true
            try {
                for(uri in uris) {
                    val image=withContext(Dispatchers.IO){Render.image(ctx,uri)}
                    // Only keep enough pixels for future layout resizing on a 384-dot head.
                    val reduced=withContext(Dispatchers.Default){
                        val scale=minOf(1f,768f/image.width,6000f/image.height)
                        if(scale<1) Bitmap.createScaledBitmap(image,(image.width*scale).roundToInt().coerceAtLeast(1),(image.height*scale).roundToInt().coerceAtLeast(1),true) else image
                    }
                    add(reduced,"Image")
                }
            } catch(e:Exception){error=e.message.orEmpty()} finally{processing=false}
        }
    }
    fun render(action:(Raster)->Unit) {
        val snapshot=draft.document
        scope.launch {
            processing=true;error=""
            try {action(withContext(Dispatchers.Default){RollRender.render(snapshot)})}
            catch(e:Exception){error=e.message ?: "Could not render layout"}
            finally{processing=false}
        }
    }
    fun printLayout(r:Raster) {
        val printName=draft.name
        permit { vm.ble.print(listOf(r),settings) {
            if(settings.history) vm.viewModelScope.launch(Dispatchers.IO){runCatching{vm.projects.save(printName,"canvas",Render.bitmap(r),true)}}
        } }
    }
    Column(mod.fillMaxHeight().padding(horizontal=12.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(lengthText,{lengthText=it.take(8)},label={Text("Length (mm)")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.weight(1f))
            FilledTonalButton(onClick={
                val mm=lengthText.toDoubleOrNull()
                if(mm==null||!mm.isFinite()||mm !in 10.0..1500.0)error="Enter a length between 10 and 1500 mm."
                else {val requested=(mm*8).roundToInt();change(doc.length(requested));error=if(requested<doc.contentBottom)"Move or shrink elements before shortening further." else ""}
            }){Text("Set")}
            TextButton(onClick={change(doc.length(doc.contentBottom+8));error=""}){Text("Fit")}
        }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
            FilledTonalButton(onClick={picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))},enabled=!processing,modifier=Modifier.weight(1f)){Text("+ Images")}
            FilledTonalButton(onClick={entry="text";entryText=""},enabled=!processing,modifier=Modifier.weight(1f)){Text("+ Text")}
            FilledTonalButton(onClick={entry="qr";entryText=""},enabled=!processing,modifier=Modifier.weight(1f)){Text("+ QR")}
        }
        Text("${doc.width} dots · ${doc.height/8f} mm",style=MaterialTheme.typography.labelMedium)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
            TextButton(onClick={zoom=when(zoom){1f->.75f;.75f->.5f;.5f->.25f;else->1f}}){Text("Zoom ${(zoom*100).roundToInt()}%")}
            Spacer(Modifier.weight(1f))
            TextButton(onClick={scope.launch{scroll.scrollTo(0)}}){Text("Top")}
            TextButton(onClick={scope.launch{scroll.scrollTo(scroll.maxValue)}}){Text("Bottom")}
        }
        Text("Swipe anywhere to scroll. Tap an element; use its handles to move or resize.",style=MaterialTheme.typography.labelSmall)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(14.dp)).border(1.dp,MaterialTheme.colorScheme.outlineVariant,RoundedCornerShape(14.dp)).padding(8.dp),contentAlignment=Alignment.TopCenter){
            val paperWidth=minOf(maxWidth,384.dp)*zoom
            val dotDp=paperWidth.value/doc.width
            val pxPerDot=with(LocalDensity.current){dotDp.dp.toPx()}
            Column(Modifier.fillMaxWidth().verticalScroll(scroll),horizontalAlignment=Alignment.CenterHorizontally) {
                Box(Modifier.width(paperWidth).height((doc.height*dotDp).dp).background(Color.White).clickable{selected=null}) {
                    if(doc.layers.isEmpty()) Text("Add an image, text or QR code",Modifier.align(Alignment.TopCenter).padding(16.dp),color=Color.Gray)
                    doc.layers.forEach { layer ->
                        key(layer.id) {
                            RollElement(layer,doc.width,doc.height,dotDp,pxPerDot,selected==layer.id,{selected=layer.id}){b->updateLayer(layer.id){it.copy(bounds=b)}}
                        }
                    }
                }
            }
        }
        if(current!=null) {
            val i=doc.layers.indexOf(current)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                Text("${current.name} ${i+1}/${doc.layers.size} · ${current.bounds.width/8f} mm",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium)
                TextButton(onClick={selected=doc.layers[(i-1+doc.layers.size)%doc.layers.size].id}){Text("‹")}
                TextButton(onClick={selected=doc.layers[(i+1)%doc.layers.size].id}){Text("›")}
                TextButton(onClick={change(doc.copy(layers=doc.layers.filterNot{it.id==current.id}));selected=null}){Text("Delete")}
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                OutlinedButton(onClick={updateLayer(current.id){it.copy(bounds=it.bounds.moveTo((doc.width-it.bounds.width)/2,it.bounds.y,doc.width,doc.height))}},modifier=Modifier.weight(1f)){Text("Centre")}
                OutlinedButton(onClick={
                    val a=doc.layers.toMutableList();a.removeAt(i);a.add(current);change(doc.copy(layers=a))
                },modifier=Modifier.weight(1f)){Text("To front")}
                OutlinedButton(onClick={
                    val a=doc.layers.toMutableList();a.removeAt(i);a.add(0,current);change(doc.copy(layers=a))
                },modifier=Modifier.weight(1f)){Text("To back")}
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                FilledTonalButton(onClick={geometry=true},modifier=Modifier.weight(1f)){Text("Size / position")}
                if(current.kind=="image") FilledTonalButton(onClick={treatment=true},modifier=Modifier.weight(1f)){Text("Image treatment")}
            }
        }
        if(processing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
        if(message.isNotEmpty())Text(message,style=MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton(onClick={newDialog=true},enabled=!processing){Text("New")}
            OutlinedButton(onClick={saving=true;entryText=draft.name},enabled=!processing&&doc.layers.isNotEmpty(),modifier=Modifier.weight(1f)){Text("Save")}
            Button(onClick={render{showPreview=it}},enabled=!processing&&!transfer.active&&doc.layers.isNotEmpty(),modifier=Modifier.weight(1f)){Text("Preview / print")}
        }
    }
    if(treatment && current!=null) ImageTreatmentDialog(current,onDismiss={treatment=false}) { tone ->
        updateLayer(current.id){it.copy(tone=tone)}
        treatment=false
    }
    if(geometry && current!=null) GeometryDialog(current,doc,onDismiss={geometry=false}) { bounds ->
        updateLayer(current.id){it.copy(bounds=bounds)}
        geometry=false
    }
    if(entry!=null||saving) AlertDialog(onDismissRequest={entry=null;saving=false},title={Text(if(saving)"Save layout" else if(entry=="text")"Add text" else "Add QR code")},text={
        OutlinedTextField(entryText,{entryText=it.take(4000)},label={Text(if(saving)"Layout name" else if(entry=="text")"Text" else "Data or URL")},modifier=Modifier.fillMaxWidth())
    },confirmButton={TextButton(onClick={
        val value=entryText
        if(saving){
            saving=false;val snapshot=draft
            render{r->scope.launch{
                processing=true
                try {
                    val id=withContext(Dispatchers.IO){vm.projects.saveCanvas(value.ifBlank{"Custom layout"},snapshot.document,r,snapshot.savedId)}
                    draft=draft.copy(name=value.ifBlank{"Custom layout"},savedId=id);vm.rollDraft=draft;message="Layout saved"
                } catch(e:Exception){error=e.message.orEmpty()} finally{processing=false}
            }}
        }else{
            val kind=entry;entry=null
            runCatching{
                if(kind=="text")Render.text(value,doc.width,TextStyleOptions(size=32,margin=5))
                else Render.code(value,BarcodeFormat.QR_CODE,doc.width)
            }.onSuccess{add(it,if(kind=="text")"Text" else "QR code",kind ?: "text",value)}.onFailure{error=it.message.orEmpty()}
        }
    },enabled=entryText.isNotBlank()){Text(if(saving)"Save" else "Add")}},dismissButton={TextButton(onClick={entry=null;saving=false}){Text("Cancel")}})
    if(newDialog)AlertDialog(onDismissRequest={newDialog=false},title={Text("Start a new layout?")},text={Text("Unsaved changes to this layout will be lost.")},confirmButton={TextButton(onClick={draft=RollDraft(RollDocument(settings.width));vm.rollDraft=draft;lengthText="80.0";selected=null;message="";error="";newDialog=false}){Text("New layout")}},dismissButton={TextButton(onClick={newDialog=false}){Text("Cancel")}})
    showPreview?.let { r->
        AlertDialog(onDismissRequest={showPreview=null},title={Text("Print layout")},text={
            val image=remember(r){Render.bitmap(r).asImageBitmap()}
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text("${r.width} dots · ${r.height/8f} mm long")
                Column(Modifier.fillMaxWidth().heightIn(max=380.dp).verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally){
                    Image(image,"Exact monochrome print preview",Modifier.fillMaxWidth().aspectRatio(r.width.toFloat()/r.height),contentScale=ContentScale.FillBounds)
                }
            }
        },confirmButton={TextButton(onClick={showPreview=null;printLayout(r)},enabled=!transfer.active){Text("Print")}},dismissButton={TextButton(onClick={showPreview=null}){Text("Cancel")}})
    }
}
@Composable private fun RollElement(
    layer:RollLayer,pageWidth:Int,pageHeight:Int,dotDp:Float,pxPerDot:Float,
    selected:Boolean,select:()->Unit,change:(RollBounds)->Unit
) {
    val b=layer.bounds
    val accent=MaterialTheme.colorScheme.primary
    val latest by rememberUpdatedState(layer)
    val onUpdate by rememberUpdatedState(change)
    val rendered by produceState<Bitmap?>(null,layer.source,b.width,b.height,layer.tone,layer.kind,layer.value){
        delay(60)
        value=withContext(Dispatchers.Default){runCatching{RollRender.layer(layer)}.getOrNull()}
    }
    Box(Modifier.offset((b.x*dotDp).dp,(b.y*dotDp).dp).size((b.width*dotDp).dp,(b.height*dotDp).dp)
        .clickable{select()}.then(if(selected)Modifier.border(2.dp,accent) else Modifier)) {
        Image((rendered ?: layer.source).asImageBitmap(),layer.name,Modifier.fillMaxSize(),contentScale=ContentScale.FillBounds)
        if(selected){
            val handleSize=minOf(42.dp,(b.width*dotDp/2).dp,(b.height*dotDp).dp)
            // The image body remains a normal scroll target. Only explicit handles capture a drag.
            RollHandle("Move", "✥", Modifier.align(Alignment.TopStart).size(handleSize), layer.id,pxPerDot,pageWidth,
                start={latest.bounds}, update={start,dx,dy->onUpdate(start.moveTo((start.x+dx).roundToInt(),(start.y+dy).roundToInt(),pageWidth,pageHeight))})
            RollHandle("Resize", "↘", Modifier.align(Alignment.BottomEnd).size(handleSize),layer.id,pxPerDot,pageWidth,
                start={latest.bounds},update={start,dx,dy->
                    val byHeight=dy*start.width/start.height
                    val movement=if(abs(dx)>abs(byHeight))dx else byHeight
                    onUpdate(start.resizeTo((start.width+movement).roundToInt(),pageWidth,MAX_ROLL_DOTS))
                })
        }
    }
}

@Composable private fun RollHandle(
    label:String,symbol:String,modifier:Modifier,id:String,pxPerDot:Float,pageWidth:Int,
    start:()->RollBounds,update:(RollBounds,Float,Float)->Unit
) {
    val currentStart by rememberUpdatedState(start)
    val currentUpdate by rememberUpdatedState(update)
    Box(modifier.background(MaterialTheme.colorScheme.primary,RoundedCornerShape(5.dp))
        .semantics{contentDescription=label}
        .pointerInput(id,label,pxPerDot,pageWidth){
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed=false)
                down.consume()
                val initial=currentStart()
                var dx=0f;var dy=0f
                do {
                    val event=awaitPointerEvent()
                    val pointer=event.changes.firstOrNull{it.id==down.id} ?: break
                    val delta=pointer.positionChange()
                    if(pointer.pressed){
                        dx+=delta.x/pxPerDot;dy+=delta.y/pxPerDot
                        if(delta.x!=0f||delta.y!=0f)currentUpdate(initial,dx,dy)
                    }
                    pointer.consume()
                } while(pointer.pressed)
            }
        },contentAlignment=Alignment.Center){
        Text(symbol,color=MaterialTheme.colorScheme.onPrimary,style=MaterialTheme.typography.titleMedium)
    }
}

@Composable private fun ImageTreatmentDialog(layer:RollLayer,onDismiss:()->Unit,apply:(Tone)->Unit) {
    var tone by remember(layer.id){mutableStateOf(layer.tone)}
    val preview by produceState<Bitmap?>(null,layer.id,tone,layer.bounds){
        delay(100)
        value=withContext(Dispatchers.Default){runCatching{RollRender.layer(layer.copy(tone=tone))}.getOrNull()}
    }
    AlertDialog(onDismissRequest=onDismiss,title={Text("Image treatment")},text={
        Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            Box(Modifier.fillMaxWidth().height(144.dp).background(Color.White,RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center){
                preview?.let{Image(it.asImageBitmap(),"Monochrome image preview",Modifier.fillMaxSize(),contentScale=ContentScale.Fit)}
                    ?: CircularProgressIndicator()
            }
            Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Choice("Dithering",tone.algorithm,Dither.entries,{it.title}){tone=tone.copy(algorithm=it)}
                Adjust("Brightness",tone.brightness,-100f..100f,tone.brightness.roundToInt().toString()){tone=tone.copy(brightness=it)}
                Adjust("Contrast",tone.contrast,.4f..2.5f,"%.2f".format(tone.contrast)){tone=tone.copy(contrast=it)}
                Adjust("Gamma",tone.gamma,.35f..3f,"%.2f".format(tone.gamma)){tone=tone.copy(gamma=it)}
                Adjust("Threshold",tone.threshold.toFloat(),1f..254f,tone.threshold.toString()){tone=tone.copy(threshold=it.roundToInt())}
                Toggle("Invert black and white",tone.invert){tone=tone.copy(invert=it)}
                TextButton(onClick={tone=Tone()}){Text("Reset adjustments")}
            }
        }
    },confirmButton={TextButton(onClick={apply(tone)}){Text("Apply")}},dismissButton={TextButton(onClick=onDismiss){Text("Cancel")}})
}

@Composable private fun GeometryDialog(layer:RollLayer,doc:RollDocument,onDismiss:()->Unit,apply:(RollBounds)->Unit) {
    var bounds by remember(layer.id){mutableStateOf(layer.bounds)}
    val maxWidth=bounds.maxWidth(doc.width,MAX_ROLL_DOTS).coerceAtLeast(bounds.width)
    AlertDialog(onDismissRequest=onDismiss,title={Text("Size and position")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Width: ${bounds.width/8f} mm · Height: ${bounds.height/8f} mm")
            if(bounds.bottom>doc.height)Text("Paper will extend to ${bounds.bottom/8f} mm.",style=MaterialTheme.typography.bodySmall)
            if(maxWidth>minOf(16,bounds.width)) Adjust("Width",bounds.width.toFloat(),minOf(16,bounds.width).toFloat()..maxWidth.toFloat(),"${bounds.width/8f} mm"){
                bounds=bounds.resizeTo(it.roundToInt(),doc.width,MAX_ROLL_DOTS)
            }
            val maxX=doc.width-bounds.width
            val paperHeight=maxOf(doc.height,bounds.bottom)
            val maxY=paperHeight-bounds.height
            if(maxX>0)Adjust("Horizontal position",bounds.x.toFloat(),0f..maxX.toFloat(),"${bounds.x/8f} mm"){bounds=bounds.moveTo(it.roundToInt(),bounds.y,doc.width,paperHeight)}
            if(maxY>0)Adjust("Vertical position",bounds.y.toFloat(),0f..maxY.toFloat(),"${bounds.y/8f} mm"){bounds=bounds.moveTo(bounds.x,it.roundToInt(),doc.width,paperHeight)}
            TextButton(onClick={bounds=bounds.moveTo(0,0,doc.width,paperHeight)}){Text("Move to top left")}
        }
    },confirmButton={TextButton(onClick={apply(bounds)}){Text("Apply")}},dismissButton={TextButton(onClick=onDismiss){Text("Cancel")}})
}
