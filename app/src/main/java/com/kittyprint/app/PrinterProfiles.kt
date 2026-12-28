package com.kittyprint.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private data class ProfileEdit(val profile:PrinterProfile,val replacing:String?=null,val title:String="Save printer profile")

@Composable fun PrinterProfiles(mod:Modifier,vm:KittyModel,settings:PrintSettings,deviceName:String?) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val saved by vm.prefs.profiles.collectAsState(initial=emptyList())
    val transfer by vm.ble.transfer.collectAsState()
    var edit by remember { mutableStateOf<ProfileEdit?>(null) }
    var deleting by remember { mutableStateOf<PrinterProfile?>(null) }
    var name by remember { mutableStateOf("") }
    var exporting by remember { mutableStateOf<PrinterProfile?>(null) }
    var message by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun openEditor(profile:PrinterProfile,title:String="Save printer profile",replacing:String?=null) {
        edit=ProfileEdit(profile,replacing,title)
        name=profile.name
        error=""
    }
    fun operation(action:suspend ()->Unit) {
        scope.launch {
            busy=true;error="";message=""
            try { action() }
            catch(e:Exception){error=e.message ?: "Could not complete the profile operation."}
            finally { busy=false }
        }
    }
    val importFile=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        if(uri!=null)operation {
            val profile=withContext(Dispatchers.IO) {
                val input=ctx.contentResolver.openInputStream(uri) ?: error("Could not open profile.")
                input.use {
                    val out=ByteArrayOutputStream()
                    val buffer=ByteArray(1024)
                    while(true) {
                        val count=it.read(buffer)
                        if(count<0)break
                        require(out.size()+count<=ProfileFile.MAX_BYTES) { "Profile file is too large." }
                        out.write(buffer,0,count)
                    }
                    ProfileFile.decode(out.toString(Charsets.UTF_8.name()))
                }
            }
            val unique=ProfileFile.availableName(profile.name,(PrinterProfile.builtIn+saved).map{it.name})
            openEditor(profile.copy(name=unique),"Import printer profile")
        }
    }
    val exportFile=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){uri->
        val profile=exporting
        exporting=null
        if(uri!=null&&profile!=null)operation {
            withContext(Dispatchers.IO) {
                val output=ctx.contentResolver.openOutputStream(uri,"wt") ?: error("Could not create profile file.")
                output.bufferedWriter(Charsets.UTF_8).use{it.write(ProfileFile.encode(profile))}
            }
            message="Profile exported."
        }
    }
    fun export(profile:PrinterProfile) {
        exporting=profile
        val fileName=profile.name.replace(Regex("[^\\p{L}\\p{N}._-]+"),"-").trim('-','.').ifBlank{"printer"}
        exportFile.launch("$fileName.kittyprint-profile.txt")
    }

    Page(mod) {
        Section("Current settings") {
            val current=PrinterProfile.fromSettings("Current settings",settings)
            ProfileSummary(current)
            Text("Save a working configuration or import one shared by another KittyPrint user. Profiles do not include Bluetooth addresses or personal app preferences.",style=MaterialTheme.typography.bodySmall)
            Button(onClick={
                val proposed=deviceName?.take(70)?.trim()?.takeIf{it.isNotBlank()&&it.none{c->c.isISOControl()}} ?: "My printer"
                val unique=ProfileFile.availableName(proposed,(PrinterProfile.builtIn+saved).map{it.name})
                openEditor(PrinterProfile.fromSettings(unique,settings))
            },enabled=!busy,modifier=Modifier.fillMaxWidth()){Text("Save current settings")}
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                OutlinedButton(onClick={importFile.launch(arrayOf("*/*"))},enabled=!busy,modifier=Modifier.weight(1f)){Text("Import profile")}
                OutlinedButton(onClick={export(current)},enabled=!busy,modifier=Modifier.weight(1f)){Text("Export current")}
            }
        }
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if(message.isNotBlank())Text(message,color=MaterialTheme.colorScheme.primary)
        if(error.isNotBlank()&&edit==null)Text(error,color=MaterialTheme.colorScheme.error)
        Text("Built-in profiles",style=MaterialTheme.typography.titleMedium)
        PrinterProfile.builtIn.forEach { profile ->
            Section(profile.name) {
                ProfileSummary(profile)
                if(profile==PrinterProfile.cylo) Text("Tested on CYLO 436402. Other printers may need different settings.",style=MaterialTheme.typography.bodySmall)
                ProfileActions(profile,settings,!busy&&!transfer.active,{vm.saveSettings(profile.applyTo(vm.settings.value));message="Applied ${profile.name}."},{export(profile)})
            }
        }
        Text("Saved profiles",style=MaterialTheme.typography.titleMedium)
        if(saved.isEmpty())Text("No saved profiles yet.",style=MaterialTheme.typography.bodySmall)
        saved.forEach{profile->
            Section(profile.name) {
                ProfileSummary(profile)
                ProfileActions(profile,settings,!busy&&!transfer.active,{vm.saveSettings(profile.applyTo(vm.settings.value));message="Applied ${profile.name}."},{export(profile)})
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick={openEditor(profile,"Rename profile",profile.name)},enabled=!busy){Text("Rename")}
                    TextButton(onClick={deleting=profile},enabled=!busy){Text("Delete")}
                }
                TextButton(onClick={
                    openEditor(PrinterProfile.fromSettings(profile.name,settings),"Replace with current settings",profile.name)
                },enabled=!busy){Text("Update from current settings")}
            }
        }
    }
    edit?.let{dialog->
        AlertDialog(onDismissRequest={if(!busy){edit=null;error=""}},title={Text(dialog.title)},text={
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                OutlinedTextField(name,{name=it.take(80)},label={Text("Profile name")},singleLine=true,modifier=Modifier.fillMaxWidth())
                ProfileSummary(dialog.profile)
                Text("Saving does not change the active printer settings.",style=MaterialTheme.typography.bodySmall)
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            }
        },confirmButton={TextButton(onClick={
            operation {
                vm.prefs.saveProfile(dialog.profile.copy(name=name.trim()),dialog.replacing)
                message="Profile saved.";edit=null
            }
        },enabled=!busy&&name.isNotBlank()){Text("Save")}},dismissButton={TextButton(onClick={edit=null;error=""},enabled=!busy){Text("Cancel")}})
    }
    deleting?.let{profile->
        AlertDialog(onDismissRequest={deleting=null},title={Text("Delete profile?")},text={Text("Delete ${profile.name}? The current printer settings will not change.")},confirmButton={
            TextButton(onClick={deleting=null;operation{vm.prefs.deleteProfile(profile.name);message="Profile deleted."}}){Text("Delete")}
        },dismissButton={TextButton(onClick={deleting=null}){Text("Cancel")}})
    }
}

@Composable private fun ProfileSummary(p:PrinterProfile) {
    Text("${p.protocol.title} · ${p.width} dots")
    Text("${p.packetSize} byte packets · ${p.packetDelay} ms delay · ${p.rows} rows/frame",style=MaterialTheme.typography.bodyMedium)
    Text("Write ${if(p.response)"with" else "without"} response · Final feed: ${p.feed} lines",style=MaterialTheme.typography.bodySmall)
}

@Composable private fun ProfileActions(p:PrinterProfile,settings:PrintSettings,canApply:Boolean,apply:()->Unit,export:()->Unit) {
    val active=p.applyTo(settings)==settings
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Button(onClick=apply,enabled=canApply&&!active,modifier=Modifier.weight(1f)){Text(if(active)"Active settings" else "Apply")}
        OutlinedButton(onClick=export,modifier=Modifier.weight(1f)){Text("Export")}
    }
}
