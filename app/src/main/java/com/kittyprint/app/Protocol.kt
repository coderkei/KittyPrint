package com.kittyprint.app

import kotlin.math.min

enum class PrinterProtocol(val title: String) {
    WALKPRINT("WalkPrint / YHK"), ESC_POS("Standard ESC/POS")
}
data class Raster(val width: Int, val height: Int, val bytes: ByteArray) {
    val stride = (width + 7) / 8
    init { require(width in 8..384 && height in 1..30000 && bytes.size == stride * height) }
}
data class PrintSettings(
    val protocol: PrinterProtocol = PrinterProtocol.WALKPRINT,
    val packetSize: Int = 180,
    val packetDelay: Int = 10,
    val response: Boolean = true,
    val rows: Int = 16,
    val feed: Int = 4,
    val width: Int = 384,
    val reconnect: Boolean = true,
    val history: Boolean = true,
    val dynamic: Boolean = false,
    val theme: String = "System"
)
data class Frame(val bytes: ByteArray, val pause: Long = 0, val rows: Int = 0)
object Commands {
    val init = byteArrayOf(0x1b, 0x40)
    val start = byteArrayOf(0x1d, 0x49, 0xf0.toByte(), 0x19)
    val status = byteArrayOf(0x1e, 0x47, 0x03)
    val serial = byteArrayOf(0x1d, 0x67, 0x39)
    val model = byteArrayOf(0x1d, 0x67, 0x69)
    fun feed(lines: Int) = ByteArray(lines.coerceIn(0, 16)) { 10 }
    fun header(stride: Int, rows: Int): ByteArray {
        require(stride in 1..48 && rows in 1..65535)
        return byteArrayOf(0x1d, 0x76, 0x30, 0, stride.toByte(), 0, rows.toByte(), (rows shr 8).toByte())
    }
    fun frames(raster: Raster, settings: PrintSettings): Sequence<Frame> = sequence {
        yield(Frame(init, 300))
        if (settings.protocol == PrinterProtocol.WALKPRINT) yield(Frame(start, 300))
        var row = 0
        while (row < raster.height) {
            val count = min(settings.rows.coerceIn(1, 64), raster.height - row)
            val data = raster.bytes.copyOfRange(row * raster.stride, (row + count) * raster.stride)
            yield(Frame(header(raster.stride, count) + data, 12, count))
            row += count
        }
        if (settings.feed > 0) yield(Frame(feed(settings.feed), 350))
    }
    fun packets(data: ByteArray, size: Int, mtu: Int): Sequence<ByteArray> = sequence {
        val limit = min(size.coerceIn(1, 512), (mtu - 3).coerceIn(1, 512))
        for (i in data.indices step limit) yield(data.copyOfRange(i, min(data.size, i + limit)))
    }
    fun hex(data: ByteArray) = data.joinToString(" ") { "%02X".format(it.toInt() and 255) }
    fun fromHex(s: String): ByteArray {
        val clean = s.trim().replace(Regex("[\\s,:-]"), "")
        require(clean.isNotEmpty() && clean.length % 2 == 0 && clean.matches(Regex("[0-9a-fA-F]+"))) { "Enter complete hexadecimal bytes, e.g. 1E 47 03" }
        require(clean.length <= 2048) { "Maximum 1024 diagnostic bytes" }
        return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
    fun ascii(data: ByteArray) = data.map { (it.toInt() and 255).let { n -> if (n in 32..126) n.toChar() else ' ' } }.joinToString("").trim()
    fun statusFields(data: ByteArray): Map<String, String> = ascii(data).split(',').mapNotNull {
        val parts = it.split('=', limit = 2)
        if (parts.size == 2 && parts[0].trim().matches(Regex("[A-Za-z][A-Za-z0-9_ ]*"))) parts[0].trim().uppercase() to parts[1].trim() else null
    }.toMap()
}
enum class Dither(val title: String) {
    THRESHOLD("Threshold"), FLOYD("Floyd–Steinberg"), ATKINSON("Atkinson"), BAYER("Ordered Bayer"), JARVIS("Jarvis–Judice–Ninke")
}
data class Tone(val algorithm: Dither = Dither.FLOYD, val threshold: Int = 128, val brightness: Float = 0f, val contrast: Float = 1f, val gamma: Float = 1f, val invert: Boolean = false)
object Mono {
    private val bayer = intArrayOf(0,8,2,10,12,4,14,6,3,11,1,9,15,7,13,5)
    private data class Tap(val x: Int, val y: Int, val weight: Float)
    private val floyd = listOf(Tap(1,0,7/16f),Tap(-1,1,3/16f),Tap(0,1,5/16f),Tap(1,1,1/16f))
    private val atkinson = listOf(Tap(1,0,1/8f),Tap(2,0,1/8f),Tap(-1,1,1/8f),Tap(0,1,1/8f),Tap(1,1,1/8f),Tap(0,2,1/8f))
    private val jarvis = listOf(Tap(1,0,7/48f),Tap(2,0,5/48f),Tap(-2,1,3/48f),Tap(-1,1,5/48f),Tap(0,1,7/48f),Tap(1,1,5/48f),Tap(2,1,3/48f),Tap(-2,2,1/48f),Tap(-1,2,3/48f),Tap(0,2,5/48f),Tap(1,2,3/48f),Tap(2,2,1/48f))
    fun convert(width: Int, height: Int, pixels: IntArray, tone: Tone): Raster {
        require(width in 8..384 && height in 1..30000 && pixels.size == width * height)
        val stride = (width + 7) / 8
        val bytes = ByteArray(stride * height)
        val gray = FloatArray(pixels.size) { i ->
            val c = pixels[i]
            val a = (c ushr 24) / 255f
            val l = (0.2126f * (c shr 16 and 255) + 0.7152f * (c shr 8 and 255) + 0.0722f * (c and 255)) * a + 255f * (1-a)
            val adjusted = (((l-128)*tone.contrast + 128 + tone.brightness).coerceIn(0f,255f)/255f)
            val g = Math.pow(adjusted.toDouble(), 1.0/tone.gamma.coerceIn(.2f,4f)).toFloat()*255
            if (tone.invert) 255-g else g
        }
        val taps = when(tone.algorithm) { Dither.FLOYD -> floyd; Dither.ATKINSON -> atkinson; Dither.JARVIS -> jarvis; else -> emptyList() }
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            val old = gray[i].coerceIn(0f,255f)
            val limit = if (tone.algorithm == Dither.BAYER) (bayer[(y%4)*4+x%4]+.5f)*16 + tone.threshold-128 else tone.threshold.toFloat()
            val black = old < limit
            if (black) {
                val j = y*stride+x/8
                bytes[j] = (bytes[j].toInt() or (0x80 shr (x%8))).toByte()
            }
            val error = old - if (black) 0f else 255f
            for (tap in taps) {
                val xx=x+tap.x; val yy=y+tap.y
                if (xx in 0 until width && yy in 0 until height) gray[yy*width+xx] += error*tap.weight
            }
        }
        return Raster(width,height,bytes)
    }
    fun pixels(raster: Raster) = IntArray(raster.width*raster.height) { i ->
        val x=i%raster.width; val y=i/raster.width
        if ((raster.bytes[y*raster.stride+x/8].toInt() and (0x80 shr (x%8))) != 0) 0xff000000.toInt() else 0xffffffff.toInt()
    }
}
