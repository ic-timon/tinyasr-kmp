package io.github.ictimon.tinyasr.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Dedicated host UI policy seam (not a platform permission API). All methods
 * must be serially invoked by the host UI/event dispatcher; a permission
 * callback can be marshalled onto that dispatcher. The published snapshot
 * is a cached, thread-safe capture observation. Permission result alone
 * never authorizes native resource acquisition.
 */
internal class MacForegroundPermission : MacHostAccess {
    private enum class Stage { Idle, Checking, Ready, Armed, Consumed, Terminal }
    private var stage=Stage.Idle
    private val state=MutableStateFlow(MacAccess(PermissionObservation.Unknown,false))
    override val snapshot:StateFlow<MacAccess> = state.asStateFlow()

    fun focus(active:Boolean){
        val previous=state.value
        if(!active && (stage==Stage.Armed || stage==Stage.Consumed)){
            stage=Stage.Terminal
            state.value=previous.copy(foreground=false,terminal=previous.terminal?:CaptureFault.HostInactive)
        }else state.value=previous.copy(foreground=active)
    }
    fun beginPermission():Boolean{
        if(stage!=Stage.Idle || !state.value.foreground)return false
        stage=Stage.Checking;return true
    }
    fun permissionResult(permission:PermissionObservation):Boolean{
        if(stage!=Stage.Checking)return false
        stage=if(permission==PermissionObservation.Granted)Stage.Ready else Stage.Terminal
        val reason=when(permission){
            PermissionObservation.Granted -> null
            PermissionObservation.Denied -> CaptureFault.PermissionDenied
            PermissionObservation.Restricted -> CaptureFault.PermissionRestricted
            PermissionObservation.NotDetermined -> CaptureFault.PermissionUndetermined
            PermissionObservation.Unknown,PermissionObservation.NotApplicable -> CaptureFault.PermissionUnknown
        }
        val previous=state.value
        state.value=previous.copy(permission=permission,terminal=previous.terminal?:reason)
        return stage==Stage.Ready
    }
    fun explicitStart():Boolean {
        if(stage!=Stage.Ready || !state.value.foreground)return false
        stage=Stage.Armed;return true
    }
    fun cancel(){
        stage=Stage.Terminal
        state.value=state.value.copy(terminal=state.value.terminal?:CaptureFault.Cancelled)
    }
    fun revoke(){
        stage=Stage.Terminal
        state.value=state.value.copy(permission=PermissionObservation.Denied,
            terminal=state.value.terminal?:CaptureFault.PermissionRevoked)
    }
    internal fun terminate(reason:CaptureFault){
        stage=Stage.Terminal
        state.value=state.value.copy(terminal=state.value.terminal?:reason)
    }
    override suspend fun requestForUserAction():MacAccess = consume()

    internal fun consume():MacAccess {
        // Host calls this entry from its serialized explicit Start action,
        // not from an arbitrary worker. Repeated/non-armed entry rejects.
        val observed=state.value
        if(stage!=Stage.Armed || !observed.foreground)
            return observed.copy(terminal=observed.terminal?:if(!observed.foreground)CaptureFault.HostInactive else CaptureFault.ScopeExpired)
        stage=Stage.Consumed
        return observed
    }
}
