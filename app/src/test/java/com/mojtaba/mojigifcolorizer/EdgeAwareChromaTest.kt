package com.mojtaba.mojigifcolorizer

import java.nio.FloatBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class EdgeAwareChromaTest {
    @Test
    fun preservesChromaBoundaryWhenGuideMatchesLeftSide() {
        val chroma = FloatBuffer.wrap(floatArrayOf(0f, 100f, 0f, 100f))
        val guide = floatArrayOf(0f, 100f, 0f, 100f)
        val result = EdgeAwareChroma.sample(chroma, 0, 2, 0.5f, 0.5f, 0f, guide)
        assertEquals(0f, result, 0.001f)
    }

    @Test
    fun fallsBackToBilinearWhenNoGuideSampleMatches() {
        val chroma = FloatBuffer.wrap(floatArrayOf(0f, 100f, 0f, 100f))
        val guide = floatArrayOf(100f, 100f, 100f, 100f)
        val result = EdgeAwareChroma.sample(chroma, 0, 2, 0.5f, 0.5f, 0f, guide)
        assertEquals(50f, result, 0.001f)
    }
}
