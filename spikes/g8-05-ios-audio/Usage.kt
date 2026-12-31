import io.github.ictimon.tinyasr.*
import io.github.ictimon.tinyasr.audio.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Called only by the application's fresh explicit Start action after
 * permission and its own AVAudioSession are ready; this sample never calls it. */
suspend fun recognizeAuthorizedMicrophone(access:IosMicrophoneAccess,asr:TinyAsr,onUpdate:(RecognitionUpdate)->Unit){
    check(access.explicitStart())
    createIosMicrophoneHost(access).withMicrophone{mic->
        asr.recognize(mic).collect{onUpdate(it)}
    }
}

fun main()=runBlocking {
    // Compile/link-only no-device public gate path. Never run in this proof.
    val access=IosMicrophoneAccess()
    val host=createIosMicrophoneHost(access)
    check(host.inspect().permission==PermissionObservation.Unknown)
    access.foreground(true)
    check(access.beginPermissionCheck())
    check(!access.permissionResult(PermissionObservation.Denied))
    host.withAuthorization { observed ->
        check(observed is AuthorizationResult.Rejected && observed.reason==CaptureFault.PermissionDenied)
    }
    val fresh=IosMicrophoneAccess()
    fresh.foreground(true)
    check(fresh.beginPermissionCheck() && fresh.permissionResult(PermissionObservation.Granted))
    check(!fresh.explicitStart()) // host session not ready
    fresh.sessionReady(true)
    createIosMicrophoneHost(fresh).withAuthorization { observed ->
        check(observed is AuthorizationResult.Rejected) // no fresh Start, no recorder
    }
}
