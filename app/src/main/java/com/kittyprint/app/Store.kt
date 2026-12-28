package com.kittyprint.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.util.UUID

private val Context.preferences by preferencesDataStore("kittyprint")
class Preferences(private val ctx: Context) {
    private fun k(name:String)=stringPreferencesKey(name)
    val address=ctx.preferences.data.map { it[k("address")] }
    private val profileKey=stringSetPreferencesKey("printer_profiles")
    val profiles=ctx.preferences.data.map { p ->
        p[profileKey].orEmpty().mapNotNull{encoded->runCatching{ProfileFile.decode(encoded)}.getOrNull()}.sortedBy{it.name.lowercase()}
    }
    suspend fun saveProfile(profile:PrinterProfile,replaceName:String?=null) {
        ctx.preferences.edit { p ->
            val records=p[profileKey].orEmpty().toMutableSet()
            val names=records.mapNotNull{runCatching{ProfileFile.decode(it).name}.getOrNull()}
            require(PrinterProfile.builtIn.none{it.name.equals(profile.name,true)}) { "This name is reserved for a built-in profile." }
            require(names.none{it.equals(profile.name,true)&&!it.equals(replaceName,true)}) { "A profile with that name already exists." }
            if(replaceName!=null)records.removeAll{runCatching{ProfileFile.decode(it).name.equals(replaceName,true)}.getOrDefault(false)}
            require(records.size<100) { "Delete an existing profile before adding another." }
            records.add(ProfileFile.encode(profile))
            p[profileKey]=records
        }
    }
    suspend fun deleteProfile(name:String) {
        ctx.preferences.edit { p ->
            p[profileKey]=p[profileKey].orEmpty().filterNot{runCatching{ProfileFile.decode(it).name.equals(name,true)}.getOrDefault(false)}.toSet()
        }
    }

    val settings=ctx.preferences.data.map { p ->
        fun s(key:String,default:String)=p[k(key)] ?: default
        PrintSettings(
            protocol=runCatching { PrinterProtocol.valueOf(s("protocol","WALKPRINT")) }.getOrDefault(PrinterProtocol.WALKPRINT),
            packetSize=s("packet","180").toInt(),packetDelay=s("delay","10").toInt(),response=s("response","true").toBoolean(),
            rows=s("rows","16").toInt(),feed=s("feed","4").toInt(),width=s("width","384").toInt(),
            reconnect=s("reconnect","true").toBoolean(),history=s("history","true").toBoolean(),dynamic=s("dynamic","false").toBoolean(),theme=s("theme","System")
        )
    }
    suspend fun select(address:String?)=ctx.preferences.edit { if(address==null) it.remove(k("address")) else it[k("address")]=address }
    suspend fun save(v:PrintSettings)=ctx.preferences.edit {
        mapOf("protocol" to v.protocol.name,"packet" to v.packetSize,"delay" to v.packetDelay,"response" to v.response,"rows" to v.rows,"feed" to v.feed,"width" to v.width,"reconnect" to v.reconnect,"history" to v.history,"dynamic" to v.dynamic,"theme" to v.theme).forEach { (key,value)->it[k(key)]=value.toString() }
    }
}
data class EditorSnapshot(val tone:Tone=Tone(),val rotation:Int=0,val scale:Float=1f,val crop:Float=0f,val margin:Int=8,val format:String="QR_CODE")
data class Saved(val id:String,val name:String,val kind:String,val time:Long,val text:String?,val style: TextStyleOptions?,val history:Boolean,val snapshot:EditorSnapshot?=null,val hasSource:Boolean=false)
class Projects(ctx:Context) {
    private val root=File(ctx.filesDir,"projects").apply { mkdirs() }
    private fun meta(id:String)=File(root,"$id.json")
    private fun png(id:String)=File(root,"$id.png")
    private fun canvasDir(id:String)=File(root,"$id.canvas")
    private fun source(id:String)=File(root,"$id.source.png")
    fun sourceBitmap(id:String):Bitmap?=BitmapFactory.decodeFile(source(id).absolutePath)
    private fun toneJson(tone:Tone)=JSONObject().apply {
        put("algorithm",tone.algorithm.name);put("threshold",tone.threshold);put("brightness",tone.brightness.toDouble());put("contrast",tone.contrast.toDouble());put("gamma",tone.gamma.toDouble());put("invert",tone.invert)
    }
    private fun toneFrom(j:JSONObject)=Tone(
        runCatching{Dither.valueOf(j.optString("algorithm"))}.getOrDefault(Dither.FLOYD),j.optInt("threshold",128),j.optDouble("brightness",0.0).toFloat(),j.optDouble("contrast",1.0).toFloat(),j.optDouble("gamma",1.0).toFloat(),j.optBoolean("invert")
    )
    private fun snapshotJson(s:EditorSnapshot)=toneJson(s.tone).apply {
        put("rotation",s.rotation);put("scale",s.scale.toDouble());put("crop",s.crop.toDouble());put("margin",s.margin);put("format",s.format)
    }
    private fun snapshotFrom(j:JSONObject)=EditorSnapshot(
        toneFrom(j),
        j.optInt("rotation"),j.optDouble("scale",1.0).toFloat(),j.optDouble("crop",0.0).toFloat(),j.optInt("margin",8),j.optString("format","QR_CODE")
    )
    private fun styleJson(s:TextStyleOptions)=JSONObject().apply {
        put("font",s.font); put("size",s.size); put("bold",s.bold); put("italic",s.italic); put("underline",s.underline); put("align",s.align); put("margin",s.margin); put("spacing",s.spacing.toDouble()); put("border",s.border); put("separator",s.separator); put("length",s.length)
    }
    private fun styleFrom(j:JSONObject)=TextStyleOptions(j.optString("font","sans-serif"),j.optInt("size",26),j.optBoolean("bold"),j.optBoolean("italic"),j.optBoolean("underline"),j.optString("align","Left"),j.optInt("margin",16),j.optDouble("spacing",1.15).toFloat(),j.optBoolean("border"),j.optBoolean("separator"),j.optInt("length"))
    @Synchronized fun list(history:Boolean):List<Saved> = root.listFiles().orEmpty().filter { it.extension=="json" }.mapNotNull { f ->
        runCatching { val j=JSONObject(f.readText()); Saved(f.nameWithoutExtension,j.getString("name"),j.getString("kind"),j.getLong("time"),j.optString("text").takeIf { j.has("text") },j.optJSONObject("style")?.let(::styleFrom),j.getBoolean("history"),j.optJSONObject("snapshot")?.let(::snapshotFrom),source(f.nameWithoutExtension).exists()) }.getOrNull()
    }.filter { it.history==history }.sortedByDescending { it.time }
    @Synchronized fun save(name:String,kind:String,b:Bitmap,history:Boolean=false,text:String?=null,style:TextStyleOptions?=null,id:String=UUID.randomUUID().toString(),snapshot:EditorSnapshot?=null,sourceImage:Bitmap?=null):String {
        val file=png(id); val tmp=File(root,"$id.tmp")
        tmp.outputStream().use { check(b.compress(Bitmap.CompressFormat.PNG,100,it)) }
        check(tmp.renameTo(file)) { "Could not save image" }
        val j=JSONObject().put("name",name).put("kind",kind).put("time",System.currentTimeMillis()).put("history",history)
        if(text!=null) j.put("text",text)
        if(style!=null) j.put("style",styleJson(style))
        if(snapshot!=null) j.put("snapshot",snapshotJson(snapshot))
        if(sourceImage!=null) {
            val st=File(root,"$id.source.tmp")
            st.outputStream().use { check(sourceImage.compress(Bitmap.CompressFormat.PNG,100,it)) }
            check(st.renameTo(source(id))) { "Could not save editable image" }
        } else source(id).delete()
        val mt=File(root,"$id.meta.tmp"); mt.writeText(j.toString()); check(mt.renameTo(meta(id))) { "Could not save project" }
        return id
    }
    fun bitmap(id:String):Bitmap=BitmapFactory.decodeFile(png(id).absolutePath) ?: error("Saved image is missing")
    @Synchronized fun rename(id:String,name:String) { val f=meta(id); val j=JSONObject(f.readText()).put("name",name); f.writeText(j.toString()) }
    @Synchronized fun delete(id:String) { meta(id).delete(); png(id).delete(); source(id).delete(); canvasDir(id).deleteRecursively() }
    fun duplicate(s:Saved):String {
        if(s.kind=="canvas"&&!s.history) {
            val doc=loadCanvas(s.id)
            return saveCanvas(s.name+" copy",doc,RollRender.render(doc))
        }
        return save(s.name+" copy",s.kind,bitmap(s.id),false,s.text,s.style,snapshot=s.snapshot,sourceImage=if(s.hasSource) sourceBitmap(s.id) else null)
    }
    @Synchronized fun saveCanvas(name:String,doc:RollDocument,raster:Raster,id:String?=null):String {
        val key=id ?: UUID.randomUUID().toString()
        val dir=canvasDir(key)
        val temp=File(root,"$key.canvas.tmp").apply { deleteRecursively();mkdirs() }
        val backup=File(root,"$key.canvas.bak")
        try {
            val items=JSONArray()
            doc.layers.forEachIndexed { index,item ->
                val filename="$index.png"
                File(temp,filename).outputStream().use{check(item.source.compress(Bitmap.CompressFormat.PNG,100,it))}
                val b=item.bounds
                items.put(toneJson(item.tone).put("id",item.id).put("name",item.name).put("kind",item.kind).put("value",item.value).put("file",filename)
                    .put("x",b.x).put("y",b.y).put("width",b.width).put("height",b.height))
            }
            File(temp,"layout.json").writeText(JSONObject().put("width",doc.width).put("height",doc.height).put("layers",items).toString())
            backup.deleteRecursively()
            if(dir.exists())check(dir.renameTo(backup)) {"Could not preserve previous layout"}
            check(temp.renameTo(dir)) {"Could not save layout"}
            save(name,"canvas",Render.bitmap(raster),id=key)
            backup.deleteRecursively()
            return key
        } catch(e:Exception){
            if(backup.exists()){dir.deleteRecursively();backup.renameTo(dir)}
            throw e
        } finally { temp.deleteRecursively() }
    }
    @Synchronized fun loadCanvas(id:String):RollDocument {
        val dir=canvasDir(id)
        val json=JSONObject(File(dir,"layout.json").readText())
        val width=json.getInt("width")
        val height=json.getInt("height")
        val items=json.getJSONArray("layers")
        val layers=(0 until items.length()).map { index ->
            val item=items.getJSONObject(index)
            val bitmap=BitmapFactory.decodeFile(File(dir,item.getString("file")).absolutePath) ?: error("Layout image is missing")
            val b=RollBounds(item.getInt("x"),item.getInt("y"),item.getInt("width"),item.getInt("height"))
            require(b.x>=0&&b.y>=0&&b.width>0&&b.height>0&&b.x+b.width<=width&&b.bottom<=height) {"Invalid saved layer bounds"}
            RollLayer(item.getString("id"),item.getString("name"),bitmap,b,item.optString("kind","image"),item.optString("value"),toneFrom(item))
        }
        return RollDocument(width,height,layers)
    }
    fun clearHistory()=list(true).forEach { delete(it.id) }
}
