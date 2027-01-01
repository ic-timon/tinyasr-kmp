// Preserve exact linked consumer and distinguish import/instantiation from its SDK receipt.
globalThis.webkitProof = {stage:"import"};
try {
    await import("./app.mjs");
    globalThis.webkitProof = {stage:"sdk"};
    const timer = setInterval(() => {
        const outcome = globalThis.workerSmoke;
        if (!outcome) return;
        clearInterval(timer);
        globalThis.webkitProof = outcome.ok
            ? {stage:"pass",value:outcome.value}
            : {stage:"sdk-failed"};
    }, 100);
} catch(error) {
    globalThis.webkitProof = {stage:"import-failed",kind:error?.constructor?.name};
}
