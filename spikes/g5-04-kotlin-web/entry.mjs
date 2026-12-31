// Test-only load of the actual independently linked Kotlin application.
import("./app.mjs").catch(error=>{globalThis.workerSmoke={ok:false,error:String(error)};});
