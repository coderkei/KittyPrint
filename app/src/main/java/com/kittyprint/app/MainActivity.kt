package com.kittyprint.app

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.zxing.BarcodeFormat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

class KittyModel(app: Application): AndroidViewModel(app) {
    val prefs=Preferences(app)
    val projects=Projects(app)
    val ble=BlePrinter(app,viewModelScope)
    val settings=MutableStateFlow(PrintSettings())
    val input=MutableStateFlow<Intent?>(null)
    var initialised=false
    var rollDraft:RollDraft?=null
    init {
        viewModelScope.launch { prefs.settings.collect { settings.value=it; ble.setReconnect(it.reconnect) } }
    }
    fun initialise() {
        if(initialised) return
        initialised=true
        viewModelScope.launch { if(prefs.settings.first().reconnect) prefs.address.first()?.let { ble.connect(it) } }
    }
    fun select(d:PrinterDevice) { viewModelScope.launch { prefs.select(d.address); ble.connect(d.address) } }
    fun disconnect() { ble.disconnect(); viewModelScope.launch { prefs.select(null) } }
    fun saveSettings(s:PrintSettings) { settings.value=s; ble.setReconnect(s.reconnect); viewModelScope.launch { prefs.save(s) } }
    override fun onCleared() { ble.disconnect() }
}
class MainActivity: ComponentActivity() {
    private val model by lazy { androidx.lifecycle.ViewModelProvider(this)[KittyModel::class.java] }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        model.input.value=intent.takeIf { it.action==Intent.ACTION_SEND }
        setContent { KittyApp(model) }
    }
    override fun onNewIntent(intent:Intent) { super.onNewIntent(intent); setIntent(intent); model.input.value=intent }
}
private val light=lightColorScheme(primary=Color(0xff825276),onPrimary=Color.White,primaryContainer=Color(0xfff7d9ec),onPrimaryContainer=Color(0xff40213a),secondary=Color(0xff745b90),secondaryContainer=Color(0xffebdfff),background=Color(0xfffff8fc),surface=Color(0xfffff8fc),surfaceVariant=Color(0xfff2e6ef))
private val dark=darkColorScheme(primary=Color(0xffedb9d9),onPrimary=Color(0xff48273f),primaryContainer=Color(0xff644059),secondary=Color(0xffd3baf7),secondaryContainer=Color(0xff514067),background=Color(0xff19141a),surface=Color(0xff201a21),surfaceVariant=Color(0xff423741))
private data class Editor(val kind:String,val title:String)
private val editors=listOf(Editor("text","Print text"),Editor("photo","Print photos"),Editor("label","Create labels"),Editor("document","Print documents"),Editor("code","QR & barcodes"),Editor("canvas","Custom layout"))
private val imagePresets=linkedMapOf(
    "Default" to Tone(), "Photograph" to Tone(Dither.FLOYD,brightness=12f),
    "Illustration" to Tone(Dither.ATKINSON), "Anime" to Tone(Dither.JARVIS,contrast=1.1f),
    "Line art" to Tone(Dither.THRESHOLD,threshold=150), "Text" to Tone(Dither.THRESHOLD)
)
private val templates=linkedMapOf("Storage" to "STORAGE\nContents: \nLocation:", "Cable" to "CABLE ID\nDevice: \nPort:", "Date" to "DATE\n${DateFormat.getDateInstance().format(Date())}", "Price" to "£0.00", "Note" to "NOTE\n", "Shopping list" to "SHOPPING LIST\n☐ Milk\n☐ Bread\n☐ ", "Checklist" to "CHECKLIST\n☐ First task\n☐ Second task")
private fun permissions()=if(Build.VERSION.SDK_INT>=31) arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
private fun allowed(ctx:android.content.Context)=permissions().all { ctx.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun KittyApp(vm:KittyModel=viewModel()) {
    val ctx=LocalContext.current
    val settings by vm.settings.collectAsState()
    val link by vm.ble.state.collectAsState()
    val transfer by vm.ble.transfer.collectAsState()
    val incoming by vm.input.collectAsState()
    val scope=rememberCoroutineScope()
    val snack=remember { SnackbarHostState() }
    var route by remember { mutableStateOf("home") }
    var sharedText by remember { mutableStateOf("") }
    var sharedUri by remember { mutableStateOf<Uri?>(null) }
    var opened by remember { mutableStateOf<Saved?>(null) }
    var permissionAction by remember { mutableStateOf<()->Unit>({}) }
    val permissionLauncher=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if(result.values.all { it }) { vm.initialise(); permissionAction() } else scope.launch { snack.showSnackbar("Bluetooth permission is required to find and connect to printers.") }
    }
    fun requireBluetooth(action:()->Unit) { if(allowed(ctx)) action() else { permissionAction=action; permissionLauncher.launch(permissions()) } }
    LaunchedEffect(Unit) { if(allowed(ctx)) vm.initialise() }
    LaunchedEffect(incoming) {
        val i=incoming ?: return@LaunchedEffect
        if(i.action==Intent.ACTION_SEND) {
            @Suppress("DEPRECATION") val uri=i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            opened=null; sharedUri=uri
            when {
                i.type?.startsWith("image/")==true -> route="photo"
                i.type=="application/pdf" -> route="document"
                else -> { sharedText=i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty(); route="text" }
            }
        }
        vm.input.value=null
    }
    val isDark=when(settings.theme) { "Dark"->true; "Light"->false; else->isSystemInDarkTheme() }
    val colors=if(settings.dynamic && Build.VERSION.SDK_INT>=31) if(isDark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx) else if(isDark) dark else light
    fun navigate(r:String) { opened=null; sharedText=""; sharedUri=null; route=r }
    BackHandler(route!="home") { navigate("home") }
    MaterialTheme(colorScheme=colors) {
        Scaffold(
            snackbarHost={ SnackbarHost(snack) },
            topBar={ TopAppBar(title={ Text(if(route=="home") "KittyPrint" else editors.find { it.kind==route }?.title ?: when(route){"printers"->"Printers";"diagnostics"->"Diagnostics";"profiles"->"Printer profiles";"saved"->"Saved projects";"history"->"Print history";"settings"->"Settings";else->"KittyPrint"},fontWeight=FontWeight.SemiBold) },
                navigationIcon={ if(route!="home") TextButton(onClick={navigate("home")}) { Text("‹ Back") } else Image(painterResource(R.drawable.ic_printer),null,Modifier.padding(start=12.dp).size(38.dp)) },
                actions={ if(route=="home") TextButton(onClick={navigate("settings")}) { Text("Settings") } else if(route!="printers") TextButton(onClick={navigate("printers")}) { Text(if(link.ready) "Connected" else "Printer") } }) },
            bottomBar={
                if(transfer.active || transfer.message.isNotEmpty()) Surface(tonalElevation=4.dp) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal=16.dp,vertical=8.dp)) {
                        if(transfer.active) LinearProgressIndicator(progress={transfer.progress},modifier=Modifier.fillMaxWidth())
                        Row(verticalAlignment=Alignment.CenterVertically) { Text(transfer.message,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall); if(transfer.active) TextButton(onClick={vm.ble.cancel()}) { Text("Cancel") } else TextButton(onClick={vm.ble.transfer.value=Transfer()}) { Text("Dismiss") } }
                    }
                }
            }
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad),contentAlignment=Alignment.TopCenter) {
                val mod=Modifier.widthIn(max=680.dp).fillMaxWidth()
                when(route) {
                    "home"->Home(mod,link){navigate(it)}
                    "printers"->Printers(mod,vm, { requireBluetooth { vm.ble.scan() } }, {d->requireBluetooth{vm.select(d)}}, {navigate("diagnostics")},{navigate("profiles")})
                    "diagnostics"->Diagnostics(mod,vm,settings,link,{navigate("profiles")}) { requireBluetooth { it() } }
                    "profiles"->PrinterProfiles(mod,vm,settings,link.name)
                    "settings"->Settings(mod,settings,vm::saveSettings)
                    "saved","history"->SavedScreen(mod,vm,route=="history") { s -> opened=s; route=if(!s.history && (s.kind=="canvas" || s.text!=null || s.hasSource)) s.kind else "savedPreview"; sharedText=s.text.orEmpty(); sharedUri=null }
                    "savedPreview"->SavedPreview(mod,vm,opened,settings) { requireBluetooth { it() } }
                    "canvas"->CanvasEditor(mod,vm,settings,opened) { requireBluetooth { it() } }
                    else->EditorScreen(mod,route,vm,settings,sharedText,sharedUri,opened) { requireBluetooth { it() } }
                }
            }
        }
    }
}
@Composable internal fun Page(mod:Modifier,content:@Composable ColumnScope.()->Unit) {
    Column(mod.verticalScroll(rememberScrollState()).padding(horizontal=20.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(14.dp),content=content)
}
@Composable internal fun Section(title:String,content:@Composable ColumnScope.()->Unit) {
    Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.65f)),shape=RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(title,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold); content()
        }
    }
}
@Composable private fun Home(mod:Modifier,link:LinkState,nav:(String)->Unit) {
    Page(mod) {
        Card(onClick={nav("printers")},colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.primaryContainer)) {
            Row(Modifier.fillMaxWidth().padding(18.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                Image(painterResource(R.drawable.ic_printer),null,Modifier.size(62.dp))
                Column(Modifier.weight(1f)) { Text(link.name ?: "Choose your printer",style=MaterialTheme.typography.titleLarge); Text(link.message,style=MaterialTheme.typography.bodyMedium) }
                Text("›",style=MaterialTheme.typography.headlineMedium)
            }
        }
        Text("Create a print",style=MaterialTheme.typography.titleMedium)
        Card(onClick={nav("canvas")},modifier=Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.secondaryContainer)) {
            Row(Modifier.padding(16.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Text("▧",style=MaterialTheme.typography.headlineLarge,color=MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)){Text("Custom layout",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold);Text("Arrange images and text on a continuous paper canvas",style=MaterialTheme.typography.bodySmall)}
                Text("›",style=MaterialTheme.typography.headlineMedium)
            }
        }
        val items=listOf(Triple("text","Text","Notes, letters and lists"),Triple("photo","Photos","Monochrome pictures"),Triple("label","Labels","Organise your things"),Triple("document","Documents","PDF and text files"),Triple("code","Codes","QR and barcodes"),Triple("saved","Saved projects","Your reusable designs"))
        for(pair in items.chunked(2)) Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            pair.forEach { (id,title,desc)-> Card(onClick={nav(id)},modifier=Modifier.weight(1f).heightIn(min=116.dp)) {
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(when(id){"text"->"Aa";"photo"->"▧";"label"->"▱";"document"->"▤";"code"->"▦";else->"▣"},style=MaterialTheme.typography.headlineMedium,color=MaterialTheme.colorScheme.primary)
                    Text(title,style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold); Text(desc,style=MaterialTheme.typography.bodySmall)
                }
            } }
        }
        OutlinedButton(onClick={nav("history")},modifier=Modifier.fillMaxWidth()) { Text("Print history") }
        OutlinedButton(onClick={nav("diagnostics")},modifier=Modifier.fillMaxWidth()) { Text("Printer diagnostics") }
    }
}
@Composable private fun Printers(mod:Modifier,vm:KittyModel,scan:()->Unit,select:(PrinterDevice)->Unit,diag:()->Unit,profiles:()->Unit) {
    val link by vm.ble.state.collectAsState(); val devices by vm.ble.devices.collectAsState(); val scanning by vm.ble.scanning.collectAsState()
    var all by remember { mutableStateOf(false) }
    val ctx=LocalContext.current
    Page(mod) {
        Section("Current printer") { Text(link.name ?: "No printer selected",style=MaterialTheme.typography.titleLarge); Text(link.message); link.address?.let{Text(it)}
            if(link.address!=null) OutlinedButton(onClick={vm.disconnect()}) { Text("Disconnect / forget") }
            Button(onClick=diag) { Text("Diagnostics") }
            OutlinedButton(onClick=profiles) { Text("Printer profiles") }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Button(onClick=if(scanning) vm.ble::stopScan else scan,modifier=Modifier.weight(1f)) { Text(if(scanning) "Stop scan" else "Find printers") }
            OutlinedButton(onClick={ctx.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))}) { Text("Bluetooth") }
        }
        Toggle("Show all nearby devices",all){all=it}
        if(scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
        val found=devices.filter { all||it.likely }
        if(found.isEmpty()) Text("No matching devices yet. Turn the printer on, close WalkPrint and start a scan.")
        found.forEach { d-> Section(d.name) { Text("${d.address} · ${d.rssi?.let{"$it dBm"} ?: "Bonded"}")
            Text(if(d.likely) "Likely compatible — verified on connection" else "Compatibility unknown",style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { Button(onClick={select(d)}) { Text("Connect") }; if(!d.bonded) OutlinedButton(onClick={vm.ble.bond(d.address)}){Text("Bond")} }
        } }
    }
}
@Composable internal fun Toggle(label:String,value:Boolean,change:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) { Text(label,Modifier.weight(1f)); Switch(checked=value,onCheckedChange=change) }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun <T> Choice(title:String,value:T,items:List<T>,label:(T)->String={it.toString()},change:(T)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded=expanded,onExpandedChange={expanded=it}) {
        OutlinedTextField(value=label(value),onValueChange={},readOnly=true,label={Text(title)},trailingIcon={ExposedDropdownMenuDefaults.TrailingIcon(expanded=expanded)},modifier=Modifier.menuAnchor().fillMaxWidth())
        ExposedDropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) { items.forEach { x-> DropdownMenuItem(text={Text(label(x))},onClick={change(x);expanded=false}) } }
    }
}
@Composable internal fun Adjust(label:String,value:Float,range:ClosedFloatingPointRange<Float>,display:String,change:(Float)->Unit) {
    Column { Row { Text(label,Modifier.weight(1f)); Text(display,color=MaterialTheme.colorScheme.primary) }; Slider(value=value.coerceIn(range.start,range.endInclusive),onValueChange=change,valueRange=range) }
}
@Composable private fun Settings(mod:Modifier,s:PrintSettings,set:(PrintSettings)->Unit) {
    Page(mod) {
        Section("Appearance") { Choice("Theme",s.theme,listOf("System","Light","Dark")) {set(s.copy(theme=it))}; Toggle("Use Android dynamic colours",s.dynamic){set(s.copy(dynamic=it))} }
        Section("Printing") { Toggle("Automatically reconnect",s.reconnect){set(s.copy(reconnect=it))}; Toggle("Keep print history",s.history){set(s.copy(history=it))}; Text("KittyPrint runs entirely offline. No account, network permission or analytics.") }
    }
}
@Composable private fun Diagnostics(mod:Modifier,vm:KittyModel,s:PrintSettings,link:LinkState,profiles:()->Unit,permit:((()->Unit))->Unit) {
    val logs by vm.ble.logs.collectAsState(); val status by vm.ble.status.collectAsState()
    var hex by remember { mutableStateOf("1E 47 03") }; var error by remember { mutableStateOf("") }
    val ctx=LocalContext.current
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri-> if(uri!=null) runCatching { ctx.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(logs.joinToString("\n")) } }.onFailure{error=it.message.orEmpty()} }
    fun send(bytes:ByteArray)=permit { vm.ble.raw(bytes,s) }
    Page(mod) {
        Section("Bluetooth link") { Text(link.name ?: "No selected printer"); Text(link.message); Text("MTU: ${link.mtu} · ${link.address ?: "No address"}"); if(link.services.isNotEmpty()) link.services.forEach { Text(it,style=MaterialTheme.typography.bodySmall) } }
        Section("Transmission settings") {
            Choice("Protocol",s.protocol,PrinterProtocol.entries,{it.title}){vm.saveSettings(s.copy(protocol=it))}
            Choice("Packet size",s.packetSize,listOf(20,32,56,64,100,128,180,244,512)){vm.saveSettings(s.copy(packetSize=it))}
            Choice("Delay between packets (ms)",s.packetDelay,listOf(5,10,15,20,30,50,100,200,500,1000)){vm.saveSettings(s.copy(packetDelay=it))}
            Toggle("Write with response",s.response){vm.saveSettings(s.copy(response=it))}
            Choice("Raster rows per frame",s.rows,listOf(1,2,4,8,16,32,64)){vm.saveSettings(s.copy(rows=it))}
            Choice("Print width (dots)",s.width,listOf(128,192,256,320,384)){vm.saveSettings(s.copy(width=it))}
            Choice("Final feed (lines)",s.feed,listOf(0,1,2,4,8,16)){vm.saveSettings(s.copy(feed=it))}
            Button(onClick={vm.saveSettings(PrinterProfile.cylo.applyTo(s))}){Text("CYLO recommended profile")}
            Text("Tested on CYLO 436402. Adjust the settings if your printer does not print correctly.",style=MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick={vm.saveSettings(PrinterProfile.conservative.applyTo(s))}){Text("Restore conservative defaults")}
            OutlinedButton(onClick=profiles){Text("Manage printer profiles")}
        }
        Section("Compatibility tests") {
            Text("Start with the small test pattern. Data sent does not mean paper output was verified.")
            Button(onClick={permit { vm.ble.print(listOf(Render.raster(Render.test(s.width),Tone(Dither.THRESHOLD))),s) }},modifier=Modifier.fillMaxWidth()) { Text("Print compatibility pattern") }
            OutlinedButton(onClick={permit { vm.ble.print(listOf(Render.raster(Render.text("KittyPrint\nHello! こんにちは",s.width,TextStyleOptions()),Tone(Dither.THRESHOLD))),s) }}) { Text("Test Unicode text") }
            OutlinedButton(onClick={send(Commands.feed(2))}) {Text("Feed two lines")}
            OutlinedButton(onClick={permit { val b=Render.blank(s.width,64); val c=android.graphics.Canvas(b); val p=android.graphics.Paint().apply { shader=android.graphics.LinearGradient(0f,0f,s.width.toFloat(),0f,android.graphics.Color.BLACK,android.graphics.Color.WHITE,android.graphics.Shader.TileMode.CLAMP) }; c.drawRect(0f,0f,s.width.toFloat(),64f,p); vm.ble.print(Dither.entries.map { Render.raster(b,Tone(it)) },s) }}) {Text("Dithering comparison")}
        }
        Section("Printer replies") {
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) { OutlinedButton(onClick={send(Commands.status)}){Text("Status")}; OutlinedButton(onClick={send(Commands.model)}){Text("Model")}; OutlinedButton(onClick={send(Commands.serial)}){Text("Serial")} }
            OutlinedButton(onClick={permit{vm.ble.readNotify()}}){Text("Read RX characteristic")}
            if(status.isEmpty()) Text("No parsed status fields. Raw notifications appear below.") else status.forEach{(k,v)->Text("$k = $v")}
        }
        Section("Raw hexadecimal command") {
            OutlinedTextField(hex,{hex=it},modifier=Modifier.fillMaxWidth(),label={Text("Hex bytes")})
            Text("Only send known commands. Heating and motor commands are not validated.",style=MaterialTheme.typography.bodySmall)
            Button(onClick={runCatching { Commands.fromHex(hex) }.onSuccess{error="";send(it)}.onFailure{error=it.message.orEmpty()}}){Text("Transmit bytes")}
            if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
        }
        Section("Connection log") {
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick={export.launch("KittyPrint-diagnostics.txt")}){Text("Export log")}; TextButton(onClick={vm.ble.clearLogs()}){Text("Clear")} }
            SelectionContainer { Text(logs.takeLast(100).joinToString("\n").ifEmpty{"No events recorded"},style=MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable private fun Preview(raster:Raster?) {
    if(raster==null) return
    val image=remember(raster){Render.bitmap(raster).asImageBitmap()}
    Section("Print preview") {
        Box(Modifier.fillMaxWidth().background(Color(0xffddd6dc),RoundedCornerShape(12.dp)).padding(12.dp),contentAlignment=Alignment.Center) {
            Image(image,"Monochrome print preview",Modifier.widthIn(max=384.dp).fillMaxWidth().heightIn(max=480.dp),contentScale=androidx.compose.ui.layout.ContentScale.Fit)
        }
        Text("${raster.width} × ${raster.height} dots · ${"%.1f".format(raster.height/8.0)} mm long",style=MaterialTheme.typography.bodySmall)
    }
}
@Composable private fun EditorScreen(mod:Modifier,kind:String,vm:KittyModel,s:PrintSettings,initialText:String,initialUri:Uri?,opened:Saved?,permit:((()->Unit))->Unit) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var value by remember(kind,opened,initialText){mutableStateOf(if(initialText.isNotEmpty()) initialText else if(kind=="label") "NEW LABEL" else "")}
    var style by remember(kind,opened){mutableStateOf(opened?.style ?: TextStyleOptions(border=kind=="label",size=if(kind=="label") 32 else 26))}
    var tone by remember(kind){mutableStateOf(opened?.snapshot?.tone ?: Tone(if(kind=="photo"||kind=="document") Dither.FLOYD else Dither.THRESHOLD))}
    var photo by remember(kind,opened){mutableStateOf(if(kind=="photo"||kind=="document") opened?.let{vm.projects.sourceBitmap(it.id)} else null)}
    var pdf by remember(kind){mutableStateOf<Uri?>(null)}
    var page by remember(kind){mutableIntStateOf(1)}
    var count by remember(kind){mutableIntStateOf(0)}
    var rangeEnd by remember(kind){mutableStateOf("")}
    var printAll by remember(kind){mutableStateOf(false)}
    var rotation by remember(kind){mutableIntStateOf(opened?.snapshot?.rotation ?: 0)}
    var scale by remember(kind){mutableFloatStateOf(opened?.snapshot?.scale ?: 1f)}
    var crop by remember(kind){mutableFloatStateOf(opened?.snapshot?.crop ?: 0f)}
    var margin by remember(kind){mutableIntStateOf(opened?.snapshot?.margin ?: 8)}
    var format by remember(kind){mutableStateOf(runCatching{BarcodeFormat.valueOf(opened?.snapshot?.format ?: "QR_CODE")}.getOrDefault(BarcodeFormat.QR_CODE))}
    var template by remember(kind){mutableStateOf("Storage")}
    var raster by remember(kind){mutableStateOf<Raster?>(null)}
    var error by remember(kind){mutableStateOf("")}
    var generating by remember(kind){mutableStateOf(false)}
    var name by remember(kind,opened){mutableStateOf(opened?.name ?: editors.find{it.kind==kind}?.title.orEmpty())}
    var showSave by remember {mutableStateOf(false)}
    var savedId by remember(opened){mutableStateOf(opened?.id)}
    var message by remember {mutableStateOf("")}
    var attached by remember(kind,opened){mutableStateOf(if(kind=="text"||kind=="label") opened?.let{vm.projects.sourceBitmap(it.id)} else null)}
    var pendingCrop by remember(kind){mutableStateOf<Uri?>(null)}
    fun load(uri:Uri) {
        scope.launch {
            generating=true
            try {
                val type=ctx.contentResolver.getType(uri).orEmpty()
                when {
                    kind=="document" && (type=="application/pdf"||uri.path?.endsWith(".pdf",true)==true) -> {
                        runCatching {ctx.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)}
                        pdf=uri; page=1; photo=null; value=""
                    }
                    kind=="document" && (type.startsWith("text/")||uri.path?.endsWith(".txt",true)==true)-> {
                        value=withContext(Dispatchers.IO){ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText().take(20000) }}; pdf=null;photo=null
                    }
                    else -> {
                        pendingCrop=uri
                    }
                }
                error=""
            } catch(e:Exception) {error=e.message ?: "Could not import file"}
            finally {generating=false}
        }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()){it?.let(::load)}
    val file=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){it?.let(::load)}
    LaunchedEffect(initialUri){initialUri?.let(::load)}
    pendingCrop?.let { uri ->
        ImageCropDialog(uri,onDismiss={pendingCrop=null}) { bitmap ->
            pendingCrop=null
            if(kind=="text"||kind=="label")attached=bitmap
            else {raster=null;photo=bitmap;pdf=null;value="";crop=0f;rotation=0;scale=1f}
        }
    }
    LaunchedEffect(kind,value,style,tone,photo,pdf,page,format,rotation,scale,crop,margin,s.width,attached) {
        generating=true; error=""
        delay(100)
        try {
            val result=withContext(Dispatchers.Default) {
                var pages=0
                val b=when(kind) {
                    "text","label" -> Render.text(value,s.width,style,attached)
                    "code" -> if(value.isBlank()) null else Render.code(value,format,s.width)
                    "photo" -> photo?.let{Render.fit(it,s.width,margin,scale,rotation,crop)}
                    "document" -> if(pdf!=null) Render.pdf(ctx,pdf!!,page-1,s.width,margin).let{pages=it.second;it.first}
                        else photo?.let{Render.fit(it,s.width,margin,scale,rotation,crop)} ?: value.takeIf{it.isNotBlank()}?.let{Render.text(it,s.width,style)}
                    else->null
                }
                b?.let { Render.raster(it,if(kind=="code") Tone(Dither.THRESHOLD) else tone) } to pages
            }
            raster=result.first; if(result.second>0) count=result.second
        } catch(e:CancellationException){throw e}
        catch(e:Exception){raster=null;error=e.message?:"Preview failed"}
        finally {generating=false}
    }
    fun resetImageAdjustments() {
        rotation=0;scale=1f;crop=0f;margin=8;tone=Tone()
    }
    fun send() {
        if(generating)return
        val r=raster ?: return
        permit {
            scope.launch {
                try {
                    val pages=if(kind=="document"&&pdf!=null&&printAll) {
                        val end=rangeEnd.toIntOrNull() ?: count
                        require(end in page..count){"Last page must be between $page and $count"}
                        require(end-page<30){"Print up to 30 PDF pages at a time to keep memory use bounded."}
                        withContext(Dispatchers.IO) { (page..end).map { Render.raster(Render.pdf(ctx,pdf!!,it-1,s.width,margin).first,tone) } }
                    } else listOf(r)
                    vm.ble.print(pages,s) {
                        if(s.history) vm.viewModelScope.launch(Dispatchers.IO) {
                            pages.forEachIndexed { i,p -> runCatching { vm.projects.save(if(pages.size>1) "$name (${page+i})" else name,kind,Render.bitmap(p),true) } }
                        }
                    }
                } catch(e:Exception){error=e.message.orEmpty()}
            }
        }
    }
    val controls: @Composable ColumnScope.()->Unit = {
        when(kind) {
            "text","label" -> {
                if(kind=="label") Section("Template") { Choice("Built-in template",template,templates.keys.toList()){template=it;value=templates.getValue(it)}
                    OutlinedButton(onClick={value=templates.getValue(template)}){Text("Apply template")}
                }
                OutlinedTextField(value,{value=it.take(20000)},modifier=Modifier.fillMaxWidth().heightIn(min=140.dp),label={Text(if(kind=="label")"Label contents" else "Text")})
                Section("Formatting") {
                    Choice("Font",style.font,listOf("sans-serif","serif","monospace","sans-serif-condensed","sans-serif-light")){style=style.copy(font=it)}
                    Adjust("Font size",style.size.toFloat(),12f..64f,"${style.size} dots"){style=style.copy(size=it.roundToInt())}
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        FilterChip(style.bold,{style=style.copy(bold=!style.bold)},{Text("Bold")})
                        FilterChip(style.italic,{style=style.copy(italic=!style.italic)},{Text("Italic")})
                        FilterChip(style.underline,{style=style.copy(underline=!style.underline)},{Text("Underline")})
                    }
                    Choice("Alignment",style.align,listOf("Left","Centre","Right")){style=style.copy(align=it)}
                    Adjust("Margins",style.margin.toFloat(),0f..48f,"${style.margin} dots"){style=style.copy(margin=it.roundToInt())}
                    Adjust("Line spacing",style.spacing,0.9f..2f,"%.2f".format(style.spacing)){style=style.copy(spacing=it)}
                    Toggle("Border",style.border){style=style.copy(border=it)}; Toggle("Separator below text",style.separator){style=style.copy(separator=it)}
                    if(kind=="label") Adjust("Minimum label length",style.length.toFloat(),0f..800f,"${style.length/8} mm"){style=style.copy(length=it.roundToInt())}
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick={picker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))}){Text("Add image")}
                        if(attached!=null) TextButton(onClick={attached=null}){Text("Remove image")}
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) { listOf("♡","★","☐","✓","→").forEach { icon-> AssistChip(onClick={value+=icon},label={Text(icon)}) } }
                    if(kind=="label") {
                        Choice("Code attachment",format,listOf(BarcodeFormat.QR_CODE,BarcodeFormat.CODE_128,BarcodeFormat.CODE_39,BarcodeFormat.EAN_13,BarcodeFormat.EAN_8,BarcodeFormat.UPC_A)){format=it}
                        var codeValue by remember{mutableStateOf("")}
                        OutlinedTextField(codeValue,{codeValue=it},label={Text("Code data")},modifier=Modifier.fillMaxWidth())
                        OutlinedButton(onClick={runCatching {Render.code(codeValue.ifBlank{value},format,(s.width-2*style.margin).coerceAtLeast(32))}.onSuccess{attached=it}.onFailure{error=it.message.orEmpty()}}){Text("Add code")}
                        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) { listOf("■","□","●","◇").forEach { shape-> AssistChip(onClick={value+=shape},label={Text(shape)}) } }
                    }
                }
            }
            "photo","document"-> {
                Button(onClick={if(kind=="photo") picker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) else file.launch(arrayOf("application/pdf","text/plain","image/*"))},modifier=Modifier.fillMaxWidth()){Text(if(kind=="photo")"Choose photo" else "Open document")}
                if(kind=="document"&&pdf!=null) Section("PDF pages") {
                    Text("Page $page of ${if(count>0) count else "…"}")
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick={page--},enabled=page>1){Text("Previous")}; OutlinedButton(onClick={page++},enabled=page<count){Text("Next")} }
                    Toggle("Print page range",printAll){printAll=it}
                    if(printAll) OutlinedTextField(rangeEnd,{rangeEnd=it.filter(Char::isDigit)},label={Text("Last page (blank = all remaining)")},modifier=Modifier.fillMaxWidth())
                }
                if(photo!=null) Section("Size and crop") {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedButton(onClick={rotation=(rotation+90)%360}){Text("Rotate 90°")};OutlinedButton(onClick={resetImageAdjustments()}){Text("Reset all")}}
                    Adjust("Scale",scale,.2f..1f,"${(scale*100).roundToInt()}%"){scale=it}
                    Adjust("Centre crop",crop,0f..0.4f,"${(crop*100).roundToInt()}%"){crop=it}
                }
                if(photo!=null||pdf!=null) Adjust("Paper margins",margin.toFloat(),0f..48f,"${margin} dots"){margin=it.roundToInt()}
                if(kind=="document"&&pdf==null&&photo==null&&value.isNotEmpty()) OutlinedTextField(value,{value=it.take(20000)},modifier=Modifier.fillMaxWidth(),label={Text("Imported text")})
                Section("Image treatment") {
                    val preset=imagePresets.entries.firstOrNull{it.value==tone}?.key ?: "Custom"
                    Choice("Preset",preset,imagePresets.keys.toList()){tone=imagePresets.getValue(it)}
                    Choice("Dithering",tone.algorithm,Dither.entries,{it.title}){tone=tone.copy(algorithm=it)}
                    Adjust("Brightness",tone.brightness,-100f..100f,tone.brightness.roundToInt().toString()){tone=tone.copy(brightness=it)}
                    Adjust("Contrast",tone.contrast,.4f..2.5f,"%.2f".format(tone.contrast)){tone=tone.copy(contrast=it)}
                    Adjust("Gamma",tone.gamma,.35f..3f,"%.2f".format(tone.gamma)){tone=tone.copy(gamma=it)}
                    Adjust("Threshold",tone.threshold.toFloat(),1f..254f,tone.threshold.toString()){tone=tone.copy(threshold=it.roundToInt())}
                    Toggle("Invert black and white",tone.invert){tone=tone.copy(invert=it)}
                    TextButton(onClick={resetImageAdjustments()}){Text("Reset all adjustments")}
                }
            }
            "code" -> {
                Choice("Format",format,listOf(BarcodeFormat.QR_CODE,BarcodeFormat.CODE_128,BarcodeFormat.CODE_39,BarcodeFormat.EAN_13,BarcodeFormat.EAN_8,BarcodeFormat.UPC_A)){format=it}
                OutlinedTextField(value,{value=it},modifier=Modifier.fillMaxWidth(),label={Text("Data or URL")})
                Text("Codes are rendered without dithering and with integer-sized modules.")
            }
        }
        if(generating && kind!="photo") LinearProgressIndicator(Modifier.fillMaxWidth())
        if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
        if(kind!="photo")Preview(raster)
        Button(onClick={send()},enabled=raster!=null&&!generating,modifier=Modifier.fillMaxWidth()){Text(if(printAll&&pdf!=null)"Print page range" else "Print")}
        OutlinedButton(onClick={showSave=true},enabled=raster!=null&&!generating,modifier=Modifier.fillMaxWidth()){Text("Save project")}
        if(message.isNotEmpty()) Text(message,color=MaterialTheme.colorScheme.primary)
    }
    if(kind=="photo"&&photo!=null) {
        BoxWithConstraints(mod.fillMaxHeight()) {
            if(maxWidth>=560.dp&&maxHeight<500.dp) {
                Row(Modifier.fillMaxSize()) {
                    PhotoPreview(raster,generating,Modifier.weight(1f).fillMaxHeight())
                    Page(Modifier.weight(1f).fillMaxHeight(),controls)
                }
            } else {
                val previewHeight=maxHeight*.48f
                Column(Modifier.fillMaxSize()) {
                    PhotoPreview(raster,generating,Modifier.fillMaxWidth().height(previewHeight))
                    Page(Modifier.weight(1f).fillMaxWidth(),controls)
                }
            }
        }
    } else Page(mod,controls)
    if(showSave) AlertDialog(onDismissRequest={showSave=false},title={Text("Save project")},text={OutlinedTextField(name,{name=it},label={Text("Project name")})},confirmButton={TextButton(onClick={
        showSave=false; val r=raster ?: return@TextButton
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO){
                    val editable=kind=="text"||kind=="label"||kind=="code"||(kind=="document"&&pdf==null&&photo==null)
                    vm.projects.save(name.ifBlank{"Untitled"},kind,Render.bitmap(r),false,value.takeIf{editable},style.takeIf{kind!="code"},savedId ?: java.util.UUID.randomUUID().toString(),EditorSnapshot(tone,rotation,scale,crop,margin,format.name),attached ?: photo)
                }
            }.onSuccess {savedId=it;message="Saved to projects"}.onFailure{error=it.message.orEmpty()}
        }
    }){Text("Save")}},dismissButton={TextButton(onClick={showSave=false}){Text("Cancel")}})
}
@Composable private fun SavedScreen(mod:Modifier,vm:KittyModel,history:Boolean,open:(Saved)->Unit) {
    var items by remember(history){mutableStateOf(vm.projects.list(history))}
    var rename by remember {mutableStateOf<Saved?>(null)}; var name by remember {mutableStateOf("")}
    var delete by remember {mutableStateOf<Saved?>(null)}; var clear by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    fun refresh(){items=vm.projects.list(history)}
    fun action(work:()->Unit){runCatching{work();refresh()}.onFailure{error=it.message.orEmpty()}}
    Page(mod) {
        if(history) OutlinedButton(onClick={clear=true},enabled=items.isNotEmpty()){Text("Clear history")}
        if(items.isEmpty()) Text(if(history)"No prints recorded yet." else "No saved projects yet. Create a print and save it here.")
        if(error.isNotEmpty()) Text(error,color=MaterialTheme.colorScheme.error)
        items.forEach { item-> Section(item.name) {
            Text("${item.kind.replaceFirstChar { it.uppercase() }} · ${DateFormat.getDateTimeInstance().format(Date(item.time))}",style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                Button(onClick={open(item)}){Text(if(history)"Reprint" else "Open")}
                if(!history) TextButton(onClick={rename=item;name=item.name}){Text("Rename")}
                TextButton(onClick={action{vm.projects.duplicate(item)}}){Text("Duplicate")}
                TextButton(onClick={delete=item}){Text("Delete")}
            }
        } }
    }
    rename?.let{item-> AlertDialog(onDismissRequest={rename=null},title={Text("Rename project")},text={OutlinedTextField(name,{name=it})},confirmButton={TextButton(onClick={action{vm.projects.rename(item.id,name.ifBlank{"Untitled"})};rename=null}){Text("Save")}},dismissButton={TextButton(onClick={rename=null}){Text("Cancel")}})}
    if(delete!=null||clear) AlertDialog(onDismissRequest={delete=null;clear=false},title={Text(if(clear)"Clear print history?" else "Delete project?")},confirmButton={TextButton(onClick={action{if(clear)vm.projects.clearHistory() else delete?.let{vm.projects.delete(it.id)}};delete=null;clear=false}){Text("Delete")}},dismissButton={TextButton(onClick={delete=null;clear=false}){Text("Cancel")}})
}
@Composable private fun SavedPreview(mod:Modifier,vm:KittyModel,item:Saved?,s:PrintSettings,permit:((()->Unit))->Unit) {
    val result=remember(item,s.width){runCatching {
        val b=vm.projects.bitmap(requireNotNull(item).id)
        Render.raster(if(b.width==s.width)b else Render.fit(b,s.width),Tone(Dither.THRESHOLD))
    }}
    val raster=result.getOrNull()
    Page(mod) {
        Text(item?.name ?: "Saved print",style=MaterialTheme.typography.titleLarge)
        result.exceptionOrNull()?.let{Text(it.message.orEmpty())}
        Preview(raster)
        Button(onClick={
            raster?.let { r ->
                permit {
                    vm.ble.print(listOf(r),s) {
                        if(s.history) vm.viewModelScope.launch(Dispatchers.IO) {
                            runCatching { vm.projects.save(item?.name ?: "Reprint",item?.kind ?: "saved",Render.bitmap(r),true) }
                        }
                    }
                }
            }
        },enabled=raster!=null,modifier=Modifier.fillMaxWidth()){Text("Print")}
    }
}
