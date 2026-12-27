package com.opensab.sab.session

import com.opensab.sab.session.crypto.SecuritySession

internal actual fun fixtureSecuritySession(): SecuritySession = SecuritySession()
