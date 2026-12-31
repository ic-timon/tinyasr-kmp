# G5-02 actual Web Worker internal transport (Related #33)

Owner explicitly approved non-release Web work while #30 strict fresh
artifact reproducibility remains blocked. Uses only existing, exact
verified upstream prebuilt Wasm (not accepted as release output).
Mac ARM64 macOS27.2.1 (26B131), Python3.14.7, Node26.10.0, actual
pinned private Chromium headless-shell revision1248.
Browser tree SHA256
`80fa217403ab5b7142461758ad9d7ecfd5cca3ac0bbe5aba1f02a1bf2ebe6220`.
No download, actual device/microphone, user browser/default cache,
external network or model distribution.

Actual exact local inputs (all verified before staging and browser
test checks again, Worker independently verifies Wasm/model hashes):
| Input | bytes | SHA256 |
|---|---:|---|
| pinned upstream SIMD128 Wasm | 885977 | `feaf674f85b66ff80243397f3c10f103d5eef92ffae277490601ea45af2eb0e7` |
| en/es/it/pt decoded ASR | 36923569 | `93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3` |
| decoded Silero VAD | 2204103 | `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31` |
| authorized existing FLEURS en PCM | 482560 | `06cc04ae48489b7b21000a2c3bfb6f21d687757791824dd16a5288998aaeed3f` |

Fixture attribution [retained here](../../tests/fixtures/NOTICE.md).
Actual [smoke command](../../spikes/g5-02-worker/README.md) with new
private scratch selected assets and verified browser clone. Browser uses
inherited CDP pipes, private allowlisted 127.0.0.1 server, same-origin
CSP, outer sandbox external network denied (only localhost). Initial
sandbox notation / nested-seatbelt attempts refused before browser
execution; final supported outer loopback-only sandbox inherited by
headless child, no browser installation or settings modifications.

Final actual browser receipt: ABI10, model languages en/es/it/pt,
chunk320ms; same 120,640 PCM samples, 1,600 frame chunks, default
beam. Actual LIVE20 native events, 17 final timed units; FILE17 timed
units through finish+drain until null. Both rendered:
“Although free people were inside the house when the car impacted it,
none of them were hurt.” This is recorded real limited fixture output,
not a quality gate, no cross-host parity claim. Main-thread interval
ran 542 callbacks during actual LIVE Worker work (observation only,
not latency guarantee). Both ordinary native/JS failures and Worker
lifecycle verified: bad hash, invalid PCM and wrong handles recover;
bounded one request, copy preserves caller buffer and explicit transfer
detaches it; model release refused with active child; invalid repeated
finish/release refused; cooperative task cancel and next task creation;
graceful/repeat close; hard Worker termination rejects a pending init;
separate actual Worker startup failure; inert Worker closes silently,
configurable client timeout rejects and prevents reuse. Production
fatal RuntimeError path is designed to abandon realm without further
native calls; no actual TinyASR trap deliberately induced or claimed.

Independent review correction: actual model+9 empty FILE tasks filled the
ten-handle cap; both additional model open (before model hashing) and
additional task creation rejected without mutating the existing handles.
After the first actual FILE push, a second push and premature finish
were rejected until next returned null; correct draining then recognized
the complete same fixture and finished/drained normally. Cancel/release
remain available for cleanup without draining.

No public Kotlin facade/Browser ModelStore, LID/Auto/context/TinyPar,
Worker asset distribution or formal Web acceptance. #33 partial
non-release development implementation, #30 still OPEN and empty
Wasm attestation table unchanged. Later #35/#40 separate.
