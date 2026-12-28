package com.opensab.sab.session.projection

internal expect fun composeText(value: String): String
internal expect fun decomposeText(value: String): String
