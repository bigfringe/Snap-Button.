package com.snapbutton.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SetupTest {
    @Test fun modernDefaultOnlyNeedsCapture() {
        for (sdk in 30..37) assertEquals(SetupStep.CAPTURE, nextStep(sdk, false, false, false, false))
    }

    @Test fun legacyOverlayThenCapture() {
        assertEquals(SetupStep.OVERLAY, nextStep(29, false, false, false, false))
        assertEquals(SetupStep.CAPTURE, nextStep(29, true, false, false, false))
    }

    @Test fun fallbackOnlyUntilOverlayGranted() {
        assertEquals(SetupStep.OVERLAY, nextStep(36, false, true, false, false))
        assertEquals(SetupStep.CAPTURE, nextStep(36, true, true, false, false))
    }

    @Test fun microphoneIsOptional() {
        assertEquals(SetupStep.MICROPHONE, nextStep(36, false, false, true, false))
        assertEquals(SetupStep.CAPTURE, nextStep(36, false, false, true, true))
        assertEquals(SetupStep.CAPTURE, nextStep(36, false, false, false, true))
    }
}
