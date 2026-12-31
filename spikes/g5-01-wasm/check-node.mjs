import {readFileSync, statSync} from "node:fs";
import "./abi.js";

const path = process.argv[2];
if (process.argv.length !== 3 || statSync(path).size > 8 * 1024 * 1024)
    throw new Error("Explicit bounded wasm artifact required");
console.log(JSON.stringify(globalThis.checkTinyAsrWasm(readFileSync(path))));
