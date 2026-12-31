#!/usr/bin/env python3
"""Fetch the Qualcomm QNN headers and HTP v79 runtime libraries needed to build the optional
on-device generator. Nothing from the vendor SDK is stored in this repository: the files are read
straight out of the public SDK archive with HTTP range requests (about 25 MB of a 2.4 GB zip),
verified against pinned SHA-256 digests and written under the build directory.

Usage: fetch_qnn.py <output dir>
"""

import hashlib
import io
import os
import shutil
import sys
import time
import urllib.request
import zipfile

VERSION = "2.49.0.260730"
URL = (
    "https://softwarecenter.qualcomm.com/api/download/software/sdks/"
    "Qualcomm_AI_Runtime_Community/All/%s/v%s.zip" % (VERSION, VERSION)
)
ROOT = "qairt/%s/" % VERSION
LIBS = {
    "lib/aarch64-android/libQnnHtp.so": "a09b3af28342331b3ec9e57ecbe42bfe54a5fff37c4323ce5685c395ae3ee604",
    "lib/aarch64-android/libQnnHtpV79Stub.so": "2f61eb5be87b72878e7c2f66ec1967ce34abaa4e6ff25eadcef9212b958cbcbb",
    "lib/aarch64-android/libQnnSystem.so": "536201ed918f4066f9ef35671198c072faf9ef04af24545f5fae0fc79aa05baa",
    "lib/hexagon-v79/unsigned/libQnnHtpV79Skel.so": "a2e4f67567a6484b20de557809dd5c1f6dfe9af658a820cd351bcfa7a6b26777",
}
HEADERS = 215
HEADERS_DIGEST = "d9d902e330f291ba219066519368d7d8336ca96dd1f751363ca4e138be6bb192"
STAMP = "%s %s %s" % (VERSION, HEADERS_DIGEST, " ".join(sorted(LIBS.values())))


def fetch(request, attempts=4):
    for attempt in range(attempts):
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                return response.read(), response.headers, response.geturl()
        except Exception:
            if attempt == attempts - 1:
                raise
            time.sleep(2 + 3 * attempt)


class Remote(io.RawIOBase):
    """Seekable read-only view of a remote file, one range request per read."""

    def __init__(self, url):
        _, headers, final = fetch(urllib.request.Request(url, headers={"Range": "bytes=0-0"}))
        self.size = int(headers["Content-Range"].split("/")[1])
        self.url = final
        self.pos = 0

    def seekable(self):
        return True

    def readable(self):
        return True

    def tell(self):
        return self.pos

    def seek(self, offset, whence=0):
        self.pos = (
            offset if whence == 0 else (self.pos + offset if whence == 1 else self.size + offset)
        )
        return self.pos

    def readinto(self, buffer):
        if self.pos >= self.size or not len(buffer):
            return 0
        end = min(self.size, self.pos + len(buffer)) - 1
        data, _, _ = fetch(
            urllib.request.Request(self.url, headers={"Range": "bytes=%d-%d" % (self.pos, end)})
        )
        buffer[: len(data)] = data
        self.pos += len(data)
        return len(data)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def main(out):
    stamp = os.path.join(out, ".verified")
    if os.path.isfile(stamp) and open(stamp).read() == STAMP:
        print("QNN %s already fetched" % VERSION)
        return
    stage = out + ".part"
    shutil.rmtree(stage, ignore_errors=True)
    archive = zipfile.ZipFile(io.BufferedReader(Remote(URL), 1 << 20))
    names = archive.namelist()
    prefix = ROOT + "include/QNN/"
    headers = sorted(n for n in names if n.startswith(prefix) and not n.endswith("/"))
    if len(headers) != HEADERS:
        raise SystemExit("QNN headers: expected %d files, found %d" % (HEADERS, len(headers)))
    digest = hashlib.sha256()
    for name in headers:
        data = archive.read(name)
        relative = name[len(ROOT + "include/") :]
        digest.update(relative.encode() + b"\0" + sha(data).encode() + b"\n")
        target = os.path.join(stage, "include", relative)
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with open(target, "wb") as handle:
            handle.write(data)
    if digest.hexdigest() != HEADERS_DIGEST:
        raise SystemExit("QNN headers: digest mismatch")
    for name, expected in LIBS.items():
        data = archive.read(ROOT + name)
        if sha(data) != expected:
            raise SystemExit("QNN library %s: SHA-256 mismatch" % name)
        target = os.path.join(stage, "jniLibs", "arm64-v8a", os.path.basename(name))
        os.makedirs(os.path.dirname(target), exist_ok=True)
        with open(target, "wb") as handle:
            handle.write(data)
    with open(os.path.join(stage, ".verified"), "w") as handle:
        handle.write(STAMP)
    shutil.rmtree(out, ignore_errors=True)
    os.rename(stage, out)
    print("QNN %s fetched: %d headers, %d libraries" % (VERSION, len(headers), len(LIBS)))


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main(os.path.abspath(sys.argv[1]))
