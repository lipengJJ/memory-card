package com.example.memorycalendar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiGeneratedFilterTest {
    @Test fun detectsGoogleAiXmpMarkers() {
        val xmp = """
            <rdf:Description
              Iptc4xmpExt:DigitalSourceType="http://cv.iptc.org/newscodes/digitalsourcetype/trainedAlgorithmicMedia"
              photoshop:Credit="Made with Google AI"/>
        """.trimIndent()
        assertTrue(isAiGeneratedMetadata(xmp))
        assertTrue(isAiGeneratedMetadata(xmp.lowercase()))
    }

    @Test fun detectsOtherCommonAiMetadataMarkers() {
        assertTrue(isAiGeneratedMetadata("<xmp>DALL-E 3</xmp>"))
        assertTrue(isAiGeneratedMetadata("<xmp>creator=Midjourney</xmp>"))
        assertTrue(isAiGeneratedMetadata("<xmp>Stable Diffusion</xmp>"))
    }

    @Test fun ordinaryCameraMetadataIsNotTreatedAsAi() {
        assertFalse(isAiGeneratedMetadata(null))
        assertFalse(isAiGeneratedMetadata(""))
        assertFalse(isAiGeneratedMetadata("""<xmp:tiff:Make>Canon</xmp:tiff:Make>"""))
        assertFalse(isAiGeneratedMetadata("""<xmp:CreatorTool>Lightroom</xmp:CreatorTool>"""))
    }
}
