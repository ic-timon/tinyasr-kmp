// Explicit, same-origin optional audio sidecar. No permission/mediaDevices API.
const BLOCK=2048;
function sameOrigin(url) {
    if(!url||/[\s\\\x00-\x1f\x7f]/.test(url)||/%(?![0-9a-fA-F]{2})/.test(url))throw Error("unsupported");
    const u=new URL(url,location.href);
    if(u.origin!==location.origin||!["https:","http:"].includes(u.protocol)||u.username||u.password) throw Error("unsupported");
    return u.href;
}
function stopStream(stream) {
    if (!(stream instanceof MediaStream)) throw Error("not owned MediaStream");
    let failure=false;
    for (const track of stream.getTracks()) {try{track.stop();}catch{failure=true;}}
    if(failure)throw Error("track release failed");
}
// Own the pending permission-probe result even after its caller leaves.
// A successful probe is NEVER retained as the actual capture stream.
export function probe(promise) {
    let observation=null;
    Promise.resolve(promise).then(stream => {
        stopStream(stream); observation="Granted";
    }, e => {observation=e?.name==="NotAllowedError" ? "Denied" : "Unknown";}).catch(()=>{observation="Unknown";});
    return {observation:()=>observation};
}
export function begin(promise,workletUrl,admit,block,noteFault) {
    let stream=null,context=null,source=null,node=null,track=null,phase="pending",fault=null;
    let closed=false,release=null,expected=0,cleanupFailed=false;
    const disposers=[],trackDisposers=[];
    const fail=reason=>{if(!fault){fault=reason;try{noteFault(reason);}catch{}} phase="fault"; close();};
    const allowed=()=>!closed && admit();
    const guard=()=>{if(!allowed())throw Error("admission ended");};
    function ownedFault(){
        if(track?.readyState!=="live")return "DeviceLost";
        if(track.muted||!track.enabled)return "PrivacyMuted";
        if(context?.state!=="running")return "Interrupted";
        return null;
    }
    function removeTracks() {
        let ok=true;
        for(const detach of trackDisposers.splice(0)){try{detach();}catch{ok=false;}}
        if(stream){const own=stream;stream=null;try{stopStream(own);}catch{ok=false;}}
        if(!ok)throw Error("track cleanup failed");
    }
    function disconnect() {
        let ok=true;
        if(node){
            const own=node;node=null;
            try{own.port.onmessage=null;own.onprocessorerror=null;own.port.close();}catch{ok=false;}
            try{own.disconnect();}catch{ok=false;}
        }
        if(source){const own=source;source=null;try{own.disconnect();}catch{ok=false;}}
        if(!ok)throw Error("node cleanup failed");
    }
    function close() {
        if(release)return release;
        closed=true;
        let ok=!cleanupFailed;
        try{removeTracks();}catch{ok=false;}
        for(const detach of disposers.splice(0)){try{detach();}catch{ok=false;}}
        try{disconnect();}catch{ok=false;}
        const own=context; context=null;
        // Stop/disconnect synchronously; context settlement is bounded and
        // explicit. A permanently pending media promise retains its late
        // disposer independently, never holds caller cleanup open.
        release=new Promise(resolve=>{
            let timer=setTimeout(()=>resolve(false),5000);
            Promise.resolve().then(()=>own?.close()).then(()=>resolve(ok),()=>resolve(false))
                .finally(()=>clearTimeout(timer));
        });
        return release;
    }
    // Always register ownership of eventual returned stream before other
    // work. No cancellation path can lose a late successful acquisition.
    const acquired=Promise.resolve(promise).then(value=>{
        if(closed){stopStream(value);return null;}
        stream=value;guard();
        if(!(stream instanceof MediaStream))throw Error("invalid stream");
        return value;
    });
    let resumed;
    try {
        guard();const url=sameOrigin(workletUrl);
        if(!globalThis.isSecureContext||document.hidden)throw Error("unsupported");
        const hidden=()=>{if(document.hidden)fail("HostInactive");};
        const pagehide=()=>fail("HostInactive");
        document.addEventListener("visibilitychange",hidden);
        globalThis.addEventListener("pagehide",pagehide);
        disposers.push(()=>document.removeEventListener("visibilitychange",hidden),()=>globalThis.removeEventListener("pagehide",pagehide));
        guard();context=new AudioContext();
        if(![16000,44100,48000].includes(context.sampleRate)||!context.audioWorklet)throw Error("unsupported");
        guard();resumed=context.resume();
        Promise.all([acquired,resumed]).then(async ([value])=>{
            guard();const tracks=value.getAudioTracks();
            if(tracks.length!==1||value.getTracks().length!==1||tracks[0].readyState!=="live"||tracks[0].muted||!tracks[0].enabled){
                fail("DeviceUnavailable");return;
            }
            track=tracks[0];
            const statechange=()=>{if(phase==="running"&&context?.state!=="running")fail("Interrupted");};
            const ownContext=context;
            ownContext.addEventListener("statechange",statechange);
            disposers.push(()=>ownContext.removeEventListener("statechange",statechange));
            for(const [name,reason] of [["ended","DeviceLost"],["mute","PrivacyMuted"]]){
                const listener=()=>fail(reason);track.addEventListener(name,listener);
                trackDisposers.push(()=>track.removeEventListener(name,listener));
            }
            guard();await context.audioWorklet.addModule(url);
            guard();source=context.createMediaStreamSource(value);
            guard();node=new AudioWorkletNode(context,"tinyasr-capture-v1",{numberOfInputs:1,numberOfOutputs:0});
            node.onprocessorerror=()=>fail("BackendFailure");
            node.port.onmessage=({data})=>{
                if(closed)return;
                if(!allowed()){fail("Cancelled");return;}
                const invalid=phase==="running"?ownedFault():null;
                if(invalid){fail(invalid);return;}
                if(data?.kind==="fault"){fail(["Overrun","InvalidPcm","DeviceLost"].includes(data.reason)?data.reason:"BackendFailure");return;}
                if(data?.kind==="drained"&&phase==="stopping"){phase="drained";return;}
                if(!["running","stopping"].includes(phase)||data?.kind!=="pcm"||
                    !(data.buffer instanceof ArrayBuffer)||data.buffer.byteLength!==BLOCK*4||
                    !Number.isSafeInteger(data.first)||data.first!==expected||
                    !Number.isInteger(data.frames)||data.frames<1||data.frames>BLOCK){
                    fail("InvalidPcm");return;
                }
                try{
                    if(!block(context.sampleRate,data.first,data.frames,new Float32Array(data.buffer))){
                        fail("Overrun");return;
                    }
                    expected+=data.frames;
                    node.port.postMessage({kind:"ack",buffer:data.buffer},[data.buffer]);
                }catch{fail("BackendFailure");}
            };
            guard();const invalid=ownedFault();
            if(invalid){fail(invalid);return;}
            phase="running";source.connect(node);
        }).catch(e=>{if(!closed)fail(e?.name==="NotAllowedError"?"PermissionDenied":"BackendFailure");});
    }catch(e){acquired.catch(()=>{});fail(e?.message==="unsupported"?"Unsupported":"BackendFailure");}
    return {
        phase:()=>phase, fault:()=>fault,
        rate:()=>context?.sampleRate??0,
        stop(){
            if(phase!=="running")return false;
            const invalid=ownedFault();if(invalid){fail(invalid);return false;}
            phase="stopping";
            // Stop the owned track immediately. Worklet flushes only the
            // already buffered samples; no destination/output connection.
            try{removeTracks();source.disconnect();node.port.postMessage({kind:"stop"});return true;}
            catch{cleanupFailed=true;fail("BackendFailure");return false;}
        },
        close,
    };
}
