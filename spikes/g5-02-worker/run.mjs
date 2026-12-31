// Existing private local assets only; Chrome CDP over inherited pipes.
import { createServer } from "node:http";
import { createReadStream, statSync, readFileSync } from "node:fs";
import { spawn } from "node:child_process";
import { setTimeout as delay } from "node:timers/promises";
const cfg=JSON.parse(readFileSync(process.argv[2],"utf8"));
const server=createServer((request,response)=>{
    const file=cfg.files[request.url];
    if(request.method!=="GET" || !file || !Object.hasOwn(cfg.files,request.url)) {response.writeHead(404).end();return;}
    response.writeHead(200,{"Content-Length":statSync(file.path).size,"Content-Type":file.type,
        "Cache-Control":"no-store","Content-Security-Policy":"default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self'; connect-src 'self'; object-src 'none'"});
    createReadStream(file.path).pipe(response);
});
await new Promise((resolve,reject)=>{server.once("error",reject);server.listen(0,"127.0.0.1",resolve)});
const port=server.address().port;
// Inherits the launcher's external-network-denied loopback-only sandbox.
const chrome=spawn(cfg.exe,["--headless","--no-sandbox",
    "--disable-gpu","--disable-background-networking","--disable-sync","--disable-component-update",
    "--disable-extensions","--no-first-run","--no-default-browser-check","--user-data-dir="+cfg.profile,
    "--remote-debugging-pipe","about:blank"],{env:cfg.env,stdio:["ignore","ignore","pipe","pipe","pipe"]});
let pending=new Map(), sequence=0, buffer="", stderr="";
chrome.stderr.on("data",chunk=>{stderr=(stderr+chunk.toString()).slice(-16000)});
const fail=error=>{for(const p of pending.values()){clearTimeout(p.timer);p.reject(error)}pending.clear()};
chrome.on("exit",(code)=>fail(new Error("headless child exited "+code+" "+stderr)));
chrome.on("error",fail);
chrome.stdio[4].on("data",chunk=>{
    buffer+=chunk.toString();
    for(;;) {
        const end=buffer.indexOf("\0");if(end<0)break;
        let message;
        try{message=JSON.parse(buffer.slice(0,end))}catch(error){fail(error);return}
        buffer=buffer.slice(end+1);
        const request=pending.get(message.id);
        if(request){pending.delete(message.id);clearTimeout(request.timer);
            if(message.error)request.reject(new Error(JSON.stringify(message.error)));else request.resolve(message.result)}
    }
});
function command(method,params={},sessionId){
    return new Promise((resolve,reject)=>{
        const id=++sequence,timer=setTimeout(()=>{pending.delete(id);reject(new Error("CDP timeout "+method+" "+stderr))},10000);
        pending.set(id,{resolve,reject,timer});chrome.stdio[3].write(JSON.stringify({id,method,params,...(sessionId?{sessionId}:{})})+"\0");
    });
}
try{
    const target=await command("Target.createTarget",{url:"about:blank"});
    const {sessionId}=await command("Target.attachToTarget",{targetId:target.targetId,flatten:true});
    await command("Page.enable",{},sessionId);
    await command("Page.navigate",{url:"http://127.0.0.1:"+port+"/"},sessionId);
    const deadline=Date.now()+120000;
    let outcome=null;
    while(Date.now()<deadline){
        const r=await command("Runtime.evaluate",{expression:"globalThis.workerSmoke",returnByValue:true},sessionId);
        outcome=r?.result?.value;
        if(outcome)break;
        await delay(100);
    }
    if(!outcome?.ok)throw new Error("Worker smoke failed: "+JSON.stringify(outcome)+" "+stderr);
    console.log(JSON.stringify(outcome.value,null,2));
}finally{
    fail(new Error("CDP closing"));
    chrome.kill("SIGTERM");
    await new Promise(resolve=>server.close(resolve));
}
