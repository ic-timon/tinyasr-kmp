package io.github.ictimon.tinyasr.audio.proposal

internal typealias JvmForegroundSignals=ForegroundSignals

/** Internal AppKit worker invocation. No main or passive capture entry. */
internal object JvmForegroundHost {
    @JvmStatic external fun cachedSignal():Int
    @JvmStatic external fun observeSignal():Int
    @JvmStatic external fun admitSignal(phase:Int):Int
    @JvmStatic external fun stopRequested():Boolean
    @JvmStatic fun smoke():String {
        check(cachedSignal()==DesktopResult.STALE)
        check(MacJni.version()==1 && MacJni.status(0)==DesktopResult.STALE)
        return "PASS JVM embedded actual native invalid-token smoke"
    }
    @JvmStatic fun run():String = runTask(object:JvmForegroundSignals{
        override fun cached()=cachedSignal()
        override fun observe()=observeSignal()
        override fun admit(phase:Int)=admitSignal(phase)
        override fun stop()=stopRequested()
    },MacJni)
    internal fun runTask(signals:JvmForegroundSignals,native:MacCalls):String =
        ForegroundValidationTask.run(signals,native,"JVM"){value->
            "%.6f".format(java.util.Locale.ROOT,value)
        }
}
