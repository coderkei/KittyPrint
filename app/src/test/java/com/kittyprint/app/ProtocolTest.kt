package com.kittyprint.app

import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    @Test fun bitmapMsbFirstAndBlackIsOne() {
        val px=intArrayOf(0xff000000.toInt(),-1,-1,-1,-1,-1,-1,0xff000000.toInt(),0xff000000.toInt())
        val r=Mono.convert(9,1,px,Tone(Dither.THRESHOLD))
        assertArrayEquals(byteArrayOf(0x81.toByte(),0x80.toByte()),r.bytes)
        assertArrayEquals(px,Mono.pixels(r))
    }
    @Test fun rowHeaderMatchesReferences() {
        assertArrayEquals(byteArrayOf(0x1d,0x76,0x30,0,48,0,1,0),Commands.header(48,1))
        assertArrayEquals(byteArrayOf(0x1d,0x76,0x30,0,48,0,0,1),Commands.header(48,256))
    }
    @Test fun walkPrintSequence() {
        val r=Raster(384,2,ByteArray(96){0x55})
        val frames=Commands.frames(r,PrintSettings(rows=1)).toList()
        assertEquals(5,frames.size)
        assertArrayEquals(byteArrayOf(0x1b,0x40),frames[0].bytes)
        assertArrayEquals(byteArrayOf(0x1d,0x49,0xf0.toByte(),0x19),frames[1].bytes)
        assertEquals(56,frames[2].bytes.size)
        assertArrayEquals(byteArrayOf(10,10,10,10),frames.last().bytes)
        assertEquals(4,Commands.frames(r,PrintSettings(protocol=PrinterProtocol.ESC_POS,rows=1)).count())
    }
    @Test fun cyloProfileUsesTestedBatches() {
        val settings=PrintSettings()
        assertEquals(180,settings.packetSize); assertEquals(10,settings.packetDelay)
        assertTrue(settings.response); assertEquals(16,settings.rows)
        val frames=Commands.frames(Raster(384,33,ByteArray(48*33)),settings).toList()
        assertEquals(listOf(16,16,1),frames.filter{it.rows>0}.map{it.rows})
        assertEquals(8+16*48,frames[2].bytes.size)
    }
    @Test fun packetBounds() {
        val input=ByteArray(56){it.toByte()}
        val packets=Commands.packets(input,244,23).toList()
        assertEquals(listOf(20,20,16),packets.map{it.size})
        assertArrayEquals(input,packets.fold(byteArrayOf()){a,b->a+b})
        assertEquals(1,Commands.packets(input,56,247).count())
    }
    @Test fun whiteBlackEndpointsForAllAlgorithms() {
        for(d in Dither.entries) {
            assertArrayEquals(ByteArray(4),Mono.convert(8,4,IntArray(32){-1},Tone(d)).bytes)
            assertArrayEquals(ByteArray(4){-1},Mono.convert(8,4,IntArray(32){0xff000000.toInt()},Tone(d)).bytes)
        }
    }
    @Test fun dithersProduceMixedDots() {
        val gray=IntArray(384){0xff808080.toInt()}
        for(d in Dither.entries.filter{it!=Dither.THRESHOLD}) {
            val b=Mono.convert(24,16,gray,Tone(d)).bytes
            val dots=b.sumOf{Integer.bitCount(it.toInt() and 255)}
            assertTrue("$d $dots",dots in 80..304)
        }
    }
    @Test fun transparentIsWhiteAndInvertWorks() {
        assertEquals(0,Mono.convert(8,1,IntArray(8),Tone(Dither.THRESHOLD)).bytes[0].toInt())
        assertEquals(-1,Mono.convert(8,1,IntArray(8),Tone(Dither.THRESHOLD,invert=true)).bytes[0].toInt())
    }
    @Test fun imageToneAdjustmentsAffectPrintedDots() {
        val pixels=IntArray(8){0xff606060.toInt()}
        val neutral=Tone(Dither.THRESHOLD)
        fun encoded(tone:Tone)=Mono.convert(8,1,pixels,tone).bytes[0].toInt() and 255
        assertEquals(255,encoded(neutral))
        assertEquals(0,encoded(neutral.copy(brightness=50f)))
        assertEquals(0,encoded(neutral.copy(gamma=2f)))
        assertEquals(0,encoded(neutral.copy(threshold=80)))
        assertEquals(0,encoded(neutral.copy(invert=true)))
    }
    @Test fun contrastChangesTonesIndependentlyOfThreshold() {
        val pixels=IntArray(8){0xff969696.toInt()}
        val neutral=Tone(Dither.THRESHOLD,threshold=160)
        assertEquals(255,Mono.convert(8,1,pixels,neutral).bytes[0].toInt() and 255)
        assertEquals(0,Mono.convert(8,1,pixels,neutral.copy(contrast=2f)).bytes[0].toInt() and 255)
    }
    @Test fun parseStatusAndHex() {
        val raw="VOLT=3710,DPI=384,PAPER=1".toByteArray()
        assertEquals("3710",Commands.statusFields(raw)["VOLT"])
        assertEquals("384",Commands.statusFields(raw)["DPI"])
        assertTrue(Commands.statusFields(byteArrayOf(0x01,0x02)).isEmpty())
        assertArrayEquals(Commands.status,Commands.fromHex("1e 47:03"))
        assertEquals("1E 47 03",Commands.hex(Commands.status))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectOddHex(){Commands.fromHex("123")}
}
