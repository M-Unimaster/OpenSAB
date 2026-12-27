package com.opensab.sab.session.assignment

import com.opensab.logging.Log
import com.opensab.sab.protocol.assignment.AssignmentBuilder
import com.opensab.sab.protocol.assignment.AssignmentRecord
import com.opensab.sab.protocol.assignment.AssignmentReport
import com.opensab.sab.protocol.assignment.AssignmentResult
import com.opensab.sab.protocol.assignment.AssignmentResultParser
import com.opensab.sab.session.ble.GattIds as SabGattUuids
import com.opensab.sab.session.ble.GattTransport
import com.opensab.sab.session.coroutines.isCancellationOfTheCaller
import com.opensab.sab.session.coroutines.runCatchingCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

interface AssignmentManager {
    suspend fun executeAssignment(
        transport: GattTransport,
        scope: CoroutineScope,
        colorRegistrationNeeded: Boolean = true
    ): Result<AssignmentReport>
}

/**
 * Default implementation: subscribes to AssignmentControl before writing anything, correlates each
 * record with the AssignmentResult carrying its requestId, and closes the batch with the
 * END_ASSIGNMENT sentinel as a write of its own.
 *
 * Sole owner of the AssignmentControl write path for the duration of one [executeAssignment] call.
 * The subscription outlives the call: it is launched in the session scope and ends with it, because
 * ending it earlier writes the CCCD back to 00 00 right around the REQUEST_SAB_MODE that follows.
 * Only a batch that fails cancels it here.
 *
 * @param resultTimeout per-record wait for the AssignmentResult that carries its requestId.
 *   300 ms rather than seconds: a local BLE round-trip is tens of ms, so this keeps a fully silent
 *   BTU batch under ~8 s and the GATT keepalive comes up before the BTU's ~39 s link-supervision
 *   drop when the ignition is off. It is only the timeout constant, not a consecutive-timeout bail.
 * @param subscriptionTimeout one-shot wait for the AssignmentControl CCCD to arm before the
 *   batch starts. The Android default tolerates a blind run. The pilot uses [strict].
 */
class DefaultAssignmentManager private constructor(
    private val resultTimeout: Duration,
    private val subscriptionTimeout: Duration,
    private val requireConfirmation: Boolean
) : AssignmentManager {
    // Keep the original public JVM no-arg constructor for Java and reflective callers.
    constructor() : this(300.milliseconds, 2.seconds, false)

    constructor(
        resultTimeout: Duration = 300.milliseconds,
        subscriptionTimeout: Duration = 2.seconds
    ) : this(resultTimeout, subscriptionTimeout, false)

    companion object {
        /** Opt in to confirmed assignment only. Never send END after an unconfirmed record. */
        fun strict() = DefaultAssignmentManager(300.milliseconds, 2.seconds, true)
    }

    override suspend fun executeAssignment(
        transport: GattTransport,
        scope: CoroutineScope,
        colorRegistrationNeeded: Boolean
    ): Result<AssignmentReport> = runCatchingCancellable {
        val sequence = AssignmentBuilder.buildStandardAssignmentSequence(colorRegistrationNeeded)
        // Avoid a partial batch if the host already knows a record will not fit.
        transport.writeLimits?.let { limits ->
            require(sequence.all { limits.permits(it.encode().size, response = false) } &&
                limits.permits(AssignmentRecord.EndAssignment.encode().size, response = false)) {
                "Assignment exceeds the host write limit"
            }
        }
        Log.i("Starting dynamic assignment sequence (${sequence.size} records)")

        // A fresh flow per call: request ids restart at 1 on every session, so a result kept from
        // the previous connection would satisfy the wrong record.
        // replay must stay >= the batch size: an AssignmentResult that lands before the loop reaches
        // its record has to survive in the cache until then, hence maxOf(64, sequence.size).
        val results = MutableSharedFlow<AssignmentResult>(
            replay = maxOf(64, sequence.size),
            extraBufferCapacity = 64
        )
        // Android buffers even out-of-order results. Only the pilot limits the replay cache
        // to IDs observed while their own write is in flight, including inline notifications.
        val expected = if (requireConfirmation) MutableStateFlow<Int?>(null) else null
        val subscriptionJob = try {
            subscribeToResults(transport, scope, results, expected)
        } catch (e: Throwable) {
            if (e.isCancellationOfTheCaller()) throw e
            if (requireConfirmation) throw IllegalStateException("Assignment notifications unavailable", e)
            Log.w(e, "AssignmentControl subscription did not arm; running the assignment blind (results will all read as timed out)")
            null
        }

        val rejected = mutableListOf<AssignmentResult>()
        val timedOut = mutableListOf<Int>()
        var accepted = 0
        var written = 0

        try {
            for ((index, record) in sequence.withIndex()) {
                val payload = record.encode()
                val requestId = record.requestId?.toInt()
                Log.d("Writing assignment record #$index (${record::class.simpleName}) [${payload.size} bytes]")

                if (requireConfirmation) {
                    check(subscriptionJob?.isActive == true) { "Assignment notifications stopped" }
                    check(requestId != null) { "Missing assignment request ID" }
                    expected?.value = requestId
                }
                val _ = transport.writeCharacteristic(
                    serviceUuid = SabGattUuids.SERVICE_ASSIGNMENT,
                    characteristicUuid = SabGattUuids.CHAR_ASSIGNMENT_CONTROL,
                    payload = payload,
                    withResponse = false
                ).getOrThrow()
                written++

                if (requestId == null) continue

                val result = if (subscriptionJob == null) {
                    null
                } else {
                    withTimeoutOrNull(resultTimeout) {
                        results.first {
                            it.requestId == requestId && (!requireConfirmation || it.recordType == payload[0].toInt())
                        }
                    }
                }

                expected?.value = null
                if (requireConfirmation) {
                    check(result?.status?.isAccepted == true) { "Unconfirmed assignment record #$index" }
                }
                when {
                    result == null -> {
                        timedOut += requestId
                        Log.w("BTU did not answer assignment record requestId=%d within %d ms", requestId, resultTimeout.inWholeMilliseconds)
                    }

                    result.status.isAccepted -> accepted++

                    else -> {
                        rejected += result
                        Log.w(
                            "BTU rejected assignment record: requestId=%d, status=%s (0x%02X), errorPosition=%s",
                            result.requestId,
                            result.status.name,
                            result.status.code,
                            result.errorPosition?.toString() ?: "none"
                        )
                    }
                }
            }

            if (requireConfirmation) {
                check(subscriptionJob?.isActive == true && accepted == sequence.size) { "Incomplete assignment" }
            }
            // END_ASSIGNMENT is a control write of its own, sent after the batch and never
            // correlated: the BTU answers it with an event, not with an AssignmentResult.
            val _ = transport.writeCharacteristic(
                serviceUuid = SabGattUuids.SERVICE_ASSIGNMENT,
                characteristicUuid = SabGattUuids.CHAR_ASSIGNMENT_CONTROL,
                payload = AssignmentRecord.EndAssignment.encode(),
                withResponse = false
            ).getOrThrow()
        } catch (e: Throwable) {
            subscriptionJob?.cancel()
            throw e
        }

        val report = AssignmentReport(
            written = written,
            accepted = accepted,
            rejected = rejected.toList(),
            timedOut = timedOut.toList()
        )

        if (report.isClean) {
            Log.i("Dynamic assignment completed: %d/%d records accepted by the BTU", report.accepted, report.written)
        } else {
            Log.w(
                "Dynamic assignment INCOMPLETE: %d accepted, %d rejected, %d unanswered out of %d written",
                report.accepted,
                report.rejected.size,
                report.timedOut.size,
                report.written
            )
        }
        report
    }

    private suspend fun subscribeToResults(
        transport: GattTransport,
        scope: CoroutineScope,
        results: MutableSharedFlow<AssignmentResult>,
        expected: MutableStateFlow<Int?>?
    ): Job {
        val armed = CompletableDeferred<Unit>()
        val job = scope.launch {
            try {
                transport.observeNotifications(
                    serviceUuid = SabGattUuids.SERVICE_ASSIGNMENT,
                    characteristicUuid = SabGattUuids.CHAR_ASSIGNMENT_CONTROL,
                    onSubscriptionArmed = { armed.complete(Unit) }
                ).collect { raw ->
                    val parsed = runCatchingCancellable { AssignmentResultParser.parse(raw) }
                    // The BTU answers END_ASSIGNMENT (0x03) with an event, not an AssignmentResult, so
                    // one "Unparseable AssignmentControl notification" warning per batch is expected.
                    parsed.getOrNull()?.let {
                        if (expected == null || it.requestId == expected.value) results.emit(it)
                    } ?: Log.w("Unparseable AssignmentControl notification: %s", raw.joinToString(" ") { it.toHexString().uppercase() })
                }
            } catch (e: Throwable) {
                if (e.isCancellationOfTheCaller()) {
                    Log.d("AssignmentControl notifications subscription cancelled")
                    throw e
                }
                Log.w(e, "AssignmentControl notifications subscription terminated with error")
                if (!armed.isCompleted) armed.completeExceptionally(e)
            }
        }
        job.invokeOnCompletion { cause ->
            if (cause != null && !armed.isCompleted) armed.completeExceptionally(cause)
        }
        try {
            withTimeout(subscriptionTimeout) { armed.await() }
        } catch (e: Throwable) {
            job.cancel()
            throw e
        }
        return job
    }
}
