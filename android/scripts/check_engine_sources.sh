#!/usr/bin/env bash
# Checks on the two engine sources the native build fetches at CMake
# configure time: llama.cpp and whisper.cpp, by the commit ids pinned in
# app/src/main/cpp/CMakeLists.txt.
#
#   bash android/scripts/check_engine_sources.sh
#     Before a branch build. Downloads both archives, prints the SHA-256 of
#     each, and fails when a digest recorded in CMakeLists.txt differs from
#     the download. CMake checks the same recorded digests itself (URL_HASH)
#     when it fetches the archives; this exists to print a digest that is not
#     recorded yet, and to stop early, with both values in the log, when a
#     recorded one no longer matches. It builds and runs nothing it downloads.
#
#   bash android/scripts/check_engine_sources.sh --recorded
#     Before a release build. Downloads nothing: fails unless a SHA-256 is
#     recorded for both archives, so that CMake holds every archive it
#     fetches for that build against a digest.
#
#   bash android/scripts/check_engine_sources.sh --fetched
#     After the build. Reads the download scripts CMake wrote under the
#     modules' .cxx folders and fails if one of them was written without
#     certificate checking (CMakeLists.txt turns it on; CMake before 3.31
#     leaves it off, and the pinned 3.22.1 can only be observed in a build).
#
# The ::warning:: and ::error:: prefixes are GitHub Actions annotations; run
# by hand they are ordinary output.
set -euo pipefail

DIR="$(cd "$(dirname "$0")/.." && pwd)"
CMAKE_FILE="$DIR/app/src/main/cpp/CMakeLists.txt"

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    shasum -a 256 "$1" | awk '{print $1}'
  fi
}

# pin NAME: the value of the one `set(MEETILY_<NAME> <value>)` line.
pin() {
  local lines
  lines="$(grep -E "^set\(MEETILY_$1 " "$CMAKE_FILE" || true)"
  if [ "$(printf '%s\n' "$lines" | grep -c .)" != 1 ]; then
    echo "ERROR: expected exactly one set(MEETILY_$1 ...) line in $CMAKE_FILE" >&2
    return 1
  fi
  printf '%s\n' "$lines" | sed -E 's/^set\(MEETILY_[A-Z0-9_]+ "?([^")]*)"?\).*$/\1/'
}

# read_pins PIN: sets COMMIT and WANT from MEETILY_<PIN>_COMMIT and
# MEETILY_<PIN>_SHA256, or fails when either is not in the expected form.
read_pins() {
  COMMIT="$(pin "${1}_COMMIT")"
  WANT="$(pin "${1}_SHA256")"
  if ! printf '%s' "$COMMIT" | grep -Eq '^[0-9a-f]{40}$'; then
    echo "ERROR: MEETILY_${1}_COMMIT must be a full 40-character commit id, not '$COMMIT'" >&2
    return 1
  fi
  if [ -n "$WANT" ] && ! printf '%s' "$WANT" | grep -Eq '^[0-9a-f]{64}$'; then
    echo "ERROR: MEETILY_${1}_SHA256 must be empty or 64 lower-case hex characters, not '$WANT'" >&2
    return 1
  fi
}

if [ "${1:-}" = "--fetched" ]; then
  # FetchContent writes download-<name>-populate.cmake for each archive it
  # downloads, once per CMake build folder (two ABIs for :app, one for
  # :native-v82).
  scripts="$(find "$DIR/app/.cxx" "$DIR/native-v82/.cxx" -name 'download-*_cpp-populate.cmake' 2>/dev/null | sort || true)"
  if [ -z "$scripts" ]; then
    echo "::warning::No engine download script found under android/app/.cxx or android/native-v82/.cxx, so this run could not confirm that CMake checked certificates."
    exit 0
  fi
  bad=0
  while IFS= read -r f; do
    if grep -q '^ *set(CMAKE_TLS_VERIFY ON)' "$f"; then
      echo "certificate check on: ${f#"$DIR/"}"
    else
      echo "::error::CMake fetched an engine archive without certificate checking: ${f#"$DIR/"}"
      bad=1
    fi
  done <<< "$scripts"
  exit "$bad"
elif [ "${1:-}" = "--recorded" ]; then
  missing=0
  for engine in llama.cpp:LLAMA_CPP whisper.cpp:WHISPER_CPP; do
    label="${engine%%:*}" name="${engine##*:}"
    read_pins "$name"
    if [ -z "$WANT" ]; then
      echo "::error::No SHA-256 is recorded for the $label source archive (MEETILY_${name}_SHA256 in android/app/src/main/cpp/CMakeLists.txt). A release is built only from archives with a recorded digest. The \"Check engine source archives\" step of a Build Android APK run prints it."
      missing=1
    else
      echo "$label: commit $COMMIT, SHA-256 $WANT recorded"
    fi
  done
  exit "$missing"
elif [ $# -gt 0 ]; then
  echo "usage: $0 [--recorded | --fetched]" >&2
  exit 2
fi

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
STATUS=0

# check LABEL REPO PIN: REPO under github.com/ggml-org, pins MEETILY_<PIN>_*.
check() {
  local label="$1" repo="$2" name="$3" got bytes url
  read_pins "$name"
  url="https://github.com/ggml-org/$repo/archive/$COMMIT.tar.gz"
  echo "Downloading $url"
  curl -fsSL --retry 3 "$url" -o "$TMP/$repo.tar.gz"
  got="$(sha256_of "$TMP/$repo.tar.gz")"
  bytes="$(wc -c < "$TMP/$repo.tar.gz" | tr -d ' ')"
  echo "engine-source $label commit=$COMMIT sha256=$got bytes=$bytes"
  if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    echo "- $label \`$COMMIT\`: SHA-256 \`$got\` ($bytes bytes)" >> "$GITHUB_STEP_SUMMARY"
  fi
  if [ -z "$WANT" ]; then
    echo "::warning::No SHA-256 is recorded for the $label source archive yet, so the build takes it by commit id over a verified connection only. To record it, set MEETILY_${name}_SHA256 to \"$got\" in android/app/src/main/cpp/CMakeLists.txt."
  elif [ "$got" != "$WANT" ]; then
    echo "::error::The $label source archive for commit $COMMIT has SHA-256 $got, but android/app/src/main/cpp/CMakeLists.txt records $WANT. Do not change the recorded value until you know why the archive changed."
    STATUS=1
  else
    echo "$label: matches the recorded SHA-256"
  fi
}

check llama.cpp llama.cpp LLAMA_CPP
check whisper.cpp whisper.cpp WHISPER_CPP
exit "$STATUS"
