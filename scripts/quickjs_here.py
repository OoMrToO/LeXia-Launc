#!/usr/bin/env python3
"""Makes the providers' own JavaScript engine (the x86_64 one inside LeXia's quickjs AAR) load on a Linux
computer, so LeXiaPluginGuardTest can run it for real. Usage: quickjs_here.py <folder>, then the tests with
LEXIA_QUICKJS=<folder>. Android's libraries stand under other names and versions here: the version table is
switched off in the copy, and the four libraries it asks for are small ones built on this computer's."""
import os
import struct
import subprocess
import sys
import zipfile

AAR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/libs/quickjs-kt-android-1.0.5-nuvio.aar")
STAND_IN = r"""
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
int __android_log_print(int p, const char *t, const char *f, ...) {
  va_list a; va_start(a, f); int r = vfprintf(stderr, f, a); fputc('\n', stderr); va_end(a); return r;
}
char *__strchr_chk(const char *s, int c, size_t n) { return strchr(s, c); }
size_t __strlen_chk(const char *s, size_t n) { return strlen(s); }
"""


def without_versions(lib: bytes) -> bytes:
    b = bytearray(lib)
    table, = struct.unpack_from("<Q", b, 32)
    count, = struct.unpack_from("<H", b, 56)
    for i in range(count):
        at = table + i * 56
        if struct.unpack_from("<I", b, at)[0] != 2:  # PT_DYNAMIC
            continue
        start, = struct.unpack_from("<Q", b, at + 8)
        size, = struct.unpack_from("<Q", b, at + 32)
        for entry in range(start, start + size, 16):
            if struct.unpack_from("<q", b, entry)[0] in (0x6FFFFFF0, 0x6FFFFFFE, 0x6FFFFFFF):
                struct.pack_into("<q", b, entry, 0x6FFFFEF0)  # a tag nobody reads
    return bytes(b)


def main(out: str) -> None:
    os.makedirs(out, exist_ok=True)
    with zipfile.ZipFile(AAR) as z:
        lib = z.read("jni/x86_64/libquickjs.so")
    with open(os.path.join(out, "libquickjs.so"), "wb") as f:
        f.write(without_versions(lib))
    source = os.path.join(out, "stand_in.c")
    with open(source, "w") as f:
        f.write(STAND_IN)
    for name in ("liblog.so", "libc.so", "libm.so", "libdl.so"):
        subprocess.run(["cc", "-shared", "-fPIC", "-Wl,--no-as-needed", f"-Wl,-soname,{name}", "-o",
                        os.path.join(out, name), source, "-lm", "-ldl"], check=True)


if __name__ == "__main__":
    main(sys.argv[1])
