package com.opensab.ios

import com.opensab.sab.session.ble.LinkPreparation

internal actual fun previewPreparation(): LinkPreparation = object : LinkPreparation {
    override suspend fun prepareSelection(peer: String) = Result.success(Unit)
}
