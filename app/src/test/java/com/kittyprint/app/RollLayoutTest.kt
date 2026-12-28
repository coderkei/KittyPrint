package com.kittyprint.app

import org.junit.Assert.*
import org.junit.Test

class RollLayoutTest {
    @Test fun moveClampsToPaper() {
        val b=RollBounds(30,40,100,200)
        assertEquals(RollBounds(0,0,100,200),b.moveTo(-80,-90,384,640))
        assertEquals(RollBounds(284,440,100,200),b.moveTo(999,999,384,640))
    }
    @Test fun resizeKeepsAspectAndFits() {
        val b=RollBounds(30,40,100,200)
        assertEquals(RollBounds(30,40,150,300),b.resizeTo(150,384,640))
        assertEquals(RollBounds(30,40,300,600),b.resizeTo(500,384,640))
        assertEquals(RollBounds(30,40,16,32),b.resizeTo(1,384,640))
    }
    @Test fun fullPageImageCanBeShrunkAndMoved() {
        val full=RollBounds(0,0,384,2400)
        val small=full.resizeTo(192,384,2400)
        assertEquals(RollBounds(0,0,192,1200),small)
        assertEquals(RollBounds(192,1200,192,1200),small.moveTo(400,5000,384,2400))
    }
    @Test fun resizingBeyondPaperExtendsTheDocument() {
        val doc=RollDocument(384,640)
        val start=RollBounds(20,200,100,350)
        val resized=start.resizeTo(300,doc.width,MAX_ROLL_DOTS)
        assertEquals(RollBounds(20,200,300,1050),resized)
        assertEquals(1250,doc.growToFit(resized).height)
        assertEquals(1250,doc.growToFit(resized).growToFit(start).height)
    }
    @Test fun expandingRespectsMaximumLengthAndWidth() {
        val doc=RollDocument(384,640)
        val tall=RollBounds(20,200,10,400).resizeTo(1000,384,MAX_ROLL_DOTS)
        assertTrue(tall.bottom<=MAX_ROLL_DOTS)
        assertTrue(tall.x+tall.width<=384)
        assertEquals(tall.bottom,doc.growToFit(tall).height)
        assertEquals(doc.height,doc.growToFit(RollBounds(0,0,100,100)).height)
    }
    @Test fun lengthIsClampedAndContinuous() {
        val doc=RollDocument(384)
        assertEquals(8000,doc.length(8000).height)
        assertEquals(MAX_ROLL_DOTS,doc.length(30000).height)
        assertEquals(MIN_ROLL_DOTS,doc.length(0).height)
        assertEquals(192,doc.atWidth(192).width)
        assertEquals(320,doc.atWidth(192).height)
    }
    @Test fun longCanvasProducesFullRasterFrames() {
        val r=Raster(384,810,ByteArray(48*810))
        val frames=Commands.frames(r,PrintSettings()).toList()
        assertEquals(810,frames.sumOf{it.rows})
        assertEquals(10,frames.filter{it.rows>0}.last().rows)
    }
}
