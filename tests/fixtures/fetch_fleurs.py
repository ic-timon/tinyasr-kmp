#!/usr/bin/env python3
"""Optional online provenance reproduction: read only bounded source tar prefixes.

Offline tests use the committed unchanged WAV files. This command obtains the
same three members directly from the pinned public Google FLEURS revision,
verifies the source docs/TSV and HF archive metadata, and writes a new directory.
It does not download a full audio archive or modify the repository fixtures.
"""
import argparse
import csv
import hashlib
import json
from pathlib import Path, PurePosixPath
import tarfile
import urllib.request

from prepare import ROOT, require, verified_identity, sha256

LIMIT = 16 * 1024 * 1024
UA = "tinyasr-kmp-fixture-probe/1.0 (https://github.com/ic-timon/tinyasr-kmp)"


def request(url, range_header=None):
    headers = {"User-Agent": UA, "Accept-Encoding": "identity"}
    if range_header:
        headers["Range"] = range_header
    return urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=60)


def git_blob(data):
    return hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()


def exact_doc(url, expected):
    with request(url) as reader:
        data = reader.read(expected["size"] + 1)
    verified_identity(data, expected, url)
    require(git_blob(data) == expected["git_blob"], "document Git blob mismatch")
    return data


class BoundedReader:
    def __init__(self, response):
        self.response = response
        self.count = 0

    def read(self, n=-1):
        if n < 0:
            n = 65536
        require(self.count + n <= LIMIT, "archive prefix exceeds 16 MiB budget")
        data = self.response.read(n)
        self.count += len(data)
        return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, default=ROOT / "manifest.json")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    require(not args.output.exists(), "output directory already exists")
    manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
    dataset = manifest["fleurs"]
    require(dataset["repository"] == "https://huggingface.co/datasets/google/fleurs", "unexpected dataset")
    rev, base = dataset["revision"], dataset["repository"]
    with request(f"https://huggingface.co/api/datasets/google/fleurs/revision/{rev}?blobs=true") as f:
        metadata = json.load(f)
    require(metadata["sha"] == rev and metadata["id"] == "google/fleurs", "dataset revision mismatch")
    require(metadata["cardData"]["license"] in ("cc-by-4.0", ["cc-by-4.0"]), "dataset license mismatch")
    catalog = {file["rfilename"]: file for file in metadata["siblings"]}
    card = exact_doc(f"{base}/raw/{rev}/README.md", dataset["model_card"])
    require(catalog["README.md"]["blobId"] == git_blob(card), "card metadata mismatch")
    collected = {}
    for fixture in manifest["speech"]:
        name, source = fixture["id"], fixture["source"]
        archive = catalog[source["archive_path"]]
        lfs = source["archive_hf_lfs"]
        require(archive["size"] == archive["lfs"]["size"] == lfs["size"] and
                archive["lfs"]["sha256"] == lfs["sha256"] and
                archive["blobId"] == lfs["git_pointer_blob"], "archive LFS metadata differs")
        tsv = exact_doc(f"{base}/resolve/{rev}/{source['tsv_path']}", source["tsv_file"])
        require(catalog[source["tsv_path"]]["blobId"] == git_blob(tsv), "TSV metadata mismatch")
        line = tsv.splitlines(keepends=True)[source["tsv_line"] - 1]
        require(sha256(line) == source["tsv_line_sha256"], "source TSV row digest mismatch")
        fields = next(csv.reader([line.decode("utf-8")], delimiter="\t"))
        require(len(fields) == 7 and int(fields[0]) == source["sentence_id"] and
                fields[1] == source["recording_filename"] and
                fields[2] == fixture["reference"]["raw"] and fields[3] == fixture["reference"]["normalized"] and
                int(fields[5]) == source["tsv_num_samples"], "source TSV row fields mismatch")
        with request(f"{base}/resolve/{rev}/{source['archive_path']}", f"bytes=0-{LIMIT-1}") as response:
            require(response.status == 206 and
                    response.headers.get("Content-Range") == f"bytes 0-{LIMIT-1}/{lfs['size']}",
                    "server did not provide the requested bounded archive range")
            bounded = BoundedReader(response)
            with tarfile.open(fileobj=bounded, mode="r|gz") as archive_stream:
                ordinal = 0
                for member in archive_stream:
                    if not member.isfile() or not member.name.lower().endswith(".wav"):
                        continue
                    ordinal += 1
                    if member.name != source["archive_member"]:
                        require(ordinal < source["wav_ordinal"], "archive member order changed")
                        continue
                    require(ordinal == source["wav_ordinal"] and
                            PurePosixPath(member.name).name == source["recording_filename"],
                            "source member identity differs")
                    require(member.size == fixture["source_wav"]["size"], "source member size differs")
                    audio = archive_stream.extractfile(member).read()
                    verified_identity(audio, fixture["source_wav"], name + " official WAV")
                    collected[name] = audio
                    print(f"PASS: {name}, exact member, {bounded.count} compressed bytes read")
                    break
        require(name in collected, "source WAV member missing")
    args.output.mkdir(parents=True)
    for name, raw in collected.items():
        (args.output / (name + ".wav")).write_bytes(raw)
    print("PASS: pinned source docs, rows, 3 unmodified WAVs; full audio archives not fetched")


if __name__ == "__main__":
    main()
