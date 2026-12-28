package com.kittyprint.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CropBoundsTest {
    @Test fun wholeImagePreservesAllPixels() {
        assertEquals(CropPixels(0,0,4032,3024),CropBounds().pixels(4032,3024))
    }

    @Test fun selectionMapsToOriginalNotPreview() {
        val crop=CropBounds(.25f,.25f,.5f,.5f)
        assertEquals(CropPixels(1008,756,2016,1512),crop.pixels(4032,3024))
        assertEquals(CropPixels(252,189,504,378),crop.pixels(1008,756))
    }

    @Test fun movingPreservesSizeAndClampsToImage() {
        val crop=CropBounds(.25f,.25f,.75f,.75f).move(1f,-1f)
        assertEquals(CropBounds(.5f,0f,1f,.5f),crop)
    }

    @Test fun resizeDoesNotCrossOppositeEdge() {
        val crop=CropBounds().resize(2f,2f,-1,-1,.1f,.1f)
        assertEquals(.1f,crop.width,.0001f)
        assertEquals(.1f,crop.height,.0001f)
        assertEquals(1f,crop.right,0f)
        assertEquals(1f,crop.bottom,0f)
    }

    @Test fun tinyImagesStillContainAtLeastOnePixel() {
        val pixels=CropBounds(.99f,.99f,1f,1f).pixels(1,1)
        assertTrue(pixels.width==1&&pixels.height==1)
    }
}
