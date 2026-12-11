#!/usr/bin/env python3
"""Check, after a build, that every CMake configure found one ggml in both engines.

app/src/main/cpp/CMakeLists.txt links whisper.cpp against llama.cpp's ggml,
so the two fetched engines must carry the same ggml in everything the build
compiles. Its configure step compares the two unpacked copies and stops on
any difference. Only when they match does it write ggml-pair.txt into the
CMake build folder:

    llama.cpp <commit id>
    whisper.cpp <commit id>
    files <number of ggml files compared>
    set-sha256 <one SHA-256 over them>

This script reads those files after the build, under android/app/.cxx (both
ABIs) and android/native-v82/.cxx, prints each, and fails unless:
  - each module has at least one,
  - every one reads cleanly,
  - every one names the two commits pinned in CMakeLists.txt,
  - all report the same set SHA-256.
CMakeLists.txt deletes an old copy right after project(), so a configure that
stopped later without passing the comparison leaves none. EnginePairTest pins
the comparison's own statements, so it cannot be weakened unnoticed either.

    python3 android/scripts/check_ggml_pair.py
    python3 android/scripts/check_ggml_pair.py --self-test

Run by hand, delete android/app/.cxx and android/native-v82/.cxx before the
build: a build folder left by an earlier configure (other pins, another
kleidiaiSourceDir) keeps its own ggml-pair.txt and fails this check. CI
checkouts are fresh.

Exit status: 0 when every file agrees, 1 otherwise, 2 on a usage error. The
::error:: prefix is a GitHub Actions annotation; by hand it is plain output.
"""

import pathlib
import re
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
CMAKE_FILE = ROOT / "app" / "src" / "main" / "cpp" / "CMakeLists.txt"
MODULES = ("app", "native-v82")
NAME = "ggml-pair.txt"

# The keys CMakeLists.txt writes, in its order. EnginePairTest holds the two
# to each other.
KEYS = ("llama.cpp", "whisper.cpp", "files", "set-sha256")
COMMIT = re.compile(r"[0-9a-f]{40}")
SHA256 = re.compile(r"[0-9a-f]{64}")


def pins(cmake_text):
    """(llama.cpp commit, whisper.cpp commit) from the one set() line of each."""
    found = []
    for name in ("MEETILY_LLAMA_CPP_COMMIT", "MEETILY_WHISPER_CPP_COMMIT"):
        lines = re.findall(rf"^set\({name} ([0-9a-f]{{40}})\)$", cmake_text, re.M)
        if len(lines) != 1:
            raise ValueError(f"expected one set({name} <40 hex digits>) line in CMakeLists.txt")
        found.append(lines[0])
    return tuple(found)


def parse(text):
    """{key: value} of one ggml-pair.txt, or None unless it holds exactly KEYS, well formed."""
    pairs = [line.split(" ") for line in text.splitlines()]
    if [p[0] for p in pairs] != list(KEYS) or any(len(p) != 2 for p in pairs):
        return None
    fields = dict(pairs)
    ok = (COMMIT.fullmatch(fields["llama.cpp"]) and COMMIT.fullmatch(fields["whisper.cpp"])
          and re.fullmatch(r"[1-9][0-9]*", fields["files"])
          and SHA256.fullmatch(fields["set-sha256"]))
    return fields if ok else None


def check(root, pinned, say=print):
    """Reads every ggml-pair.txt under root/<module>/.cxx; True when all agree."""
    ok = True
    digests = set()
    for module in MODULES:
        cxx = pathlib.Path(root) / module / ".cxx"
        found = sorted(cxx.rglob(NAME)) if cxx.is_dir() else []
        if not found:
            say(f"::error::ggml pair: no {NAME} under android/{module}/.cxx: no configure "
                f"there compared the two engines' ggml (or nothing was built).")
            ok = False
        for path in found:
            label = path.parent.relative_to(root).as_posix()
            fields = parse(path.read_text(encoding="utf-8", errors="replace"))
            if fields is None:
                say(f"::error::ggml pair ({label}): {NAME} is not in the form CMakeLists.txt writes.")
                ok = False
                continue
            commits = (fields["llama.cpp"], fields["whisper.cpp"])
            if commits != pinned:
                say(f"::error::ggml pair ({label}): compared llama.cpp {commits[0]} and whisper.cpp "
                    f"{commits[1]}, but CMakeLists.txt pins {pinned[0]} and {pinned[1]} "
                    f"(a build folder from an earlier configure?).")
                ok = False
                continue
            digests.add(fields["set-sha256"])
            say(f"ggml pair ({label}): {fields['files']} files identical, "
                f"set SHA-256 {fields['set-sha256']}")
    if len(digests) > 1:
        say(f"::error::ggml pair: the build folders report {len(digests)} different set SHA-256s: "
            f"the engines' ggml differed between configures.")
        ok = False
    return ok


def self_test():
    """check() against fake build folders. Quiet: its expected failures must
    not show up as error annotations in the CI run."""
    pinned = ("a" * 40, "b" * 40)
    good = f"llama.cpp {'a' * 40}\nwhisper.cpp {'b' * 40}\nfiles 121\nset-sha256 {'c' * 64}\n"
    folders = {
        "app": ["app/.cxx/Release/x/arm64-v8a", "app/.cxx/Release/x/x86_64"],
        "native-v82": ["native-v82/.cxx/Release/y/arm64-v8a"],
    }
    every = folders["app"] + folders["native-v82"]
    last = folders["native-v82"][0]
    cases = [
        ("every folder agrees", {f: good for f in every}, True),
        ("a module without one", {f: good for f in folders["app"]}, False),
        ("a different set SHA-256", {**{f: good for f in every},
                                     last: good.replace("c" * 64, "d" * 64)}, False),
        ("another llama.cpp commit", {**{f: good for f in every},
                                      last: good.replace("a" * 40, "e" * 40)}, False),
        ("a garbled file", {**{f: good for f in every}, last: good.replace("files 121", "files")}, False),
        ("no files compared", {**{f: good for f in every}, last: good.replace("files 121", "files 0")}, False),
        ("a key missing", {**{f: good for f in every},
                           last: good.replace(f"set-sha256 {'c' * 64}\n", "")}, False),
    ]
    ok = True
    for name, files, want in cases:
        with tempfile.TemporaryDirectory() as tmp:
            for folder, text in files.items():
                path = pathlib.Path(tmp) / folder / NAME
                path.parent.mkdir(parents=True)
                path.write_text(text, encoding="utf-8")
            got = check(tmp, pinned, say=lambda _line: None)
        if got != want:
            print(f"::error::check_ggml_pair self-test failed: {name}: expected "
                  f"{'a pass' if want else 'a failure'}")
            ok = False
    try:
        pins("set(MEETILY_LLAMA_CPP_COMMIT 1234)\n")
        print("::error::check_ggml_pair self-test failed: a malformed pin was accepted")
        ok = False
    except ValueError:
        pass
    print("check_ggml_pair self-test: " + ("OK" if ok else "FAILED"))
    return 0 if ok else 1


def main(argv):
    if argv == ["--self-test"]:
        return self_test()
    if argv:
        print("usage: check_ggml_pair.py [--self-test]", file=sys.stderr)
        return 2
    try:
        pinned = pins(CMAKE_FILE.read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        print(f"::error::ggml pair: {e}")
        return 1
    return 0 if check(ROOT, pinned) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
