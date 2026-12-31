// Test-only fake media APIs. Never invoke real AudioContext/getUserMedia.
const state={created:0,closed:0,stopped:0,acquired:0,processors:[],pending:null};
class Track extends EventTarget {
    constructor(){super();this.readyState="live";this.muted=false;this.enabled=true;}
    stop(){if(this.readyState==="live"){this.readyState="ended";state.stopped++;}}
}
class Stream {
    constructor(){this.track=new Track();}
    getTracks(){return [this.track];}
    getAudioTracks(){return this.getTracks();}
}
class Context extends EventTarget {
    constructor(){super();state.created++;this.state="running";this.sampleRate=16000;this.audioWorklet={addModule:url=>import(url)};}
    resume(){return Promise.resolve();}
    createMediaStreamSource(){return {connect(){},disconnect(){}};}
    close(){state.closed++;this.state="closed";return Promise.resolve();}
}
let Processor;
class FakeProcessor {constructor(){this.port=state.constructionPort;}}
class Node extends EventTarget {
    constructor(){
        super();
        const ports=new MessageChannel();
        this.port=ports.port1;state.constructionPort=ports.port2;
        this.processor=new Processor();state.constructionPort=null;
        state.processors.push(this.processor);
    }
    disconnect(){}
}
Object.assign(globalThis,{
    MediaStream:Stream,AudioContext:Context,AudioWorkletNode:Node,AudioWorkletProcessor:FakeProcessor,
    registerProcessor:(name,c)=>{if(name!=="tinyasr-capture-v1")throw Error("processor");Processor=c;},
    audioFake:state
});
state.acquire=()=>{state.acquired++;return Promise.resolve(new Stream());};
state.delay=()=>{state.acquired++;return new Promise(resolve=>{state.pending=()=>{state.pending=null;resolve(new Stream());};});};
state.feed=(pcm,start,frames)=>{const p=state.processors.at(-1);globalThis.currentFrame=p.testFrame??0;
    p.testFrame=globalThis.currentFrame+frames;return p.process([[pcm.subarray(start,start+frames)]]);};
