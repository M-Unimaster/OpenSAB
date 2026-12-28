package com.opensab.sab.session.crypto

import com.opensab.sab.session.ble.GattTransport

/** A native verifier is bound to the selected link. No secret crosses into session state. */
class AppleVerification(private val verify: suspend (GattTransport) -> Result<Unit>) : SecuritySessionManager {
    override suspend fun establishSession(macAddress: String, transport: GattTransport): Result<SecuritySession> =
        verify(transport).map { SecuritySession() }
}
