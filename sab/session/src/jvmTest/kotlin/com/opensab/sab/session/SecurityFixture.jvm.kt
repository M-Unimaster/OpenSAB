package com.opensab.sab.session

import com.opensab.sab.session.crypto.SecuritySession

// No credentials or platform security service are involved in this fixture.
internal actual fun fixtureSecuritySession(): SecuritySession = SecuritySession("synthetic", ByteArray(0))
