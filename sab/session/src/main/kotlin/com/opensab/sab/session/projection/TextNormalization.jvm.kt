package com.opensab.sab.session.projection

import java.text.Normalizer

internal actual fun composeText(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFC)
internal actual fun decomposeText(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
