# G1-02 compile-only contract review

**Proposal, not freeze.** Two isolated KMP library modules: contract and
independent consumer. The actual SDK project does not include these
modules. The consumer is a separate module, so calls cannot access
internal declarations. The facade/input factories deliberately throw
an unimplemented proposal error if invoked. Only PcmChunk value semantics
are executable here for contract exploration. No fake ASR output.

See [API proposal](../../docs/api-contract.md), actual
[consumer examples](consumer/src/Usage.kt), and [contract](contract/src/Contract.kt).
No Compose dependency, no microphone, model or C library.

Reproduce on the validated macOS arm64 host using the pinned official
wrapper and existing JDK/isolated dependency cache:

    work="$(mktemp -d /tmp/tinyasr-api-review.XXXXXX)"
    cp -R spikes/g1-02 "$work/project"
    cp kotlin kotlin.bat "$work/project/"
    export PLAYWRIGHT_BROWSERS_PATH="$work/playwright"
    export PLAYWRIGHT_SKIP_BROWSER_GC=1
    cd "$work/project"
    ./kotlin build
    ./kotlin test -p jvm -p macosArm64

No browser targets or runners present. The copied wrapper precisely matches
repository pin; no production dependency added. Kotlin 2.5.0, coroutines
1.10.2 candidate, JDK 21; compile-only consumer examples use separate
contract module (not published artifact). G1-03/04 and later real native
bindings/lease/cancellation tests still required.
