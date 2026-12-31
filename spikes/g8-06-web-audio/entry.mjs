// Fake APIs installed FIRST: actual browser media APIs are never invoked.
import "./fake-media.mjs";
import("./app.mjs").catch(error=>{globalThis.workerSmoke={ok:false,error:String(error)};});
