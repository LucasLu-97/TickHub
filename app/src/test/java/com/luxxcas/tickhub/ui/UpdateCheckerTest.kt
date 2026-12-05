package com.luxxcas.tickhub.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun `compares numeric version parts`() {
        assertTrue(UpdateChecker.isNewer("v1.0.12", "1.0.11"))
        assertTrue(UpdateChecker.isNewer("v2.0.0", "v1.9.9"))
        assertTrue(UpdateChecker.isNewer("1.0.12-beta1", "1.0.11"))
        assertFalse(UpdateChecker.isNewer("1.0.11", "1.0.11"))
        assertFalse(UpdateChecker.isNewer("1.0.11", "1.0.12"))
        assertFalse(UpdateChecker.isNewer("v1.0.11", "1.0.11-local"))
    }
}
