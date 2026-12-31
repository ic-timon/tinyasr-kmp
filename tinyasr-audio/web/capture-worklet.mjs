// Bounded, one-owner cross-thread transport. No SharedArrayBuffer/isolation.
const BLOCK = 2048;
class TinyAsrCapture extends AudioWorkletProcessor {
    constructor() {
        super();
        this.buf = new Float32Array(BLOCK);
        this.spare = new Float32Array(BLOCK);
        this.n = 0; this.next = 0; this.pending = false;
        this.stopping = false; this.ended = false; this.channels = 0; this.renderNext=null;
        this.port.onmessage = ({data}) => {
            if (this.ended) return;
            if (data?.kind === "ack" && this.pending && data.buffer instanceof ArrayBuffer &&
                data.buffer.byteLength === BLOCK * 4) {
                this.spare = new Float32Array(data.buffer); this.pending = false;
                if (this.stopping) this.finish();
            } else if (data?.kind === "stop") {
                this.stopping = true; this.finish();
            } else this.fail("InvalidPcm");
        };
    }
    fail(reason) {
        if (!this.ended) { this.ended = true; this.port.postMessage({kind:"fault", reason}); }
    }
    send() {
        if (this.pending || !this.spare) { this.fail("Overrun"); return; }
        if (!this.n) return;
        const buffer = this.buf.buffer, frames = this.n, first = this.next;
        this.next += frames;
        this.buf = this.spare; this.spare = null; this.n = 0; this.pending = true;
        this.port.postMessage({kind:"pcm", first, frames, buffer}, [buffer]);
    }
    finish() {
        if (this.pending) return;
        if (this.n) { this.send(); return; }
        this.ended = true; this.port.postMessage({kind:"drained"});
    }
    process(inputs) {
        if (this.ended) return false;
        if (this.stopping) return true;
        const planes = inputs[0] ?? [];
        if (!planes.length || planes.length > 8 ||
            (this.channels && this.channels !== planes.length)) { this.fail("DeviceLost"); return false; }
        this.channels = planes.length;
        const frames = planes[0].length;
        if (!frames || frames > BLOCK || planes.some(p => p.length !== frames)) {
            this.fail("InvalidPcm"); return false;
        }
        if(!Number.isSafeInteger(currentFrame)||currentFrame<0||
            (this.renderNext!==null&&currentFrame!==this.renderNext)) {this.fail("InvalidPcm");return false;}
        this.renderNext=currentFrame+frames;
        for (let i=0;i<frames;i++) {
            let sum=0;
            for (const plane of planes) {
                const x=plane[i]; if (!Number.isFinite(x)||x < -1||x > 1) {
                    this.fail("InvalidPcm"); return false;
                }
                sum+=x;
            }
            this.buf[this.n++]=sum/planes.length;
            if (this.n===BLOCK) { this.send(); if(this.ended) return false; }
        }
        return true;
    }
}
registerProcessor("tinyasr-capture-v1",TinyAsrCapture);
