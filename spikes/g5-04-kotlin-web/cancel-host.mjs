// Test-only same-origin host. Only the admitted cache probe is suspended.
const state = globalThis.typedCancelProbe = {calls:[],release:null};
export function createHost() {
    return {async call(op) {
        state.calls.push(op);
        switch(op) {
            case "init": return {};
            case "asset":
                await new Promise(resolve=>{state.release=resolve;});
                throw Object.assign(new Error("simulated cache miss"),{code:"missing"});
            case "close": return {};
            default: throw Error("unexpected post-cancellation admission");
        }
    }};
}
