package com.snapbutton.app

internal enum class SetupStep { OVERLAY, MICROPHONE, CAPTURE }

internal fun nextStep(sdk: Int, overlayAllowed: Boolean, overlayFailed: Boolean,
                      audioSelected: Boolean, audioAllowed: Boolean): SetupStep = when {
    !overlayAllowed && (sdk < 30 || overlayFailed) -> SetupStep.OVERLAY
    audioSelected && !audioAllowed -> SetupStep.MICROPHONE
    else -> SetupStep.CAPTURE
}
