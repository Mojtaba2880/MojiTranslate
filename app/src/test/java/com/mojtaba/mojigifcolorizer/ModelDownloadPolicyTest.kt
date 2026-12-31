package com.mojtaba.mojigifcolorizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelDownloadPolicyTest {
    @Test
    fun parsesValidContentRange() {
        val range = ModelDownloadPolicy.parseContentRange("bytes 1048576-2097151/121324284")
        assertEquals(1_048_576L, range?.start)
        assertEquals(2_097_151L, range?.endInclusive)
        assertEquals(121_324_284L, range?.total)
    }

    @Test
    fun rejectsInvalidOrUnknownContentRange() {
        assertNull(ModelDownloadPolicy.parseContentRange(null))
        assertNull(ModelDownloadPolicy.parseContentRange("bytes */121324284"))
        assertNull(ModelDownloadPolicy.parseContentRange("bytes 10-9/121324284"))
        assertNull(ModelDownloadPolicy.parseContentRange("bytes 1-10/10"))
    }

    @Test
    fun appendsOnlyWhenServerReturnsTheExactRequestedRange() {
        assertTrue(ModelDownloadPolicy.canAppend(
            1_048_576L, 206, "bytes 1048576-2097151/121324284", 121_324_284L
        ))
        assertFalse(ModelDownloadPolicy.canAppend(
            1_048_576L, 206, "bytes 0-2097151/121324284", 121_324_284L
        ))
        assertFalse(ModelDownloadPolicy.canAppend(
            1_048_576L, 206, "bytes 1048576-2097151/999999", 121_324_284L
        ))
        assertFalse(ModelDownloadPolicy.canAppend(
            0L, 206, "bytes 0-1023/121324284", 121_324_284L
        ))
    }

    @Test
    fun restartsFromZeroWhenServerIgnoresRange() {
        assertTrue(ModelDownloadPolicy.shouldRestartFromBeginning(5_000L, 200))
        assertFalse(ModelDownloadPolicy.shouldRestartFromBeginning(0L, 200))
        assertFalse(ModelDownloadPolicy.shouldRestartFromBeginning(5_000L, 206))
    }

    @Test
    fun retryDelayUsesBoundedExponentialBackoff() {
        assertEquals(1_000L, ModelDownloadPolicy.retryDelayMs(0))
        assertEquals(2_000L, ModelDownloadPolicy.retryDelayMs(1))
        assertEquals(4_000L, ModelDownloadPolicy.retryDelayMs(2))
        assertEquals(16_000L, ModelDownloadPolicy.retryDelayMs(4))
        assertEquals(16_000L, ModelDownloadPolicy.retryDelayMs(9))
    }
}
