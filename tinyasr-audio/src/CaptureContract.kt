// Optional scoped capture contract. Concrete hardware adapters remain separate.
package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import io.github.ictimon.tinyasr.AudioInput
import io.github.ictimon.tinyasr.PcmChunk

/** Permission observation is not an authorization token or device availability. */
enum class PermissionObservation { Granted, NotDetermined, Denied, Restricted, Unknown, NotApplicable }
enum class DeviceObservation { Unknown, Available, Unavailable }
enum class CaptureSupport { Available, Unsupported, Unknown }
/** An expressly authorized prepare may prompt and acquire live resources on any backend. */
enum class AuthorizationPath { HostPermission, ExplicitOpenAttempt, PrepareStream }
data class CaptureCapabilities(
    val support: CaptureSupport,
    val path: AuthorizationPath?,
)
data class AccessSnapshot(
    val permission: PermissionObservation,
    val device: DeviceObservation = DeviceObservation.Unknown,
    val canRequestFromHost: Boolean? = null,
)

/** First proposal is foreground/default route only. No sink or auto-resume switch. */
class MicrophoneRequest

enum class CaptureFault {
    PermissionDenied, PermissionRestricted, PermissionRevoked, PermissionUndetermined, PermissionUnknown,
    HostConfiguration,
    Unsupported, DeviceUnavailable, DeviceBusy, DeviceLost, HostInactive,
    Interrupted, PrivacyMuted, Overrun, InvalidPcm, UnexpectedEnd,
    BackendFailure, ConsumerFailed, Cancelled, ClosedBeforeEof, ScopeExpired, AlreadyConsumed,
}
class CaptureException internal constructor(
    val fault: CaptureFault,
    internal val coordinatorOrigin: Any?,
) : Exception(fault.name) {
    /** Publicly created exceptions belong to the caller, not capture state. */
    constructor(fault: CaptureFault) : this(fault, null)
}

sealed interface AuthorizationResult {
    /** One scoped authorization to attempt capture, not a durable OS grant. */
    data class Ready(val config: AuthorizedMicrophoneConfig) : AuthorizationResult
    data class Rejected(val reason: CaptureFault, val observed: AccessSnapshot) : AuthorizationResult
}

enum class CapturePhase { Recording, Draining, Closed }
sealed interface CaptureOutcome {
    data class Delivered(val frames: Long) : CaptureOutcome
    data class Aborted(val reason: CaptureFault) : CaptureOutcome
}
/** Independent resource settlement; Closed means logical admission has ended. */
enum class CaptureRelease { NotStarted, Releasing, Released, Failed }
data class CaptureState(
    val phase: CapturePhase,
    val outcome: CaptureOutcome? = null,
    val release: CaptureRelease = CaptureRelease.NotStarted,
)

interface Microphone : AudioInput {
    val state: StateFlow<CaptureState>
    /** Halt producer and allow buffered chunks to drain; never await collector. */
    suspend fun stop()
    /** Abort unless already delivered; no further admission, release once. */
    suspend fun close()
}

/**
 * Internal platform adapter. No concrete backend in this spike.
 * inspect/capabilities must never prompt, enumerate or activate a device.
 * prepare is ONLY invoked by explicit host authorization action in caller
 * context. Backend owns every pending native/JS acquisition until returning
 * Prepared; cancellation, revocation and late completion must release acquired resources.
 * Every potentially prompting operation (including a device open or Web audio resume)
 * belongs here, not in shielded start.
 */
internal interface CaptureBackend {
    val capabilities: CaptureCapabilities
    suspend fun inspect(): AccessSnapshot
    suspend fun prepare(request: MicrophoneRequest): Preparation
}
internal sealed interface Preparation {
    data class Prepared(val permit: PreparedCapture) : Preparation
    data class Rejected(val reason: CaptureFault, val observed: AccessSnapshot) : Preparation
}
/** Host/attempt-bound; start rechecks host/permission, must be proven nonprompt.
 * start/abandon are short bounded settlement operations; failure leaves permit
 * responsible for any partially acquired resources. Success transfers
 * ownership to CaptureBackendSession. */
internal interface PreparedCapture {
    suspend fun start(): CaptureBackendSession
    suspend fun abandon()
}
/** Backend owns limited buffering and actual producer cessation.
 * faults is sticky first fault (including revocation), not a transient event.
 * Explicit stop stops producer, closes chunk stream normally after tail.
 * close aborts pending data, wakes blocked readers and releases; never
 * waits on collector/downstream. No actual data plane in this proposal. */
internal interface CaptureBackendSession {
    val chunks: Flow<PcmChunk>
    val faults: StateFlow<CaptureFault?>
    /** Cached, nonblocking terminal observation sampled under the existing
     * outcome gate after release. Never query an OS or a released handle.
     * Implementations must retain the first sticky fault. */
    fun terminalFault(): CaptureFault? = faults.value
    suspend fun stopProducer()
    suspend fun close()
}
