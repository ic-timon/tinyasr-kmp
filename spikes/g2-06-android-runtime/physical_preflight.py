#!/usr/bin/env python3
"""Offline physical-handset preparation. NO real adb entry point or execution.

Probe/ownership guards accept a synthetic adapter only in tests today.
The CLI hashes reviewed local artifacts and fixture inputs; it does not
establish device identity or authorize a physical run.
"""
import argparse
import hashlib
import re
from dataclasses import dataclass
from pathlib import Path

from strict_compare import read_rows, read_trace, validate_trace, sha
from validation_inputs import PINNED, inputs, verified_bytes

PACKAGE = "spike.runtime"
REPEAT = "6db2815eb04ffd680b87ea335cb6b49e275f84ef118b05e8b8e18691411586ed"


def require(ok, why):
    if not ok:
        raise ValueError(why)


@dataclass(frozen=True)
class Target:
    serial: str
    transport: int
    port: int
    server_pid: int
    nonce: str
    dedicated: bool

    def __post_init__(self):
        require(self.dedicated is True, "explicit dedicated handset opt-in required")
        require(type(self.serial) is str and re.fullmatch(r"[A-Za-z0-9._-]{1,128}", self.serial)
                and not self.serial.lower().startswith("emulator-") and self.serial not in (".", ".."),
                "explicit USB serial required")
        require(type(self.transport) is int and self.transport > 0, "unique transport id required")
        require(type(self.port) is int and 1024 <= self.port <= 65535 and self.port != 5037,
                "non-default isolated server port required")
        require(type(self.server_pid) is int and self.server_pid > 1,
                "owned server pid required")
        require(type(self.nonce) is str and re.fullmatch(r"[0-9a-f]{32}", self.nonce),
                "unique scratch run nonce required")

    @property
    def remote(self):
        return "/data/local/tmp/tinyasr-g2-06-physical-" + self.nonce

    @property
    def selector(self):
        # Transport-id selector is bound to the independently verified USB
        # serial. No bare/default adb, broad inventory or selector fallback.
        return ("-H", "127.0.0.1", "-P", str(self.port), "-t", str(self.transport))


class DryGuard:
    """State model for a *future* reviewed collector; no real adapter here.

    read(argv) and owns_server(pid,port) are injected by synthetic tests.
    Return only scoped cleanup intentions, never issue a mutation command.
    """
    def __init__(self, target, read, owns_server):
        self.target, self.read, self.owns_server = target, read, owns_server
        self.baseline = None
        self.owned = set()
        self.uncertain = set()
        self._terminal = False

    def _read(self, *words):
        def server():
            require(self.owns_server(self.target.server_pid, self.target.port) is True,
                    "server identity lost/uncertain; stop, no cleanup")
        server()
        value = self.read(self.target.selector + words)
        server()
        require(type(value) is str, "ambiguous read response")
        return value

    def identity(self):
        require(not self._terminal, "terminal loss; manual review/fresh authorization required")
        try:
            return self._identity()
        except BaseException:
            # Even a failed or interrupted probe leaves identity uncertain.
            # Never accept a later return to the same apparent coordinates.
            self._terminal = True
            raise

    def _identity(self):
        require(self._read("get-serialno") == self.target.serial, "target serial changed")
        require(self._read("get-state") == "device", "target unavailable/ambiguous")
        usb = self._read("get-devpath")
        require(type(usb) is str and re.fullmatch(r"usb:[A-Za-z0-9._:-]{1,128}", usb),
                "explicit USB transport required")
        def prop(name):
            return self._read("shell", "-T", "getprop", name)
        require(prop("ro.kernel.qemu") in ("", "0"), "not a physical handset")
        require(prop("sys.boot_completed") == "1", "not booted")
        require(prop("ro.product.cpu.abi") == "arm64-v8a", "wrong ABI")
        sdk = prop("ro.build.version.sdk")
        page = self._read("shell", "-T", "getconf", "PAGE_SIZE")
        require(type(sdk) is str and re.fullmatch(r"[0-9]{2,3}", sdk) and int(sdk) >= 23,
                "wrong/unknown SDK")
        require(page in ("4096", "16384"), "wrong/unknown page size")
        require(self._read("get-serialno") == self.target.serial, "target changed during probe")
        result = (usb, sdk, page)
        if self.baseline is not None:
            require(result == self.baseline, "target geometry changed")
        return result

    def preflight(self, *, package_absent, directory_absent):
        require(self.baseline is None, "fresh run required")
        identity = self.identity()
        # Independent exact package/user and exact directory absence checks;
        # never infer absence from arbitrary adb failure. A future operator
        # adapter must prove these booleans using scoped successful probes.
        if not (package_absent is True and directory_absent is True):
            self._terminal = True
            raise ValueError("preexisting or uncertain test resources; refuse")
        self.baseline = identity
        return identity

    def record_exclusive_success(self, resource):
        require(self.baseline is not None, "preflight required")
        require(not self.uncertain, "interrupted resource; no further admissions")
        self.identity()
        require(resource in ("package", "directory") and resource not in self.owned
                and resource not in self.uncertain, "unexpected resource")
        # Only after successful exclusive creation and actual ownership
        # verification. This does not itself prove package/directory ownership.
        self.owned.add(resource)

    def interrupted(self, resource):
        require(resource in ("package", "directory"), "unexpected resource")
        self.owned.discard(resource)
        self.uncertain.add(resource)

    def cleanup_intentions(self):
        require(self.baseline is not None, "preflight required")
        self.identity()
        # A changed target or ambiguous ownership never gets cleanup. A
        # verified resource may be proposed independently; an uncertain one
        # is an explicit manual review blocker. No recursive rm command.
        return {"owned_package": PACKAGE if "package" in self.owned else None,
                "owned_directory": self.target.remote if "directory" in self.owned else None,
                "manual_review": sorted(self.uncertain)}


def checked_trace(path):
    """Syntax/full schedule only; not proof of runtime or artifact provenance."""
    data = read_trace(path)
    groups = validate_trace(read_rows(data))
    return {"sha256": sha(data), "groups": len(groups),
            "calls": sum(map(len, groups.values()))}


def local_inputs(apk, apk_sha, binary, binary_sha, smoke, reference):
    verified_bytes(apk, apk_sha)
    verified_bytes(binary, binary_sha)
    paths = inputs(smoke, reference)
    en = verified_bytes(paths["pcm/en.f32le"], PINNED["pcm/en.f32le"])
    silence = verified_bytes(paths["pcm/silence.f32le"], PINNED["pcm/silence.f32le"])
    require(hashlib.sha256(silence.join([en]*4)).hexdigest() == REPEAT,
            "derived repeat fixture mismatch")
    return len(paths) + 1


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--apk", required=True, type=Path)
    p.add_argument("--apk-sha", required=True)
    p.add_argument("--binary", required=True, type=Path)
    p.add_argument("--binary-sha", required=True)
    p.add_argument("--smoke", required=True, type=Path)
    p.add_argument("--reference", required=True, type=Path)
    p.add_argument("--serial", required=True)
    p.add_argument("--transport", required=True, type=int)
    p.add_argument("--port", required=True, type=int)
    p.add_argument("--server-pid", required=True, type=int)
    p.add_argument("--nonce", required=True)
    p.add_argument("--dedicated-test", action="store_true")
    a = p.parse_args()
    try:
        target = Target(a.serial, a.transport, a.port, a.server_pid, a.nonce, a.dedicated_test)
        count = local_inputs(a.apk, a.apk_sha, a.binary, a.binary_sha, a.smoke, a.reference)
    except (ValueError, OSError) as e:
        p.exit(2, f"BLOCKED offline preparation: {e}\n")
    print(f"OFFLINE ONLY: two artifact digests and {count} fixture digests verified.")
    print("No adb/device queried. Target declaration unverified. Device access NOT authorized.")
    print("Separate operator approval, identity/absence checks, exclusive provisioning and evidence required.")
    print("Proposed exact staging directory:", target.remote)


if __name__ == "__main__":
    main()
