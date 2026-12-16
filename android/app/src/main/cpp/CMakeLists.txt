cmake_minimum_required(VERSION 3.22)
project(meetily_native C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)

# Remove an old ggml pair check record (see below) before any later step can fail.
set(MEETILY_GGML_PAIR_FILE "${CMAKE_BINARY_DIR}/ggml-pair.txt")
file(REMOVE "${MEETILY_GGML_PAIR_FILE}")

# whisper.cpp and llama.cpp are fetched at configure time (archives pinned by
# commit id), so the repo does not vendor them. Requires network access on the
# build machine (github.com; with KleidiAI on, see below, also its release
# tarball, which ggml MD5-pins). CI supplies KleidiAI from an actions/cache
# copy instead: the workflows check the same MD5 and pass the tree in as
# FETCHCONTENT_SOURCE_DIR_KLEIDIAI (the kleidiaiSourceDir Gradle property).
#
# Both projects bundle ggml, and both guard with `if (NOT TARGET ggml)`.
# llama.cpp is added FIRST so its ggml becomes the shared one and whisper.cpp
# reuses it instead of adding its own. The two pinned commits carry the same
# ggml, 1.2.0, and every configure checks that they do (see the
# FetchContent_Declare comment, and the ggml pair check after
# FetchContent_MakeAvailable).
include(FetchContent)
# Check the server's certificate on every download made from here: the two
# engine archives below and ggml's own KleidiAI fetch. CMake before 3.31 (this
# build pins 3.22.1) does not check unless told to, and FetchContent hands
# this variable to its download step from 3.22 on. A normal variable on
# purpose: a -DCMAKE_TLS_VERIFY=OFF on the command line cannot switch it off.
# On a machine whose certificate store CMake cannot find, the fetch fails;
# point CMAKE_TLS_CAINFO at a CA bundle then, never turn this off.
set(CMAKE_TLS_VERIFY ON)
# MEETILY_TLS_CAINFO in the environment names that CA bundle without a change
# to a build file (the workflows carry it as a commented line). It only picks
# the authorities to trust, checking stays on, and an explicit
# -DCMAKE_TLS_CAINFO=<file> wins over it.
if (NOT CMAKE_TLS_CAINFO AND NOT "$ENV{MEETILY_TLS_CAINFO}" STREQUAL "")
    set(CMAKE_TLS_CAINFO "$ENV{MEETILY_TLS_CAINFO}")
endif()
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
# The unified `llama` binary, the server Web UI, llama-connect (downloads a
# prebuilt binary) and the standalone mtmd library. All already default OFF
# under FetchContent at v1.1.1; pinned here so a future default cannot add a
# target or a download to this build.
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_CONNECT OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD OFF CACHE BOOL "" FORCE)
# No TLS stack. llama-common links vendor/cpp-httplib, which adds HTTPS when
# LLAMA_OPENSSL (default ON at v1.1.1: find_package(OpenSSL)) finds one, or
# fetches and builds BoringSSL / LibreSSL when asked to. Recap never
# downloads anything through llama.cpp, and nothing here may reach the
# network. LLAMA_CURL is gone at v1.1.1 (only a deprecation shim is left),
# so it is no longer set. LLGuidance (a cargo build) and subprocess spawning
# (OFF by default on Android) stay off.
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_BORINGSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_LIBRESSL OFF CACHE BOOL "" FORCE)
set(LLAMA_LLGUIDANCE OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)

# The `llama-common` target, ON deliberately (it defaults to OFF under
# FetchContent, since LLAMA_STANDALONE is OFF).
#
# It carries the Jinja chat-template renderer. The core library's
# llama_chat_apply_template does NOT evaluate Jinja — it substring-matches
# against a hard-coded list in src/llama-chat.cpp and returns -1 for anything
# absent from it, which is every model whose turn format is newer than the
# snapshot. Gemma 4 is one: its markers are <|turn>role / <turn|>, and the
# only Gemma branch there tests for "<start_of_turn>".
#
# Costs roughly a megabyte and pulls in vendor/cpp-httplib (added under the
# same option, built without TLS: see LLAMA_OPENSSL above; nothing here calls
# its download code, and --gc-sections drops what is unreachable). At v1.1.1
# llama.cpp also adds vendor/ unconditionally: header-only interface targets
# (nlohmann, sheredom, stb, miniaudio) plus a static vendor-hash library
# that nothing here links. Worth it: the alternative is transcribing each new
# model's turn format into C by hand, forever.
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)

set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
# whisper.cpp 140136ef also defines a `parakeet` library (its own NeMo port) on
# every configure, with no option to drop it. Nothing here links it, and
# both Gradle modules name only the JNI target in externalNativeBuild
# `targets`, so it is never built.

# llama.cpp is fetched FIRST and provides the shared ggml target;
# whisper.cpp reuses it via its `if (NOT TARGET ggml)` guard (still there at
# the pinned commit; its WHISPER_USE_SYSTEM_GGML and llama.cpp's
# LLAMA_USE_SYSTEM_GGML only find_package an installed ggml, which a
# FetchContent build has none of). Both engines are then linked into ONE
# library over that ggml (see the end of this file). So whisper.cpp runs on
# llama.cpp's ggml, and its own project only ever built and tested it on the
# ggml in its own tree: the two must be the same.
#
# llama.cpp v1.1.1 and whisper.cpp 140136ef (master, the "sync : sync ggml"
# commit of 2026-12-07) both carry ggml 1.2.0, synced from the same ggml
# commit (4b326040 in both projects' scripts/sync-ggml.last), and every ggml
# file this build compiles is byte for byte the same in the two (the public
# headers, ggml/CMakeLists.txt, ggml/cmake/, ggml/src/CMakeLists.txt, the
# files directly in ggml/src/ and all of ggml/src/ggml-cpu/). The check
# after FetchContent_MakeAvailable compares exactly that set on every
# configure and stops on any difference, and in CI
# scripts/check_ggml_pair.py reads the record it leaves in the build
# folders of both modules. The previous pair (llama.cpp v1.0.0, whisper.cpp
# b5907) differed in one line of ggml/src/CMakeLists.txt and would not pass
# that check.
#
# v1.1.1 is the only versioned llama.cpp release with the fix for
# CVE-2026-133710 (a GGUF loader overflow; fixed in b12556, first released
# in v1.1.0) whose ggml whisper.cpp has synced: v1.1.0 carries ggml 1.1.1,
# which no whisper.cpp sync reached. whisper.cpp has no release tag on ggml
# 1.2.0 (its latest, v1.9.6, is on ggml 1.0.0), hence the master commit that
# completed the sync, before any later whisper.cpp change. llama.cpp v1.1.1
# carries the gemma4 and qwen35 architectures. If this pair ever fails, the
# fallback is llama.cpp v1.1.0 + whisper.cpp 8e9c58ea (a commit inside that
# sync whose ggml matches v1.1.0's in the same files; read PLAY_RELEASE.md,
# Native engines, before using it). Never go back to llama.cpp v1.0.0: it
# carries the CVE.
#
# Both are fetched by commit id, never by tag: a tag can be moved to other
# code, a commit id cannot. The ids are the commit the llama.cpp v1.1.1 tag
# named when it was pinned, and whisper.cpp's master commit 140136ef (no tag
# names it). With any bump, change the id and empty the SHA-256 until CI has
# printed the new one, and pick the other engine's commit by its ggml: the
# pair check fails the configure otherwise.
#
# MEETILY_*_SHA256 is the SHA-256 of the archive GitHub serves for that
# commit, as printed by scripts/check_engine_sources.sh (the "Check engine
# source archives" step of build-android.yml). While one is empty, that
# archive is taken by commit id over a certificate-checked connection alone,
# the configure step says so, and release-android.yml refuses to build.
# GitHub builds these archives on request and does not promise that their
# bytes never change: if a recorded digest stops matching, find out why
# before recording a new one.
#
# One set() per line with the value on the same line: the script reads them.
set(MEETILY_LLAMA_CPP_COMMIT 1579b02545274244eb159d204218d8dfab37baf0)
set(MEETILY_LLAMA_CPP_SHA256 "4dbb399c78926173db017bf6305c2293193d6701def327ecb886790ec8016862")
set(MEETILY_WHISPER_CPP_COMMIT 140136efff9100c7888b276182073c138c4e4fde)
set(MEETILY_WHISPER_CPP_SHA256 "2ea93d8872a58e0c0e4564b3f286df7207c2c8983870eaff8645379ce32bd523")

set(MEETILY_LLAMA_CPP_HASH "")
if (NOT "${MEETILY_LLAMA_CPP_SHA256}" STREQUAL "")
    set(MEETILY_LLAMA_CPP_HASH URL_HASH SHA256=${MEETILY_LLAMA_CPP_SHA256})
else()
    message(WARNING "No SHA-256 is recorded for the llama.cpp source archive (MEETILY_LLAMA_CPP_SHA256); fetching it by commit id only.")
endif()
set(MEETILY_WHISPER_CPP_HASH "")
if (NOT "${MEETILY_WHISPER_CPP_SHA256}" STREQUAL "")
    set(MEETILY_WHISPER_CPP_HASH URL_HASH SHA256=${MEETILY_WHISPER_CPP_SHA256})
else()
    message(WARNING "No SHA-256 is recorded for the whisper.cpp source archive (MEETILY_WHISPER_CPP_SHA256); fetching it by commit id only.")
endif()
# TLS_VERIFY repeats CMAKE_TLS_VERIFY for these two downloads, so that they
# do not depend on FetchContent passing the variable on.
FetchContent_Declare(
    llama_cpp
    URL https://github.com/ggml-org/llama.cpp/archive/${MEETILY_LLAMA_CPP_COMMIT}.tar.gz
    ${MEETILY_LLAMA_CPP_HASH}
    TLS_VERIFY ON
)
FetchContent_Declare(
    whisper_cpp
    URL https://github.com/ggml-org/whisper.cpp/archive/${MEETILY_WHISPER_CPP_COMMIT}.tar.gz
    ${MEETILY_WHISPER_CPP_HASH}
    TLS_VERIFY ON
)
# CPU features. ggml picks its kernels at COMPILE time and this build leaves
# GGML_NATIVE off, so by default it targets plain armv8-a: no dotprod, no
# fp16 vector arithmetic, and the dotprod/i8mm repack GEMMs are compiled out.
# The app module keeps that baseline, because minSdk 26 still admits
# Cortex-A53/A73 phones that would die with SIGILL on anything newer.
#
# The ":native-v82" Gradle module builds this same file a second time with
# -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16 and -DMEETILY_LIB_SUFFIX=_v82,
# and NativeEngines.kt loads that library instead on phones whose every
# core reports asimddp/asimdhp/fphp. Runtime-selected ggml variants
# (GGML_BACKEND_DL + GGML_CPU_ALL_VARIANTS) would be neater, but need ggml,
# whisper and llama as shared libraries and the variant MODULE libraries
# packaged into the APK — too much to get right without a device to test on.
set(MEETILY_LIB_SUFFIX "" CACHE STRING "Suffix for the JNI library name")
if (GGML_CPU_ARM_ARCH AND NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "GGML_CPU_ARM_ARCH is an arm64-v8a-only setting (got ${ANDROID_ABI})")
endif()

# Arm KleidiAI micro-kernels, arm64 only: ggml-cpu stops with FATAL_ERROR on
# any other target, and the app module also builds x86_64 (emulators).
#
# Unlike the rest of ggml, these are chosen at RUN time, so they are on in
# both CPU builds (the app's armv8-a baseline and :native-v82, which share
# this file). ggml fetches KleidiAI v1.32.0 (URL and MD5 pinned in
# ggml/src/ggml-cpu/CMakeLists.txt; in CI, a cached copy, guarded below)
# and builds it with KleidiAI's own CMake, which compiles each kernel
# file with that kernel's -march (+dotprod, +i8mm, +sve, +sme...) and
# nothing else with it. ggml's glue
# (ggml-cpu/kleidiai/*.cpp) keeps ggml's flags, reads the CPU's features
# from getauxval(AT_HWCAP/AT_HWCAP2) once, and only calls a kernel whose
# required features are all present. On a Cortex-A53/A73 (no dotprod) no
# kernel qualifies and every matmul stays on ggml's own path, so the
# baseline library cannot SIGILL because of it.
#
# What it takes at v1.1.1 (ggml-cpu/kleidiai/kernels.cpp and kleidiai.cpp,
# both unchanged since v1.0.0):
# weight kernels for Q4_0 and Q8_0 (the Q8_0 ones also serve Q6_K) with
# dotprod, i8mm or SME/SME2, and for Q4_K only with SME2+FP16. Its SVE
# kernels need 256-bit vectors; phone cores have 128-bit SVE2. The
# SME-family kernels are off here (MEETILY_KLEIDIAI_SME below), so the Q4_K
# bulk of the shipped Q4_K_M GGUFs stays where it was on every phone
# (CPU_REPACK on :native-v82, the plain mmap'd CPU buffer on the baseline).
# The opt-in Gemma 4 E2B/E4B QAT GGUFs are Q4_0, so on a phone with dotprod
# their bulk is the one catalogue bulk these kernels do take, packed
# straight from the file's blocks at about the same size and with no
# temporary copy (unmeasured; see ACCELERATION_FINDINGS.md).
#
# On a phone WITHOUT dotprod no KleidiAI kernel qualifies. Since llama.cpp
# v1.1.0, ggml's own CPU_REPACK would take Q4_0 and Q8_0 matmul weights
# there instead, with NEON kernels written for CPUs without dotprod
# (ggml-cpu/repack.cpp, the `!ggml_cpu_has_dotprod()` branches). That test
# is a compile-time one, true for the baseline library on every phone; on a
# phone with dotprod KleidiAI comes first in the list and takes those
# weights as before. On one without, CPU_REPACK would reach beyond the QAT
# bulks: the Q8_0 tensors several of the Q4_K_M files carry, and a tied
# Q8_0 output head (the second copy of token_embd, see below), moving them
# from the mmap'd file into anonymous memory at about the same size, where
# at v1.0.0 nothing took them on such a phone. llama_jni.c turns that off
# there (keep_weights_mapped: use_extra_bufts false for the baseline
# library on a CPU without dotprod), so those phones keep every weight in
# the file mapping as before and do without the new kernels' speed-up.
#
# What it does take from them, on any phone with dotprod (all of
# :native-v82, and baseline-tier phones that have it), is every Q6_K
# matmul weight: the output head (a tied one too: llama.cpp loads a second
# copy of token_embd for the output matmul, and that copy goes here) and
# about half the ffn_down/attn_v tensors. It dequantises Q6_K (and Q8_0)
# and requantises it to int8 with one scale per row. That is lossy, where
# CPU_REPACK on :native-v82 ran exact Q6_K kernels. Memory, read from
# kleidiai.cpp's repack() and get_alloc_size(), not measured:
#   - Steady state: those tensors grow 8/6.5625 = 1.22x, as anonymous
#     memory in a "CPU_KLEIDIAI" buffer, while their file pages are no
#     longer read: about +270 MB for Llama 3.1 8B, up to about 9% of the
#     file across the catalogue (estimated from tensor shapes).
#   - At load: each one is requantised through a temporary int8 buffer of
#     rows x cols bytes, freed before the next, on top of the CPU_KLEIDIAI
#     buffer written so far. The output head is the largest: 128256 x 4096
#     = 501 MiB for Llama 3.1 8B, 262144 x 2560 = 640 MiB for Gemma 3 4B
#     and MedGemma. It comes before llama_init_from_model allocates the KV
#     cache and compute buffers, so it competes with those for room instead
#     of adding to them.
#   - On an SME/SME2 CPU (Arm C1-class flagships, 2025 on), with the
#     SME-family kernels on: every Q6_K/Q8_0 (and Q4_0) weight is packed
#     twice, for the SME kernel and for the NEON i8mm/dotprod one that the
#     threads past the SME thread cap run. That cap is the SMCU count (1 when
#     sysfs does not say), so any multi-threaded run packs both, about 2.44x
#     their Q6_K size; GGML_TOTAL_THREADS only drops the second copy when it
#     is at or below the cap. Q4_K also moves from the evictable mmap into
#     the anonymous buffer. For Llama 3.1 8B the Q6_K copies alone are about
#     +1.8 GB over the file.
# DeviceFit.llmWorkingSetMb (file + 10% + LLM_RUNTIME_MB) is meant to cover
# the first two; the third is far past it. So MEETILY_KLEIDIAI_SME is OFF:
# kleidiai_env.h sets GGML_KLEIDIAI_SME=0 before either engine loads a
# model, and SME phones run the same i8mm/dotprod kernels as other phones.
# Configure with -DMEETILY_KLEIDIAI_SME=ON to measure them on an SME2 phone;
# turn it on for good only with DeviceFit's budget raised to what that
# shows. Neither the precision nor the memory cost has been measured:
# ACCELERATION_FINDINGS.md has the device check (same meeting and model,
# this build against -DGGML_CPU_KLEIDIAI=OFF, peak PSS across load and
# generation). If either is worse, set GGML_CPU_KLEIDIAI OFF in the arm64
# branch below too; with the SME kernels off there is no Q4_K speed-up to
# trade against it.
#
# llama.cpp names the buffer in its "model buffer size" log line, and
# KleidiAI logs its kernel choice once per process ("kleidiai: primary q8
# kernel feature DOTPROD" or "I8MM", "kleidiai: SME disabled", and for q4_k
# "no compatible q4_k kernels found"); engine_log.c forwards those to
# logcat. whisper.cpp offers its weights to the same extra buffer types,
# but the shipped Whisper models are F16, q5_0 and q5_1. KleidiAI has
# nothing for q5_0/q5_1, and runs F16 matmuls only on SME2 (without
# repacking), which MEETILY_KLEIDIAI_SME also keeps off, so transcription
# stays on ggml's own kernels. GGML_LLAMAFILE keeps llama.cpp's default.
option(MEETILY_KLEIDIAI_SME "Let KleidiAI use its SME/SME2 kernels (memory cost above)" OFF)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
else()
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
endif()
# CI passes a pre-fetched KleidiAI tree. It must be the version ggml pins at
# this llama.cpp tag (v1.32.0 at v1.1.1, as at v1.0.0, with the same MD5;
# ggml-cpu/CMakeLists.txt KLEIDIAI_COMMIT_TAG), or the glue and kernels would
# silently mismatch. Update this check with any llama.cpp bump.
if (FETCHCONTENT_SOURCE_DIR_KLEIDIAI AND NOT FETCHCONTENT_SOURCE_DIR_KLEIDIAI MATCHES "kleidiai-v1\\.32\\.0/?$")
    message(FATAL_ERROR "FETCHCONTENT_SOURCE_DIR_KLEIDIAI must be KleidiAI v1.32.0 (ggml's pin at llama.cpp v1.1.1)")
endif()

FetchContent_MakeAvailable(llama_cpp whisper_cpp)

# One ggml for both engines: whisper.cpp must have taken llama.cpp's target
# (see the FetchContent_Declare comment), not added a copy of its own.
get_target_property(MEETILY_GGML_DIR ggml SOURCE_DIR)
string(FIND "${MEETILY_GGML_DIR}/" "${llama_cpp_SOURCE_DIR}/" MEETILY_GGML_AT)
if (NOT MEETILY_GGML_AT EQUAL 0)
    message(FATAL_ERROR "ggml should come from llama.cpp (${llama_cpp_SOURCE_DIR}), not ${MEETILY_GGML_DIR}")
endif()

# One ggml, and the RIGHT one: whisper.cpp is compiled against llama.cpp's
# ggml here (the check above), but its own project builds and tests it only
# on the ggml copy in its own tree. That is safe only while the two copies
# are the same in everything this build compiles, so compare them on every
# configure and stop on any difference: a whisper.cpp pin whose ggml does not
# match llama.cpp's fails here instead of producing a library nobody tested.
#
# The compared set, relative to each tree's ggml/: everything under include/,
# cmake/ and src/ggml-cpu/ (the only backend built here, with KleidiAI's
# glue), plus CMakeLists.txt and the files directly in src/ (ggml.c, gguf.cpp,
# the backend and allocator code). The other backends are never built here.
#
# Only when they match, this writes ggml-pair.txt into the build folder: the
# two commit ids, the number of files and one SHA-256 over the set (of the
# lines `sha256sum` prints for those files from inside ggml/, in sorted
# order). A stale copy is deleted near the top of this file, so a configure
# that stops anywhere after project() leaves none. In CI,
# scripts/check_ggml_pair.py reads every copy after the build and fails
# unless both modules have one and all name the pinned commits and the same
# set SHA-256, and EnginePairTest pins the comparison's statements, so this
# check cannot be lost unnoticed. Keep the file's keys in step with that
# script's KEYS.
function(meetily_ggml_pair_files ggml out)
    file(GLOB_RECURSE deep LIST_DIRECTORIES false RELATIVE "${ggml}"
        "${ggml}/include/*" "${ggml}/cmake/*" "${ggml}/src/ggml-cpu/*")
    file(GLOB shallow LIST_DIRECTORIES false RELATIVE "${ggml}"
        "${ggml}/CMakeLists.txt" "${ggml}/src/*")
    set(files ${deep} ${shallow})
    list(SORT files)
    set(${out} "${files}" PARENT_SCOPE)
endfunction()

set(MEETILY_GGML_A "${llama_cpp_SOURCE_DIR}/ggml")
set(MEETILY_GGML_B "${whisper_cpp_SOURCE_DIR}/ggml")
foreach (MEETILY_GGML_ROOT IN ITEMS "${MEETILY_GGML_A}" "${MEETILY_GGML_B}")
    if (NOT EXISTS "${MEETILY_GGML_ROOT}/include/ggml.h" OR NOT EXISTS "${MEETILY_GGML_ROOT}/src/ggml.c")
        message(FATAL_ERROR "ggml pair check: ${MEETILY_GGML_ROOT} is not a ggml source tree")
    endif()
endforeach()
meetily_ggml_pair_files("${MEETILY_GGML_A}" MEETILY_GGML_A_FILES)
meetily_ggml_pair_files("${MEETILY_GGML_B}" MEETILY_GGML_B_FILES)
# file(GLOB) reads a [ or ] in the tree's path as a pattern, and can then
# list nothing: stop rather than compare nothing and call it identical.
foreach (MEETILY_GGML_NEED IN ITEMS CMakeLists.txt include/ggml.h src/ggml.c)
    if (NOT MEETILY_GGML_NEED IN_LIST MEETILY_GGML_A_FILES OR NOT MEETILY_GGML_NEED IN_LIST MEETILY_GGML_B_FILES)
        message(FATAL_ERROR "ggml pair check: listing the ggml files found no ggml/${MEETILY_GGML_NEED} "
            "(a [...] in the build path?), so the two copies cannot be compared")
    endif()
endforeach()
set(MEETILY_GGML_PROBLEMS "")
set(MEETILY_GGML_MANIFEST "")
foreach (MEETILY_GGML_FILE IN LISTS MEETILY_GGML_A_FILES)
    if (NOT MEETILY_GGML_FILE IN_LIST MEETILY_GGML_B_FILES)
        list(APPEND MEETILY_GGML_PROBLEMS "only in llama.cpp: ggml/${MEETILY_GGML_FILE}")
        continue()
    endif()
    file(SHA256 "${MEETILY_GGML_A}/${MEETILY_GGML_FILE}" MEETILY_GGML_A_SUM)
    file(SHA256 "${MEETILY_GGML_B}/${MEETILY_GGML_FILE}" MEETILY_GGML_B_SUM)
    if (NOT MEETILY_GGML_A_SUM STREQUAL MEETILY_GGML_B_SUM)
        list(APPEND MEETILY_GGML_PROBLEMS "differs: ggml/${MEETILY_GGML_FILE}")
    endif()
    string(APPEND MEETILY_GGML_MANIFEST "${MEETILY_GGML_A_SUM}  ${MEETILY_GGML_FILE}\n")
endforeach()
foreach (MEETILY_GGML_FILE IN LISTS MEETILY_GGML_B_FILES)
    if (NOT MEETILY_GGML_FILE IN_LIST MEETILY_GGML_A_FILES)
        list(APPEND MEETILY_GGML_PROBLEMS "only in whisper.cpp: ggml/${MEETILY_GGML_FILE}")
    endif()
endforeach()
list(LENGTH MEETILY_GGML_A_FILES MEETILY_GGML_COUNT)
if (MEETILY_GGML_PROBLEMS)
    list(JOIN MEETILY_GGML_PROBLEMS "\n  " MEETILY_GGML_PROBLEMS_TEXT)
    message(FATAL_ERROR
        "llama.cpp (${MEETILY_LLAMA_CPP_COMMIT}) and whisper.cpp (${MEETILY_WHISPER_CPP_COMMIT}) "
        "do not carry the same ggml, so whisper.cpp would run on a ggml it was not released with:\n"
        "  ${MEETILY_GGML_PROBLEMS_TEXT}\n"
        "Pin a whisper.cpp commit whose ggml matches llama.cpp's (see the comment above "
        "MEETILY_LLAMA_CPP_COMMIT).")
endif()
string(SHA256 MEETILY_GGML_SET_SHA256 "${MEETILY_GGML_MANIFEST}")
file(WRITE "${MEETILY_GGML_PAIR_FILE}"
    "llama.cpp ${MEETILY_LLAMA_CPP_COMMIT}\n"
    "whisper.cpp ${MEETILY_WHISPER_CPP_COMMIT}\n"
    "files ${MEETILY_GGML_COUNT}\n"
    "set-sha256 ${MEETILY_GGML_SET_SHA256}\n")
message(STATUS "ggml pair check: ${MEETILY_GGML_COUNT} ggml files identical in llama.cpp and whisper.cpp, set SHA-256 ${MEETILY_GGML_SET_SHA256}")

# ONE JNI library per CPU level: libmeetily_native.so here, and
# libmeetily_native_v82.so when :native-v82 builds this file with
# MEETILY_LIB_SUFFIX. Each holds whisper.cpp, llama.cpp, llama-common, the
# one ggml above (with KleidiAI on arm64), the NDK's static libc++ and every
# JNI source, so ggml and libc++ are linked once per level instead of once
# per engine. The fetched targets keep their own compile flags, and ggml's
# CPU flags still come only from GGML_CPU_ARM_ARCH (unset for the app
# module: plain armv8-a), exactly as when the engines were two libraries.
#
# vad_guard.cpp: the speech gate's whisper_vad_* calls, where a C++
# exception from whisper.cpp is caught before it can reach a JNI frame.
# engine_log.c: the log callback both engines hand to the ggml they share.
set(NATIVE_LIB meetily_native${MEETILY_LIB_SUFFIX})
add_library(${NATIVE_LIB} SHARED
    whisper_jni.c vad_guard.cpp llama_jni.c chat_render.cpp engine_log.c)

# 16 KB page-size alignment for Android 15+ devices.
target_link_options(${NATIVE_LIB} PRIVATE "-Wl,-z,max-page-size=16384")

# Export only the JNI entry points (see jni_exports.map); everything else in
# the library becomes local. This file is built twice (here and by
# :native-v82, with MEETILY_LIB_SUFFIX), and both libraries come through
# here.
#
# --no-undefined-version is already on in the NDK toolchain; it is repeated
# so that a future exact name in the map that matches nothing fails the link
# rather than silently exporting nothing. The rest of what the map needs is
# also already set by the NDK r27 toolchain file, for every target including
# the fetched ggml/whisper/llama ones: -ffunction-sections -fdata-sections
# when compiling and --gc-sections when linking release builds. Do not add
# compile flags here; ggml's CPU flags decide which phones can run it.
set(MEETILY_JNI_EXPORTS "${CMAKE_CURRENT_SOURCE_DIR}/jni_exports.map")
target_link_options(${NATIVE_LIB} PRIVATE
    "-Wl,--version-script=${MEETILY_JNI_EXPORTS}"
    "-Wl,--no-undefined-version")
# Without this an edit to the map does not relink the library.
set_property(TARGET ${NATIVE_LIB} APPEND PROPERTY LINK_DEPENDS "${MEETILY_JNI_EXPORTS}")
# Read by kleidiai_env.h (see the KleidiAI notes above).
if (MEETILY_KLEIDIAI_SME)
    target_compile_definitions(${NATIVE_LIB} PRIVATE MEETILY_KLEIDIAI_SME=1)
endif()

# llama-common (not "common") is the target name, still at v1.1.1.
target_link_libraries(${NATIVE_LIB} PRIVATE whisper llama llama-common log)
