@file:Suppress("CAST_NEVER_SUCCEEDS")

package com.opensab.sab.session.projection

import platform.Foundation.NSString
import platform.Foundation.decomposedStringWithCanonicalMapping
import platform.Foundation.precomposedStringWithCanonicalMapping

internal actual fun composeText(value: String): String = (value as NSString).precomposedStringWithCanonicalMapping
internal actual fun decomposeText(value: String): String = (value as NSString).decomposedStringWithCanonicalMapping
