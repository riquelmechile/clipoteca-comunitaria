#!/usr/bin/env python3
"""Fetch the ONNX Runtime Java binding and make it load against the library the app ships.

The app carries one libonnxruntime.so, the 1.28.2 build that comes inside sherpa-onnx. Maven has
no 1.28.2 Java binding, only 1.28.0, and its JNI library asks the dynamic linker for the three C
entry points with the version tag VERS_1.28.0. The 1.28.2 library exports the same entry points
under the tag VERS_1.28.2, so Android refuses to load the JNI library (UnsatisfiedLinkError).

This script downloads the 1.28.0 AAR, checks it against a pinned SHA-256, and writes a copy where
the arm64 JNI library asks for VERS_1.28.2 instead. Nothing else in that library changes: one
version name and its hash. The copy keeps only the arm64 JNI library and drops the AAR's own
libonnxruntime.so, so the app never packages two of them.

Usage: fetch_onnx_java.py <output aar>
"""

import hashlib
import io
import os
import struct
import sys
import time
import urllib.request
import zipfile

NAME = "onnxruntime-android-1.28.0.aar"
PATH = "com/microsoft/onnxruntime/onnxruntime-android/1.28.0/" + NAME
SOURCES = (
    "https://repo1.maven.org/maven2/" + PATH,
    "https://maven-central.storage-download.googleapis.com/maven2/" + PATH,
)
AAR_BYTES = 45634470
AAR_SHA = "f351a0638696f54b35184290dbc001d66daae17281ad0b548d2c70347d53b8a9"
JNI = "jni/arm64-v8a/libonnxruntime4j_jni.so"
JNI_SHA = "99db53ca399095cfa17f3f40924b1012a0ff5846c32198e8cef01dd8480f6b45"
PATCHED_SHA = "784122ee634945519cadf68a1a84ed27110ea09900efc2eb1bc6b28bdc69a1c7"
LIBRARY = b"libonnxruntime.so"
OLD = b"VERS_1.28.0"
NEW = b"VERS_1.28.2"
SHT_GNU_VERNEED = 0x6FFFFFFE


def sha(data):
    return hashlib.sha256(data).hexdigest()


def elf_hash(name):
    value = 0
    for byte in name:
        value = (value << 4) + byte
        high = value & 0xF0000000
        if high:
            value ^= high >> 24
        value &= ~high & 0xFFFFFFFF
    return value


def text(data, offset):
    return bytes(data[offset : data.index(b"\0", offset)])


def retag(original):
    """Return the library with its one VERS_1.28.0 requirement renamed to VERS_1.28.2."""
    data = bytearray(original)
    if data[:6] != b"\x7fELF\x02\x01":
        raise SystemExit("JNI library: not a little-endian ELF64 file")
    (section_offset,) = struct.unpack_from("<Q", data, 0x28)
    entry_size, count = struct.unpack_from("<HH", data, 0x3A)
    sections = [
        struct.unpack_from("<IIQQQQIIQQ", data, section_offset + i * entry_size)
        for i in range(count)
    ]
    needs = [s for s in sections if s[1] == SHT_GNU_VERNEED]
    if len(needs) != 1:
        raise SystemExit("JNI library: expected one version requirement section")
    strings = sections[needs[0][6]][4]
    changed = 0
    need = needs[0][4]
    for _ in range(needs[0][7]):
        _, aux_count, file_name, aux, following = struct.unpack_from("<HHIII", data, need)
        entry = need + aux
        for _ in range(aux_count):
            tag, _, _, name, next_entry = struct.unpack_from("<IHHII", data, entry)
            if text(data, strings + file_name) == LIBRARY and text(data, strings + name) == OLD:
                if tag != elf_hash(OLD):
                    raise SystemExit("JNI library: unexpected version hash")
                struct.pack_into("<I", data, entry, elf_hash(NEW))
                data[strings + name : strings + name + len(OLD)] = NEW
                changed += 1
            entry += next_entry
        need += following
    if changed != 1 or OLD in data:
        raise SystemExit("JNI library: expected exactly one %s requirement" % OLD.decode())
    return bytes(data)


def download():
    failure = None
    for url in SOURCES:
        for attempt in range(3):
            try:
                with urllib.request.urlopen(url, timeout=120) as response:
                    data = response.read()
                if len(data) == AAR_BYTES and sha(data) == AAR_SHA:
                    return data
                failure = "size or SHA-256 mismatch from " + url
                break
            except Exception as error:
                failure = "%s: %s" % (url, error)
                time.sleep(2 + 3 * attempt)
    raise SystemExit("ONNX Runtime AAR: " + str(failure))


def main(out):
    source = zipfile.ZipFile(io.BytesIO(download()))
    part = out + ".part"
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with zipfile.ZipFile(part, "w", zipfile.ZIP_DEFLATED) as target:
        for item in source.infolist():
            name = item.filename
            if name.startswith("jni/") and not name.endswith("/") and name != JNI:
                continue
            data = source.read(name)
            if name == JNI:
                if sha(data) != JNI_SHA:
                    raise SystemExit("JNI library: SHA-256 mismatch")
                data = retag(data)
                if sha(data) != PATCHED_SHA:
                    raise SystemExit("JNI library: unexpected result")
            entry = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            entry.external_attr = item.external_attr
            target.writestr(
                entry, data, zipfile.ZIP_STORED if name.endswith("/") else zipfile.ZIP_DEFLATED
            )
    os.replace(part, out)
    print("ONNX Runtime Java 1.28.0 ready, JNI library bound to %s" % NEW.decode())


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    main(os.path.abspath(sys.argv[1]))
