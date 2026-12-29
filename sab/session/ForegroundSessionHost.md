# Foreground session host (local integration candidate)

`ForegroundSessionHost` applies lifecycle rules to the existing `ForegroundRecovery` policy.
It has no native dependencies, storage, clock, timers or peer identifiers. No platform
uses it yet. Neither Android nor the iOS stationary project changes behaviour.

## Host contract

1. Bind one instance to one explicit selection, retained only in memory. Report foreground
   and radio readiness separately. Call `start()` only for explicit intent. Serialize all
   events, including callbacks arriving while the owner is stopping.
2. On `OPEN`, capture the current opaque owner in the new session's callbacks. A new
   connection still has to pass all normal verification, profile and assignment checks.
   Only `SabSessionState.Connected` qualifies for `established`. Display ownership is
   separate. A failed open must report `closed(owner, true, now)`.
3. Supply the actual close reason on retirement. Only `LINK_LOST` after establishment may
   issue a recovery ticket. Do not infer this from a generic stopping notification.
   `STOP` asks the host to cancel its owner once. Always send `closed` after teardown.
4. Only pass `present` for fresh positive evidence of the same selected peer. Neither
   an advertisement name nor a timeout qualifies. A timer may call `expire` to dismiss
   a stale offer. Once the offer is consumed, the host waits for teardown.
   If teardown misses the deadline, the diagnostic changes from `WAITING_FOR_CLOSE`
   to `EXPIRED` when `closed` arrives. Supply elapsed nanoseconds from one monotonic origin. Recovery requires
   both evidence and completed teardown within the original 30 seconds. At most one
   restart is offered per manual start. There is no change to controller setup retries.
5. Loss of foreground, radio or user intent withdraws evidence. Foreground restoration
   alone never restarts. Observe `status` for diagnostics, `owner` for active or retiring
   work and `canStart` for manual availability. Discard the instance after deselection
   and retirement.

An eventual iOS integration would replace the pilot's lifecycle adapter rather than
stack two instances of the retry policy. The [accepted close reason](CloseReason.md) is available
to registered session actions. Wire that hook on the serialized host, supply positive
same-peer presence and require a fresh verified link per restart. The current pilot's
single-use link cannot be reused. Locked operation and background execution remain
outside this foreground-only policy.

Run `./gradlew :sab:session:jvmTest :sab:session:iosSimulatorArm64Test` from the root.
`ForegroundSessionHostTest` uses synthetic owners, timestamps and lifecycle events.
It cannot verify native callback timing or a physical link.
