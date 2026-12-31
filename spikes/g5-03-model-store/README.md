# Actual private browser model store smoke (Related #35)

Uses the existing [Worker browser launcher](../g5-02-worker/README.md)
and exact verified local Wasm/model/PCM inputs, adding only the two
existing official HF-pinned gzip assets; no downloads or corpus change.

```sh
python3 spikes/g5-02-worker/check.py --wasm "$VERIFIED_UPSTREAM_WASM" \
  --fixtures "$EXISTING_PUBLIC_FIXTURES" --cache-models "$VERIFIED_HF_MODEL_DIRECTORY" \
  --browser-root "$EXISTING_VERIFIED_PRIVATE_HEADLESS_SHELL" \
  --work "$NEW_PRIVATE_SCRATCH"
```

New private cache/profile/home/temp, exact previous headless-shell tree,
external network denied (localhost resource server only), same-origin
CSP, explicit local source callback by the test only.
Cold and hot through distinct BrowserModelStore and Worker owners on
the same private browser origin, actual finite English FILE inference,
not a benchmark. Corrupt cached VAD same-size bytes (wrong SHA)
rejected/evicted without source call, next miss then explicit repair,
ASR intact. Content SHA reuse across a second VAD descriptor name.
Own namespace clear preserves independent namespace's tiny sentinel.
Capability fallback, required-unavailable, explicit owned buffer
detachment, configured capacity, invalid oversized descriptor before
source and tiny encoded/decoded gzip hash negatives also exercised.
The existing Worker smoke without --cache-models remains unchanged.
