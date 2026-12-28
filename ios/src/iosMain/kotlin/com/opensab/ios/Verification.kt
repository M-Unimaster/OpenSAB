package com.opensab.ios

import kotlinx.coroutines.CompletableDeferred

enum class VerificationOutcome { VERIFIED, MISSING, LOCKED, DENIED, FAILED }

/** Bound to the same selected connection as the port. No key material or platform errors. */
interface AppleVerifier {
    fun begin(reply: VerificationReply)
    fun cancel()
}

class VerificationReply internal constructor() {
    internal val answer = CompletableDeferred<VerificationOutcome>()
    fun finish(outcome: VerificationOutcome) { answer.complete(outcome) }
}
