# Observing an accepted close

A session participant can register `session.onCloseWithReason("host") { reason -> … }`
once in `onSessionStarted`. Use a fixed, unique action name. This hook receives the
controller's accepted `CloseReason` rather than inferring loss from an idle event.
It adds no listener by default. Android and the Apple pilot still use their existing paths.

- For an established connection the controller cancels and joins its attempt, calls
  `announceClosing`, then calls `SabSession.close`. The action sees `isClosed == true`.
  It runs in normal reverse registration order before the controller publishes
  Disconnected. The registration point determines its order relative to other actions.
- The same mechanism can report partial setup failures if already registered. A callback
  does not prove a Connected state was published. Only a previously established owner
  with `LINK_LOST` can offer foreground recovery.
- Register before closing starts. There is no replay. The callback runs on the session's
  confined dispatcher under the usual per-action timeout and exception handling.
  Forward the reason and captured owner to a serialized host without blocking. Never
  start a new connection there. The separate terminal signal must follow actual teardown.
- Tests use the shared pipeline and a synthetic peer to exercise explicit disconnect,
  transport loss, late duplicate requests, cleanup order and observer failure isolation.
  Run `./gradlew :sab:session:jvmTest :sab:session:iosSimulatorArm64Test`.

There is no native wiring or change to retry policy. Real callback timing and peer
presence still require separate platform validation.
