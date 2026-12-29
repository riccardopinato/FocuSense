package com.utilitylab.focussense.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionGateTest {
    @Test fun deniedMicrophoneCannotStartSession() {
        var ready = 0
        var denied = 0
        dispatchMicrophonePermissionResult(
            granted = false,
            onReady = { ready++ },
            onDenied = { denied++ }
        )
        assertEquals(0, ready)
        assertEquals(1, denied)
    }

    @Test fun grantedMicrophoneContinuesWithoutNotificationGate() {
        var ready = 0
        var denied = 0
        dispatchMicrophonePermissionResult(
            granted = true,
            onReady = { ready++ },
            onDenied = { denied++ }
        )
        assertEquals(1, ready)
        assertEquals(0, denied)
    }
}
