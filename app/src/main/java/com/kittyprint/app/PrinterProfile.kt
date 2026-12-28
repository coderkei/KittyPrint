package com.kittyprint.app

import java.io.StringReader
import java.io.StringWriter
import java.util.Properties

data class PrinterProfile(
    val name:String,
    val protocol:PrinterProtocol,
    val packetSize:Int,
    val packetDelay:Int,
    val response:Boolean,
    val rows:Int,
    val feed:Int,
    val width:Int
) {
    init {
        require(name.isNotBlank() && name.length<=80 && name.none{it.isISOControl()}) { "Enter a profile name of 1–80 characters." }
        require(packetSize in 20..512) { "Packet size must be 20–512 bytes." }
        require(packetDelay in 5..1000) { "Packet delay must be 5–1000 ms." }
        require(rows in 1..64) { "Raster rows per frame must be 1–64." }
        require(feed in 0..16) { "Final feed must be 0–16 lines." }
        require(width in listOf(128,192,256,320,384)) { "Unsupported print width." }
    }

    fun applyTo(settings:PrintSettings)=settings.copy(
        protocol=protocol,packetSize=packetSize,packetDelay=packetDelay,response=response,
        rows=rows,feed=feed,width=width
    )

    companion object {
        fun fromSettings(name:String,s:PrintSettings)=PrinterProfile(
            name.trim(),s.protocol,s.packetSize,s.packetDelay,s.response,s.rows,s.feed,s.width
        )
        val cylo=fromSettings("CYLO 436402 (recommended)",PrintSettings())
        val conservative=fromSettings("Conservative defaults",PrintSettings(packetSize=20,packetDelay=15,rows=1))
        val builtIn=listOf(cylo,conservative)
    }
}

object ProfileFile {
    const val MAX_BYTES=16*1024
    private const val format="kittyprint-printer-profile"

    fun encode(profile:PrinterProfile):String {
        val p=Properties()
        mapOf(
            "format" to format,"version" to "1","name" to profile.name,"protocol" to profile.protocol.name,
            "packetSize" to profile.packetSize.toString(),"packetDelay" to profile.packetDelay.toString(),
            "response" to profile.response.toString(),"rows" to profile.rows.toString(),
            "feed" to profile.feed.toString(),"width" to profile.width.toString()
        ).forEach{(key,value)->p.setProperty(key,value)}
        val writer=StringWriter()
        p.store(writer,null)
        // Avoid timestamps so the same settings produce the same shareable file.
        return writer.toString().lineSequence().filter{it.isNotBlank()&&!it.startsWith("#")}.sorted().joinToString("\n",postfix="\n")
    }

    fun decode(text:String):PrinterProfile {
        require(text.toByteArray(Charsets.UTF_8).size<=MAX_BYTES) { "Profile file is too large." }
        val p=Properties().apply { load(StringReader(text.removePrefix("\uFEFF"))) }
        require(p.getProperty("format")==format) { "This is not a KittyPrint printer profile." }
        require(p.getProperty("version")=="1") { "Unsupported printer profile version." }
        fun field(key:String)=p.getProperty(key) ?: throw IllegalArgumentException("Missing profile setting: $key")
        fun number(key:String)=field(key).toIntOrNull() ?: throw IllegalArgumentException("Invalid number: $key")
        val protocol=PrinterProtocol.entries.firstOrNull{it.name==field("protocol")}
            ?: throw IllegalArgumentException("Unsupported printer protocol.")
        val response=field("response").toBooleanStrictOrNull()
            ?: throw IllegalArgumentException("Invalid write mode.")
        return PrinterProfile(field("name").trim(),protocol,number("packetSize"),number("packetDelay"),response,
            number("rows"),number("feed"),number("width"))
    }

    fun availableName(name:String,existing:Collection<String>):String {
        val base=name.trim()
        var candidate=base
        var index=2
        while(existing.any{it.equals(candidate,ignoreCase=true)}) {
            val suffix=" (${index++})"
            candidate=base.take(80-suffix.length)+suffix
        }
        return candidate
    }
}
