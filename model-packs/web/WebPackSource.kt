@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.github.ictimon.tinyasr.packs

import io.github.ictimon.tinyasr.*
import kotlinx.coroutines.await
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.js.JsAny
import kotlin.js.Promise

private val paths = mapOf(
    /* GENERATED_ENTRIES */
)

// Explicit opt-in same-origin static resource source. No redirects, discovery,
// default URL or arbitrary resource names; exact size bounds before allocating
// the final Blob. BrowserModelStore checks encoded and decoded SHA hashes.
fun browserModelPackSource(base: String): BrowserByteSource {
    val directory = validateBase(base) ?: throw AsrException.InvalidInput("explicit same-origin model resource directory required")
    return BrowserByteSource { asset ->
        val path = paths[asset] ?: throw AsrException.InvalidInput("unknown browser pack asset")
        val size = asset.gzip?.sizeBytes ?: throw AsrException.InvalidInput("missing browser gzip size")
        currentCoroutineContext().ensureActive()
        val job = fetchAsset(directory,path,size.toInt())
        val envelope = try {
            fetchResult(job).await<JsAny>().also { currentCoroutineContext().ensureActive() }
        }
            finally { abortFetch(job) }
        val blob = suppliedBlob(envelope) ?: throw AsrException.ModelUnavailable("browser pack resource unavailable")
        BrowserBytes.fromBlob(blob)
    }
}

@JsFun("""(base)=>{
    try {
        if(typeof base!=="string" || !base || /[?#\\]/.test(base)) return null;
        const u=new URL(base,location.href);
        if(u.origin!==location.origin || !["http:","https:"].includes(u.protocol) ||
           u.username || u.password || !u.pathname.endsWith("/")) return null;
        return u.href;
    } catch (_) { return null; }
}""")
private external fun validateBase(base:String):String?

@JsFun("""(base,path,size)=>{
    const controller=new AbortController();
    const promise=(async()=>{
        try {
            const url=new URL("tinyasr-models/"+path,base);
            if(url.origin!==location.origin || !url.href.startsWith(base)) return {};
            const response=await fetch(url,{redirect:"error",credentials:"same-origin",signal:controller.signal});
            if(!response.ok || response.redirected || response.url!==url.href || !response.body) return {};
            const contentLength=response.headers.get("content-length");
            const encoding=response.headers.get("content-encoding");
            const reader=response.body.getReader();
            let complete=false;
            try {
                if((contentLength!==null && contentLength!==String(size)) || (encoding && encoding!=="identity")) return {};
                let total=0;
                const bytes=new Uint8Array(size);
                for(;;) {
                    const {done,value}=await reader.read();
                    if(done) break;
                    if(!(value instanceof Uint8Array) || value.byteLength===0 || value.byteLength>size-total) return {};
                    bytes.set(value,total);
                    total+=value.byteLength;
                }
                if(total!==size) return {};
                complete=true;
                return {blob:new Blob([bytes])};
            } finally {
                if(!complete) await reader.cancel().catch(()=>{});
                reader.releaseLock();
            }
        } catch (_) {return {};}
    })();
    return {promise,abort:()=>controller.abort()};
}""")
private external fun fetchAsset(base:String,path:String,size:Int):JsAny
@JsFun("(job)=>job.promise")
private external fun fetchResult(job:JsAny):Promise<JsAny>
@JsFun("(job)=>job.abort()")
private external fun abortFetch(job:JsAny)

@JsFun("(r)=>r.blob??null")
private external fun suppliedBlob(r:JsAny):JsAny?
