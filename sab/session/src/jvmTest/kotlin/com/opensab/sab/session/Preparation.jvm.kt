package com.opensab.sab.session

import com.opensab.sab.session.ble.LinkPreparation

internal actual fun preparationForTest(action: suspend (String) -> Result<Unit>): LinkPreparation =
    object : LinkPreparation {
        override suspend fun ensureBonded(macAddress: String) = action(macAddress)
    }
