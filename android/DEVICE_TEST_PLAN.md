# Recap device test plan: 3.25.0-beta3 (versionCode 122)

Run this on your own phone before every upload. It condenses the several
hundred checks in [PLAY_RELEASE.md](PLAY_RELEASE.md) §11 "Device checks"
into one prioritised pass on **one arm64 phone running Android 15 or 16**,
plus optional extras: an older phone, an Android 17 beta, the Play build
(AAB) and accessibility. What blocks the first submission as a whole is in
[RELEASE_BLOCKERS.md](RELEASE_BLOCKERS.md).

- **Build under test:** 3.25.0-beta3 (versionCode 122): six changes to
  3.25.0-beta2, on that version's engines, libraries and permissions. A
  model download is accepted only if it is the file this version of Recap
  expects; the new files of three speaker models have entries of their
  own; Recap asks about a recording left over after an accuracy check; it
  says when a change to a meeting could not be stored, and tries again;
  the app lock takes the phone's PIN on Android 10 phones whose prompt
  could not ask for it; and a Markdown export says "Recap app". Use the
  v3.25.0-beta3 release APK: the asset `meetily-android.apk` of the
  `v3.25.0-beta3` GitHub prerelease (arm64-v8a only), the only place CI
  publishes it. It was built from commit `660f681` by run 52262219513 on
  2026-12-28: 26,728,724 bytes, SHA-256
  `d6ccc473e87394fa769f8212f6c557e73aaa9b75631dbaf16cf8141afa4d228f` (the
  release's notes give the commit and the SHA-256). It is signed with the
  upload key and reports versionCode 122. The x86_64 APK is only in the
  `meetily-android-apk` workflow artifact of its run. For the engine gates
  use a phone that loads `libmeetily_native_v82.so` (tag
  `meetily_native`), which needs dot product and half-precision
  instructions on every core.
- **Release gates of 3.25.0-beta3:** none of its changes has run on a
  phone. These steps decide whether it ships, and none may be skipped
  before a Play upload. They hold what ordinary users would lose if one of
  its changes were wrong:
  - the update from 3.25.0-beta2: S1.3, S1.4 and S1.6 (installed over it,
    with the leftover-file sweep on that updated phone), then on the same
    phone 7.G1 (models it had finished downloading), 7.G2 (a download it
    had begun) and 7.G3 (a speaker model whose file was replaced, and a
    saved voice);
  - one download of each kind of model, Parakeet v3 among them: 7.G4;
  - the question about a recording left over after an accuracy check:
    7.G5 (**Delete recording**) and 7.G6 (**Keep it**);
  - the unlock: P0-11 on this phone, and extra A on every other Android
    version in reach, first of all Android 10 with a PIN and no
    fingerprint.
- **Release gates of 3.25.0-beta2, still open:** none of its changes has
  run on a phone either, and 3.25.0-beta3 carries them all, so run them on
  its build. They block a Play upload just as much. They are ordinary use
  that a mistake in its fixes would break:
  - the update to it: S1.2c (installing over 3.24.0-beta1), and S1.4 and
    S1.6 on the phone that came that way;
  - backups: P0-9 and P0-10 (made, restored, kept and replaced), 7.F1
    (saved over an older one), W3 (restored on a clean install, with
    every kind of meeting opened) and, if you have one, W4 (your own
    library);
  - imports: P0-11c (from the icon's shortcut), P0-12b (by a share) and
    P1-1b (with **Import a recording**);
  - an export over a file that is there already: 7.F1;
  - a model download that is stopped and goes on: P2-3;
  - with the AI server of S0.4, on a Wi-Fi network with IPv6 if you have
    one: 5.F1 and 5.F4 (sending to it) and 7.F2 (the weekly digest).
    Without a server these three stay open, and the release needs a
    written decision.
- **Release gates of 3.25.0-beta1, still open:** none of its changes has
  run on a phone either, and 3.25.0-beta3 carries them all, so run them on
  its build. They block a Play upload just as much: **section 7**: an
  ordinary recording, the free-space warnings, a phone that fills up and a
  refused start (7.R1 to 7.R4); the screen (7.S1, run with 7.R1, and 7.S2
  on Android 15 or later); on-device AI (7.A1 to 7.A4, on a phone with 6 GB
  of RAM or more); and nudges, unused models and Follow-ups (7.L1 to 7.L4).
  Part of 7.A2 runs on 3.24.0-beta1, the build it compares with, and 7.L1
  on the phone updated from there, before 1.2's clean
  install.
- **Release gates of 3.24.0-beta1, still open:** none of its changes has
  run on a phone either (CI has built them, the engines with the NDK),
  and 3.25.0-beta3 carries them all as well. **Section 6**:
  the engine gates (P0-4, then 6.E2 with one model per architecture,
  6.E4 and 6.E5, on the phone with dot product; both engine digests are
  recorded and confirmed: RELEASE_BLOCKERS.md D), the
  microphone gates (6.M1, 6.M3 and 6.M7) and the large-library gates
  (6.L1, 6.L2, 6.L4, 6.L5 and 6.L9, and 6.L7 where a phone with an app
  heap of 128 MB or less is at hand). The large-library steps restore
  thousands of made-up
  meetings: run them on a test phone or a test profile only, never on a
  phone with real meetings.
- **Release checks of 3.23.0-beta1 still open:** unless they have passed
  on a phone already, P0-12 (a share from another app asks first, and a
  malformed share leaves a recording running); P1-14 (the malformed
  shares on Android 9 to 12, on a second phone, among them the launches
  with autofill extras and with unreadable extras that the review fixes
  refuse; without such a phone, the release needs a written decision);
  and P1-15 (the approved certificate, whose checks 1 to 5 decide
  whether that feature may be described as working). Section 5 holds the
  rest of 3.23.0-beta1's fixes, by area.
- **Not the shipping build:** until the support address and the policy's
  effective date are filled in (RELEASE_BLOCKERS.md A8, A9), the app still
  shows `support@example.com` and "[effective date]". Run section R on the
  build you finally upload.
- **Budget:** about 7 hours and 40 minutes for the core path, best split
  over two or three days, plus model downloads and making and restoring
  the large test library. Items marked **(+)** are extras: skip them first.
  With only two hours, do the gates of 3.25.0-beta3 and those of
  3.25.0-beta2 that lie on the way, in this order: 1.1 with 7.G1 to 7.G3
  and 7.L1, 1.2 to 1.5 of Setup, P0-1 to P0-4, P0-9 to P0-12, P1-1, P1-6b,
  P1-6c, P2-3 and 7.G4 to 7.G6; extra A's gates come on top, on their own
  phones. In a second session of about two hours do the gates of
  3.25.0-beta1 (7.R1 to 7.R4 with 7.S1, 7.S2, 7.A1 to 7.A4, 7.L2 to 7.L4),
  6.M1, 6.M3, 6.M7 and 6.E4, then the rest of 3.25.0-beta2's: 7.F1, 5.F1 to
  5.F4 with 7.F2, and W1 to W3 (in W3 pass over what only a step you left
  out makes, such as M1's attached file). Leave W4 for the very end: W3
  leaves the phone with the test library, which a later session needs. The
  other gates of section 6 need a session of their own (the model downloads
  of 6.E and the test library of 6.L), and so do P1-14 and P1-15. That order
  puts what decides this release first, then the paths where a failure would
  lose data or stop a recording.

| Part | Core | With (+) |
|---|---|---|
| 1. Setup (after the untimed prep in 1.0) | 34 min, plus model downloads in the background | 51 min |
| 2. P0 smoke test | 43 min | 50 min |
| 3. P1 riskiest paths (Batches 2 to 7, the review fixes and two release checks) | 57 min, plus 15 on a second phone (P1-14) | 87 min |
| 4. P2 platform specifics | 12 min | 29 min |
| 5. Security fixes of 3.23.0-beta1, with some of 3.25.0-beta2's | 58 min (46 without the AI server) | about 8 and a half hours more, plus model downloads, two waits of an hour or more (5.C3, 5.C11), a 20-minute one (5.F14) and a two-day one (5.F15) |
| 6. Changes of 3.24.0-beta1 (release gates) | 97 min (6.E 45, 6.L 30, 6.M 22), plus model downloads and the test library's restore | about 6 hours more, plus the other phones 6.E and 6.M name, a 2-hour pause (6.M5) and every catalogue model |
| 7. Changes of 3.25.0 (release gates) | 146 min (7.R 28, 7.S 10, 7.A 38, 7.L 25, 7.F 8, 7.G 37), plus model downloads | about 2 hours 20 minutes more, plus the wait for a four-hour meeting's summary (7.A9) and the other phones 7.A and 7.L name |
| W. Wrap-up: clean-install restore (release gates) | 8 min | 21 min |
| R. Final-build re-smoke (on the build you upload) | 5 min | 5 min |

## How to read a step

- Each step is an action, then **Expect:** what the app must do. Text in
  quotes is what the app shows, checked against `res/values/strings*.xml`
  of 3.25.0-beta3; `…` stands for a variable part (a name, a time, a
  count) or a sentence cut short. Wording that differs from this plan is a
  minor finding, not a failure. Every expectation comes from reading the
  code and its unit tests: nothing here has been watched on a device yet,
  and nothing of the releases from 3.23.0-beta1 to 3.25.0-beta3 has run on
  one.
- **Covers:** names the PLAY_RELEASE.md §11 "Device checks" items the step
  satisfies, as `GROUP n` (the n-th checkbox in that group; the legend is
  at the end), each marked **full** or **partial**. Tick an item in
  PLAY_RELEASE.md only when every step that covers it in full has passed.
  For a partial one, add a dated note beside the item ("3.25.0-beta3, one
  phone, no VLC") instead of ticking it. **PD** points to §11 "Product
  decisions": behaviour that is deliberate, so do not file it as a bug.
- **Stop rule:** any P0 failure blocks the upload. A P1 or P2 failure
  blocks it if it crashes, loses or corrupts meeting data, or shows or
  sends meeting content where the app promises not to (lock screen, media
  controls, a server it did not approve); otherwise triage it. Steps
  marked **(P0)** or **(P1)** outside sections 2 and 3 (in 1.1) count as
  P0 or P1. A failure in sections 5 to 7 or in W follows the P1 rule. A
  step marked **gate** blocks the upload when it fails, wherever it stands.
- **Three habits the app expects:**
  - In Settings, most switches take effect only when you tap **Save
    settings** at the bottom. Pickers and dialogs save at once (the theme,
    "Hide content from screenshots", the choice of **On-device**, text
    size, spoken and summary language, the automatic-summary switch with
    its style and timing, microphone tuning and input device, and model
    picks). The choice of **Private endpoint** waits for **Save settings**
    (3.25.0-beta2). From 3.23.0-beta1, Save can ask a
    question first when an AI address, its key or automatic sending is
    involved, and checks the certificate of an https server at an IP
    address or `localhost`; Back on any of those saves nothing. Switching
    "Require unlock to open" or "Hide content from screenshots" off asks
    for your fingerprint, face or PIN first ("Unlock to turn this off").
  - On a transcript, tapping a **word** seeks playback. To open a line's
    menu ("Who said this?"), tap the line's **speaker or time label** (or
    the space after its text). Long-pressing a line toggles its highlight.
  - A file shared to Recap from another app, or opened with it, asks "Add
    1 file to Recap?" (or "Add N files to Recap?") first (3.23.0-beta1):
    tap **Add**. Recap's own **Import a recording**, its Import audio
    shortcut and its widget's Import do not ask. With app lock on, what you
    pick there waits for the unlock and is then imported (3.25.0-beta2).
- **Play Console demo videos:** the declarations in PLAY_RELEASE.md §5 need
  videos recorded on an Android 15+ phone, and this pass walks every one of
  those paths. Where a step says **Video**, run
  `adb shell screenrecord /sdcard/<name>.mp4` before it (Ctrl-C to stop; at
  most 3 minutes), then `adb pull /sdcard/<name>.mp4`. Use test data only.

## 1. Setup

### 1.0 Before the session (on the computer, not timed)

- [ ] **S0.1 Get the APKs and check the signer.** You need the 3.25.0-beta3
  APK (above) and, for the upgrade in 1.1, two older builds:
  - 3.25.0-beta2, which is only on its release page: `gh release download
    v3.25.0-beta2 --pattern meetily-android.apk --output old.apk`.
    `sha256sum old.apk` must print
    `9999df4be85d80a77eb515f664ae24e5d15aa82130222c7429c0be10ac117812`.
  - 3.24.0-beta1, from the git history: `git fetch origin && git show
    24d037c:android/dist/meetily-android.apk > old324.apk`. `sha256sum
    old324.apk` must print
    `784ac9f7cc59bfbfda57ed78f1278c4ab37516edab975395b4a6e71498723047`.

  `aapt2 dump badging old.apk | head -1` (Android build-tools,
  where `apksigner` is too) shows `versionCode='121'` and
  `versionName='3.25.0-beta2'`; for `old324.apk` it shows `'119'` and
  `'3.24.0-beta1'`. For section 6's comparisons with
  3.23.0-beta1 also `git show a12c5d7:android/dist/meetily-android.apk >
  old323.apk` (the build of `901b335`, versionCode 118). Then check the
  signer of the new APK and of each older one with `apksigner verify
  --print-certs <file> | grep SHA-256`, and compare with the upload
  certificate in PLAY_RELEASE.md §1 (`83:97:D1:…:F0:34`). `apksigner`
  prints the digest as lowercase hex without colons and `keytool -list -v
  -keystore <upload keystore>` as colon-separated uppercase, so compare
  the hex digits only. For the new APK also run `python3
  android/scripts/apk_cert.py meetily-android.apk` and `sha256sum
  meetily-android.apk`.
  **Expect:** `apksigner` prints the same certificate SHA-256 for every
  one of them. It is the check: a file changed after it was signed gives
  `DOES NOT VERIFY` and no digest. `apk_cert.py` prints the same
  fingerprint with colons, followed by `[v2]`, but it only reads the
  certificate and does not check the signature; it refuses a file whose
  certificate can be read in two ways (3.25.0-beta2). `sha256sum` equals
  the "SHA-256:" line of the `v3.25.0-beta3` release notes, which also
  name the commit it was built from. A different certificate means a
  debug-signed APK, such as the `meetily-android-apk-debug-signed` run
  artifact: from 3.23.0-beta1 CI publishes only what its sign job signed
  with the upload key and verified, and a run without the signing secrets
  fails its publish job ("Not publishing: the sign job did not sign this
  build with the upload key…"). Get the published APK, or fix the signing
  secrets first.
  Covers: SEC 9 (partial: the computer half; the install is S1.3 and
  S1.4). The related owner item is §11 "Android developer verification":
  register the upload key's SHA-256.
- [ ] **S0.2 Make the test files.** You need one English recording you may
  use (`SRC`), 25 minutes or more, with two or more voices, and a printed
  page or whiteboard with a few distinctive words on it (for the photo in
  P0-2).

```bash
mkdir -p ~/recap-test/media && cd ~/recap-test/media
SRC=/path/to/english-meeting.m4a
ffmpeg -i "$SRC" -t 1500 -vn -c:a aac -b:a 96k team_sync_long.m4a            # 25 min
ffmpeg -ss 300 -t 240 -i "$SRC" -vn -c:a libmp3lame -b:a 128k short_call.mp3 # 4 min
ffmpeg -ss 600 -t 60 -i "$SRC" -vn -ar 44100 -ac 2 stereo_44k.wav            # 1 min, 44.1 kHz stereo
ffmpeg -f lavfi -i testsrc=size=640x360:rate=25 -ss 900 -t 120 -i "$SRC" \
  -map 0:v -map 1:a -c:v libx264 -pix_fmt yuv420p -c:a aac -shortest talk_video.mp4
ffmpeg -f lavfi -i testsrc=size=640x360:rate=25 -t 5 -c:v libx264 -pix_fmt yuv420p -an silent_video.mp4
printf 'Agenda: budget, supplier quote.\n' > notes.txt
cat > zoom_call.transcript.vtt <<'EOF'
WEBVTT

1
00:00:01.000 --> 00:00:04.000
<v Ana Lopez>Morning everyone, let's start with the budget.

2
00:00:04.500 --> 00:00:09.000
<v Ben Okafor>The café supplier sent the new quote yesterday.

3
00:00:09.500 --> 00:00:13.000
<v Ana Lopez>Ben, can you send it round by Friday?
EOF
cat > share_test.vtt <<'EOF'
WEBVTT

00:00:01.000 --> 00:00:03.000
<v Ana Lopez>This file was shared from the Files app.
EOF
# (+) for 5.A5 and 5.G2
ffmpeg -ss 1200 -t 30 -i "$SRC" -vn -c:a libvorbis format_test.ogg
ffmpeg -ss 1230 -t 30 -i "$SRC" -vn -c:a flac format_test.flac
ffmpeg -ss 1260 -t 30 -i "$SRC" -vn -c:a libopus format_test.webm
cat > md_test.vtt <<'EOF'
WEBVTT

00:00:01.000 --> 00:00:03.000
<v Ana Lopez>![x](https://example.com/p.png)

00:00:03.500 --> 00:00:06.000
<v Ana Lopez>&lt;img src="https://example.com/p.png"&gt;

00:00:06.500 --> 00:00:09.000
<v Ben Okafor>[Open the recording](https://example.com)
EOF
```

The underscores are deliberate: imported meetings must be named with
spaces ("team sync long"), and the VTT must become "zoom call". The
`&lt;` and `&gt;` in `md_test.vtt` are how a caption file writes `<` and
`>`, so that cue reads as an HTML image tag once imported.

- [ ] **S0.3 Prepare the phone.** Android 15 or 16, arm64. Wi-Fi on, mobile
  data available (for S2.2), battery above 50 %, a device screen lock set
  (app lock needs one), Do Not Disturb off, media volume up, screen timeout
  2 minutes or more, USB debugging on and `adb devices` listing the phone.
  Add Recap's **Record meeting** tile to Quick Settings after S2.1 (edit
  the Quick Settings panel). For 3.23.0-beta1 also, where you can: a
  second phone on Android 9 to 12 with USB debugging (P1-14; extra A's
  phone will do), and another phone whose hotspot the test phone can
  join (5.F). For 3.25.0-beta3, an Android 10 phone with a PIN and no
  fingerprint set up (a gate of extra A).
- [ ] **S0.4 Set up an AI server on the computer** (for P1-15, 5.F and 7.F2;
  without one, skip them: the approved-certificate feature then stays
  described as untested, and three gates of 3.25.0-beta2 stay open). The
  computer must be on the same Wi-Fi as the phone; `<IP>` below is its
  address there (for example 192.168.1.50). If you can, use a Wi-Fi
  network with IPv6: Android's details of the network then list, beside
  the address with dots, one with colons that does not begin with `fe80`.
  Without one do the steps all the same, and note it beside 5.F1 and 5.F4.
  The server needs Ollama, `socat` and OpenSSL 1.1.1 or later (on a Mac,
  Homebrew's). These commands were not tried here.

```bash
OLLAMA_HOST=0.0.0.0:11434 ollama serve        # terminal 1: one [GIN] line per request
ollama pull llama3.2:1b                        # once, from another terminal
mkdir -p ~/recap-test/tls && cd ~/recap-test/tls
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 825 \
  -keyout key.pem -out cert.pem -subj "/CN=recap-server" -addext "subjectAltName=IP:<IP>"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 825 \
  -keyout key2.pem -out cert2.pem -subj "/CN=other-server" -addext "subjectAltName=IP:<IP>"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -days 825 \
  -keyout key3.pem -out cert3.pem -subj "/CN=no-address"
openssl x509 -in cert.pem -noout -fingerprint -sha256     # note both fingerprints
openssl x509 -in cert2.pem -noout -fingerprint -sha256
# Terminal 2, "the https front" in P1-15: https on port 8443 in front of
# Ollama; -v prints every request it passes on, headers included. Where a
# check says so, stop it (Ctrl-C) and start it with cert2/key2 or cert3/key3.
socat -v OPENSSL-LISTEN:8443,reuseaddr,fork,cert=cert.pem,key=key.pem,verify=0 TCP:127.0.0.1:11434
```

- [ ] **S0.5 Save the helpers for sections 5 and 7.** `make_reminders.py`
  writes a plain backup holding one meeting whose action items have
  reminders, at times counted from the moment you run it (5.C runs it).
  `make_meetings.py` writes a plain backup of many meetings with one
  reminder each, or one meeting with a very long task (5.C6 to 5.C8 and
  5.I8, (+) only, and 7.L4). `make_long.py` writes one with a very long
  meeting and 60 tagged ones (7.F3, (+) only). The caption files are for
  5.A5 (+) only. All of these were run on a computer while this plan was
  written; no phone has read what they make yet.

```bash
cd ~/recap-test
cat > make_reminders.py <<'EOF'
# A plain Recap backup holding one meeting whose action items have reminders.
# python3 make_reminders.py OUT.zip "TITLE" COUNT FIRST_MINUTES STEP_MINUTES
# The first reminder is FIRST_MINUTES from now (negative: in the past),
# the next ones STEP_MINUTES apart.
import json, sys, time, uuid, zipfile
out, title = sys.argv[1], sys.argv[2]
count, first, step = int(sys.argv[3]), float(sys.argv[4]), float(sys.argv[5])
now = int(time.time() * 1000)
meeting_id = str(uuid.uuid4())
items = [{"task": f"{title} {i + 1}", "done": False,
          "remindAt": now + int((first + i * step) * 60000)} for i in range(count)]
meeting = {"id": meeting_id, "title": title, "createdAtMs": now, "actionItems": items}
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr(f"meetings/{meeting_id}.json", json.dumps(meeting))
EOF
cat > make_meetings.py <<'EOF'
# A plain Recap backup of COUNT meetings, each with one action item whose
# reminder is MINUTES from now (negative: in the past), and a task of
# TASK_KB kilobytes of text (default: a short one).
# python3 make_meetings.py OUT.zip COUNT MINUTES [TASK_KB]
import json, sys, time, uuid, zipfile
out, count, minutes = sys.argv[1], int(sys.argv[2]), float(sys.argv[3])
task_kb = int(sys.argv[4]) if len(sys.argv) > 4 else 0
now = int(time.time() * 1000)
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for i in range(count):
        meeting_id = str(uuid.uuid4())
        task = f"Load test {i + 1}" + (" " + "x" * (task_kb * 1024) if task_kb else "")
        meeting = {"id": meeting_id, "title": f"Load test {i + 1}", "createdAtMs": now,
                   "actionItems": [{"task": task, "done": False,
                                    "remindAt": now + int(minutes * 60000)}]}
        z.writestr(f"meetings/{meeting_id}.json", json.dumps(meeting))
EOF
cat > make_long.py <<'EOF'
# A plain Recap backup of 61 meetings: one with a title of 400 characters,
# 3,000 lines of notes and 350 open action items, and 60 meetings "Tagged 1"
# to "Tagged 60" with a tag each ("tag 01" to "tag 60").
# python3 make_long.py OUT.zip
import json, sys, time, uuid, zipfile
now = int(time.time() * 1000)
long = {"title": ("Long meeting " + "with a very long title " * 20)[:400],
        "notes": "\n".join(f"- [ ] Note line {i + 1} with **bold** words" for i in range(3000)),
        "actionItems": [{"task": f"Long task {i + 1}", "done": False} for i in range(350)]}
tagged = [{"title": f"Tagged {i}", "tags": [f"tag {i:02d}"]} for i in range(1, 61)]
with zipfile.ZipFile(sys.argv[1], "w", zipfile.ZIP_DEFLATED) as z:
    for i, meeting in enumerate([long] + tagged):
        meeting_id = str(uuid.uuid4())
        meeting = {"id": meeting_id, "createdAtMs": now - i * 60000, **meeting}
        z.writestr(f"meetings/{meeting_id}.json", json.dumps(meeting))
EOF
# (+) for 5.A5: 41 small captions, three of about 90,000 lines, one over 4 MB,
# one with a 200-character speaker name, one whose last cue ends at 504 hours;
# (+) for 5.A9: four of about 3.6 MB and one of about 3 MB, with long cue lines
mkdir -p captions && cd captions
python3 - <<'EOF'
def ts(s):
    return f"{s // 3600:02d}:{s // 60 % 60:02d}:{s % 60:02d}.000"
def vtt(name, texts):
    with open(name, "w") as f:
        f.write("WEBVTT\n\n")
        for i, t in enumerate(texts):
            f.write(f"{ts(1 + 2 * i)} --> {ts(2 + 2 * i)}\n{t}\n\n")
for n in range(1, 42):
    vtt(f"small_{n:02d}.vtt", [f"<v Ana Lopez>Small transcript number {n}."])
for n in range(1, 4):
    vtt(f"lines_{n}.vtt", [f"Line {i} of a long transcript." for i in range(30000)])
vtt("over_4mb.vtt", ["Long caption text. " * 7] * 40000)
vtt("long_name.vtt", ["<v " + "Name" * 50 + ">Hello from a speaker with a long name."])
for n in range(1, 5):
    vtt(f"big_{n}.vtt", ["Long caption line. " * 42] * 4400)
vtt("three_mb.vtt", ["Long caption line. " * 42] * 3700)
with open("late_cue.vtt", "w") as f:
    f.write("WEBVTT\n\n00:00:01.000 --> 00:00:04.000\nFirst words.\n\n"
            "503:59:58.000 --> 504:00:00.000\nLast words.\n\n")
EOF
```

- [ ] **S0.6 Make the large test library (for 6.L; about 10 minutes).**
  From the repository root: `python3 android/scripts/make_test_backup.py
  --hours 3000 --captions 20 ~/recap-test/library.zip` writes a plain,
  unencrypted Recap backup of made-up meetings: 3,000 one-hour recorded
  meetings (about 220 KB each, every word timed, eight hours apart going
  back from now) and 20 meetings the size of a caption import at the share
  limits (about 6 MB each), about 800 MB unpacked; `--hours 1000 --captions
  0` makes a quicker one. It uses Python's standard library only and sends
  nothing anywhere. **Restore it only on a test phone or a test profile**
  (a separate Android user with nothing of yours in it), never on a phone
  or profile with real meetings: the only way back is deleting thousands of
  meetings. For 6.L11, 6.L14 and 7.L10 also make caption files at the share
  limits, just under 4 MB and 200,000 lines each, to share one at a time
  later (one share takes at most 200,000 lines in all):

```bash
mkdir -p ~/recap-test/bigcaps && cd ~/recap-test/bigcaps
python3 - <<'EOF'
def ts(s):
    return f"{s // 3600:02d}:{s // 60 % 60:02d}:{s % 60:02d}.000"
for n in range(1, 46):
    with open(f"cap_{n:02d}.vtt", "w") as f:
        f.write("WEBVTT\n\n")
        for i in range(66000):
            f.write(f"{ts(2 * i)} --> {ts(2 * i + 1)}\nCaption line {i:05d} of file {n:02d}.\n\n")
EOF
ls -l | head -3   # each file is 4,092,008 bytes (under the 4 MB limit) and 198,002 lines
```

### 1.1 Upgrade from 3.25.0-beta2 (27 min; release checks)

Sideloaded beta users go from 121 to 122, so check the upgrade on a small
library made with the older builds. It is made on 3.24.0-beta1 and taken
through 3.25.0-beta2, because 7.A2, 7.L1 and 7.A11 compare with the build
before 3.25.0-beta1; S1.2d adds what 7.G1 to 7.G3 need, on 3.25.0-beta2.
S1.3 and S1.4 are release checks that
count as P0, and S1.6 one that counts as P1 (stop rule in "How to read a
step"); they sit here because they need the older builds installed
before 1.2's clean install. Skip this if the phone holds a Recap from
Play (Play re-signs with its own key, so an adb install over it fails by
design), and run it on a phone that can take the older builds instead:
otherwise these release checks stay open.

- [ ] **S1.1 Keep your real library.** If the installed Recap holds
  meetings you want to keep: note its settings (models, engine and
  endpoint, clean-up rule, app lock), since backups leave out settings and
  API keys, and restore anything in Recently deleted you want, since
  backups leave those out too. Note the number of meetings on the home list
  for W4. Then Settings → Data → **Export backup** →
  **Encrypt** (plain zip leaves a readable copy of every meeting in
  Download) → save → passphrase twice → **OK**, and
  `adb pull /sdcard/Download/<file> ~/recap-test/real-library.recapbak`.
  **Expect:** "Backup saved"; the picker suggests
  `recap-backup.recapbak`. This file is your way back in W4.
  Covers: setup.
- [ ] **S1.2a Build a small library on 3.24.0-beta1.** Push the test files
  first (1.3's command). `adb uninstall com.recap.mobile; adb install
  old324.apk`, open it, **Choose later**. Download Whisper Base in Settings
  → Transcription; in Settings → Summaries turn "Use an LLM for summaries"
  on, choose **On-device** → **Manage AI models** → Qwen 2.5 0.5B. Record 1
  minute, let it transcribe, summarise it, and edit one line's text. On
  that meeting add a photo (Photos → **Gallery**) and a file (Files →
  **Attach file** → `notes.txt`), and make a clear-voice copy (player →
  **Clear voice** → **Make copy**). Record a second short meeting and
  delete it, so it sits in Recently deleted. Star the first meeting and
  give it the tag `upgrade`. Settings → Data → **Export backup** →
  **Encrypt** → save it as `old-short.recapbak`, with a 10-character
  passphrase (this build's minimum). For 7.A2, take this build's time now
  (that step says how), then select Qwen 2.5 0.5B again, which S1.4
  expects. Write down the home list as it shows: each row's title, date,
  line count, speakers, "Summary ready", tags and star, and the count line.
  For 7.L1, turn on Settings → Meetings → "Suggest recording at meeting
  start", allow calendar access and **Save settings**.
  **Expect:** nothing new; this is the old build.
- [ ] **S1.2b (+)** With the server of S0.4 running: switch Settings →
  Summaries to **Private endpoint**, address `http://<IP>:11434/v1`,
  model `llama3.2:1b`, **Save settings**, confirm the address and the
  network when Save asks, and summarise the first meeting once with
  another style. For 7.A11, stop the server, ask that meeting a question
  ("Couldn't get an answer: …" appears under it), and start the server
  again. Switch back to **On-device**, rename the first meeting "Weekly
  sync" and summarise it with **Standup (by person)**.
- [ ] **S1.2c (gate) Update to 3.25.0-beta2.** `adb install -r old.apk`,
  open it and wait for the home list.
  **Expect:** `Success`, and the rows of S1.2a, in the same order.
  Covers: RESTORE 1 (partial: the update to 3.25.0-beta2).
- [ ] **S1.2d Models, a voice and a stopped download on 3.25.0-beta2** (5
  min, plus about 950 MB of downloads; 7.G1 to 7.G3 need them). In
  Settings → Transcription turn "Auto-detect speakers (experimental)" on,
  tap **Speaker models…** → "WeSpeaker ResNet34 (English, recommended)",
  then **Save settings**. Open Settings again and add two downloads: "Word
  re-timing (English)" → **Download model**, and **Manage models…** →
  "Parakeet TDT 0.6B v3 (25 languages)". Once the speaker model is there
  (26 MB, the first to finish), save your own voice: Voice profiles →
  **Saved voices…** → **＋ Add a voice…** → your name → **Start voiceprint
  recording**, and read the script aloud until the dialog closes. When all
  three downloads have ended, tap "Small (English, slower)" in **Manage
  models…**, and at about half tap **Cancel download** under its progress
  bar. Last, select Whisper Base there again: Parakeet v3 became the
  selected model when its download ended, and S1.4 expects Base.
  (+) (4 min) For 7.G3 also save a voice that has no speech kept with it:
  turn "Transcribe live" on, **Save settings**, and record someone else
  for a minute; tap a line of theirs → **Name Speaker 1 everywhere…** (the
  number may differ) → a name → **Save voice**. Finish, then turn
  "Transcribe live" off again and save. For W3's (+) export a backup with
  both voices: Settings → Data → **Export backup** → **Encrypt**, as
  `beta2-voices.recapbak`.
  **Expect:** nothing new; this is the old build. For 7.G1 write down the
  sizes that Settings → Data → **Storage and clean-up** shows for "Whisper
  models", "Parakeet and Nemotron models", "Speaker ID models", "On-device
  AI models" and "Word re-timing model".
- [ ] **S1.2e** Long-press up to three of the first meeting's action
  items → **Remind me…**, at 5, 6 and 7 minutes from now.
  (+) Then **Import a recording** → `team_sync_long.m4a`, and run `adb
  shell am force-stop com.recap.mobile` as soon as the import screen reads
  "Transcribing… 0%"; do not open this build again (this leaves a cut-off
  import for S1.4). Go straight on to S1.3.
- [ ] **S1.3 (P0, gate) Install over 3.25.0-beta2.** `adb install -r
  meetily-android.apk`, then
  `adb shell dumpsys package com.recap.mobile | grep -E 'versionName|versionCode|targetSdk'`.
  **Expect:** `Success`, `versionCode=122`, `targetSdk=36`,
  `versionName=3.25.0-beta3`. `INSTALL_FAILED_UPDATE_INCOMPATIBLE` means a
  different signing key: see S0.1.
  Covers: SEC 9 (partial: the install), RESTORE 1 (partial: the install),
  PINS 1 (partial: the install).
- [ ] **S1.4 (P0, gate)** Run `adb logcat -s MainActivity meetily_native
  meetily_llama` in a second terminal. Open Recap and stay on home for a
  few minutes. Look over the first meeting, then record 30 seconds,
  Finish, and summarise the new recording. (+) To check the update path
  without an app start too, wait for the first of S1.2e's reminders
  before opening Recap. Leave that out if you did S1.2e's (+): its
  force-stop also clears the alarms, and Recap sets them again only when
  it is opened.
  **Expect:** no crash and no crash prompt, and no prompt about the
  import cut off in S1.2e. The reminders arrive within a few minutes of
  their times, each once. The home list shows the same rows, in the same
  order, as you wrote down in S1.2a (with the meeting of S1.2d's (+) above
  them, if you recorded it), and the first `library: N meetings,
  R read, 0 too large, T ms` line has R equal to N (the home list's
  cards belong to the installed build, so the first list after an
  update reads every meeting); a later one, after Home and back, has `0
  read`. `meetily_native` logs `loaded libmeetily_native_v82.so` (or
  `libmeetily_native.so` on a phone without dot product), with no
  `UnsatisfiedLinkError` and no `did not load`. The first meeting plays,
  shows its summary, keeps its edited line, star and tag, shows its
  photo, opens its file and plays its clear-voice copy; Recently deleted
  still holds the deleted one. Settings still shows Whisper Base and
  Qwen 2.5 0.5B, downloaded and selected. The new recording gets its
  transcript from Whisper Base, and Qwen 2.5 0.5B, the file 3.24.0-beta1
  downloaded, writes its summary: `local model loaded (…)` and
  `prompt: … jinja=1` (tag `meetily_llama`), with no
  "not the model Recap expects" message. (+) The first reminder arrives
  on time with Recap not yet opened.
  Covers: SEC 9 (full, with S0.1 and S1.3), SEC 10 (partial: reminders
  across the update), SEC 17 (partial: a model an older build
  downloaded), ENGUP 1 (full), BIGLIB 2 (partial: a small library), RESTORE
  1 (full, with S1.2c, S1.3 and S1.6); the prerequisite for every upgrade
  item (PRIV 2, SHERPA 4), no single item.
- [ ] **S1.5** Settings → Data → **Restore** → `old-short.recapbak` → its
  passphrase.
  **Expect:** the passphrase is accepted. "Meetings already on this
  phone" → **Keep this phone's** → "Restored 0 meeting(s)" and "1 meeting
  already on this phone was kept as it is here." Back on home, the
  `MainActivity` line has R equal to N again: a restore always deletes
  the home list's card cache before it starts.
  Covers: SEC 11 (partial: a backup an older build made), BIGLIB 9
  (partial: a small restore that keeps this phone's meetings).
- [ ] **S1.5 (+)** If you did S1.2b: (a) switch Settings → Summaries to
  **Private endpoint** (the address is kept), tap **Save settings**, and
  summarise the first meeting on the same network as in S1.2b. (b) Record
  20 s, rename it "Weekly sync" and tap **Summarize**.
  **Expect:** (a) Save asks nothing and the server writes the summary: the
  address and network confirmed on 3.24.0-beta1 survive the updates. (b)
  "Summary style" has **Standup (by person)** selected: the style
  remembered for a title survives the update. Switch back to **On-device**.
  Covers: SEC 7 (partial: the update).
- [ ] **S1.6 (P1, gate) The leftover-file sweep on this updated phone.** Wait
  until nothing runs (no progress card on home). Settings → Data →
  **Storage and clean-up**: note "Meeting audio" and "Photos and
  attachments"; automatic clean-up is off. In Android's Settings → System
  → Date & time (names vary by phone) turn the automatic date off and set
  the date two days ahead. Run `adb shell am force-stop com.recap.mobile`,
  open Recap, wait a minute, then run `adb logcat -d -s OrphanSweep`. Set
  the date back to automatic.
  **Expect:** the log has `nothing to remove`: what S1.2e's (+) cut off
  went when home first opened in S1.4. It never names a file. (`skipped:
  busy` means something was still running: wait and repeat.)
  The first meeting still plays, with its clear-voice copy, photo and
  file; the 30-second one plays; the meeting in Recently deleted restores
  with its audio. Storage shows the same "Meeting audio" and "Photos and
  attachments" as before. A real file gone here is lost meeting data: a
  blocker (PD: leftover files).
  Covers: SEC 14 (partial: the sweep on an updated phone), RESTORE 1
  (partial: the sweep).
- **Before 1.2**, run 7.G1, 7.G2, 7.G3 and 7.L1 (gates) on this updated
  phone and, if you did S1.2b, 7.A11: S2.1's clean install deletes this
  library, its models and its settings.

### 1.2 Clean install and first run (5 min, then downloads in the background)

Play buyers start from a clean install, so P0 runs on one.

- [ ] **S2.1** `adb uninstall com.recap.mobile && adb install meetily-android.apk`
  (this deletes everything Recap held on the phone, models included).
- [ ] **S2.2a** Open Recap: "Welcome to Recap". Press Back, then rotate the
  phone, tap the home header's sun/moon button, and switch Android's dark
  mode.
  **Expect:** the welcome screen does not reopen. Force-stop
  (`adb shell am force-stop com.recap.mobile`) and reopen: it is back.
  Covers: RF 11 (full).
- [ ] **S2.2b** **Get started**.
  **Expect:** "Set up on-device AI" with "This phone: about … GB of RAM ·
  … free", a Transcription and a Summaries suggestion each with its "… MB
  download", and **Download both**, **Transcription only**, **Choose
  later**. On a 6 GB or larger phone with an English locale the
  suggestions are "Small Q (English, compact)" and "Qwen 2.5 1.5B
  (recommended)" (about 1.3 GB together).
  Covers: SETUP 1 (partial: this phone only).
- [ ] **S2.2c** Turn Wi-Fi off with mobile data on, tap **Download both**.
  **Expect:** "Download over mobile data?" with "You seem to be on mobile
  data or another metered connection. This is about … and may count
  against your data allowance." Cancel it, turn on airplane mode, tap
  **Download both** again: "You're offline. Connect to the internet to
  download, or choose later." Turn airplane mode off and Wi-Fi on.
  Covers: SETUP 3 (full).
- [ ] **S2.3** On Wi-Fi tap **Download both**; allow notifications when
  Android asks (Android 13+).
  **Expect:** "Downloading in the background. Progress is in the
  notification and in Settings.", then the home screen and a "Downloading
  … model" notification, the transcription model first (on Android 16 a
  Live Update with a percentage chip). **Video** (dataSync): record the
  shade during the download.
  Covers: SETUP 6 (partial: no cancel from the notification), LU 8
  (partial: first-run download), PRIV 4 (partial: these two downloads).
- [ ] **S2.4 Gate: wait for both models.** Before any force-stop and before
  P0-1, wait for the notification "2 models downloaded" (or check Settings
  → Transcription and Summaries). ModelDownloadService does not restart
  after its process dies, so a force-stop mid-download leaves it
  unfinished: without the transcription model P0-3 gets no transcript, and
  without the summary model onboarding never switches on "Use an LLM for
  summaries", so P0-4 gets no on-device summary.
  **Expect:** the notification has a line for each model, with a "✓"
  before its name, and Settings → Summaries shows "Use an LLM for
  summaries" on with **On-device** selected. If a download was killed,
  start it again in Settings and switch "Use an LLM for summaries" on by
  hand.
  Covers: PINS 3 (partial: a Whisper and an on-device AI model).
- [ ] **S2.5 (+)** For speaker labels in P1: Settings → Transcription →
  "Auto-detect speakers (experimental)" on → **Speaker models…** →
  "WeSpeaker ResNet34 (English, recommended)" → **Save settings**.
- Do **not** download the word re-timing model: P1-6 tests its download
  offer.

### 1.3 Push the test files (1 min)

- [ ] `adb shell mkdir -p /sdcard/Download/RecapTest && adb push ~/recap-test/media/. /sdcard/Download/RecapTest/`
  **Expect:** the files appear in the Files app under Download → RecapTest.

### 1.4 Keep logcat running (1 min)

```bash
adb logcat -G 16M     # a larger buffer, where the phone allows it
adb logcat -c
# Terminal 1: everything, to attach to a failure report
adb logcat -v threadtime > ~/recap-test/logcat-$(date +%Y%m%d-%H%M).txt
# Terminal 2: what to watch while testing
adb logcat -v time | grep --line-buffered -E 'com\.recap\.mobile|meetily_|SherpaEmbedder|RecapMeetingPlayback|sherpa-onnx|MainActivity|OrphanSweep|FATAL EXCEPTION|AndroidRuntime|DidNotStopInTime'
```

Recap logs only the shape of its work, never transcript or prompt text.
Outside the steps that ask for a crash, any of these is a failure even if
the screen looks fine: `FATAL EXCEPTION` with `Process: com.recap.mobile`,
`ANR in com.recap.mobile`, `ForegroundServiceDidNotStopInTimeException`,
`UnsatisfiedLinkError`, `did not load` (tag `meetily_native`), `speech gate
off` (tag `meetily_vad`).

### 1.5 The test library you will build

| In this plan | Made in | Used by |
|---|---|---|
| **M1**, a 3 to 4 minute live recording | P0-2 | P0, P1-3 Clear voice, P1-4 Remove a passage, P1-12 |
| "talk video" | P1-1a | P1-1 |
| "team sync long" | P1-1b | P1-2 Continue, P1-5 playback, P1-6 Re-time words, P2-2, 7.F1 |
| "stereo 44k" | P1-1b | P1-4d (+), P1-4e (+), 5.F2, 5.I4 (+) |
| "zoom call" (no audio) | P1-1b | P1-1c, W1 |
| "short call" | P0-12b (again in P1-7b) | P1-7, P1-15, P2-1, 5.D6, 5.F, 7.F1 |
| "share test" (no audio) | P0-12a | P0-12a |
| M1's attached file | 5.D5 | 5.D5, W3 |

## 2. P0 smoke test: must pass before any upload (43 min)

S1.3 and S1.4, in 1.1, are P0 steps too.

### P0-1 Cold start (1 min)

- [ ] `adb shell am force-stop com.recap.mobile`, then open Recap from the
  launcher.
  **Expect:** the home screen in a second or two, no crash: "Tap to record —
  meetings stay on this phone" under the orb, **Import a recording**, a
  search bar reading "Search meetings…", and "No meetings yet".
  Covers: NATLIB 8 (partial: cold start only, this phone only).

### P0-2 Record (6 min)

**Video** (microphone, then mediaProcessing in P0-3): record P0-2a to P0-3.

- [ ] **P0-2a** Tap the orb.
  **Expect:** "Before you record" with **I understand** (first recording
  only), then Android's microphone prompt (allow; notifications were
  allowed in S2.3, otherwise Android asks for them next). The recording
  screen's timer runs from 00:00 over a note that begins "Recording
  audio, also while the screen is off." (3.25.0-beta1) and says that the
  full transcript is made when you stop.
  Covers: MARK 1 (partial: start).
- [ ] **P0-2b** Speak, or play `SRC` from a laptop speaker, for 3 to 4
  minutes. The screen may turn off by itself now (3.25.0-beta1); the
  recording goes on. Include about 20 seconds of quiet or distant speech
  (walk two or
  three metres away, or turn the laptop down). Meanwhile tap the star
  ("Highlight this moment") once, tap **Camera** and photograph the printed
  page or whiteboard, and pull down the shade.
  **Expect:** a notification titled with the meeting's name (or "Recap"
  while it has none), with **Pause**, **Mark moment** and **Finish**.
  Android 16: a status-bar chip runs the recording's time and the card
  heads the shade, the lock screen and the always-on display (Live
  Update). Android 15: the ordinary notification.
  Covers: MARK 1 (partial), LU 1 (full, Android 16) or LU 10 (partial,
  Android 15).
- [ ] **P0-2c** Tap **Mark moment** in the shade, twice.
  **Expect:** for about 3 s the line reads "Marked at 0:01:23" (the
  recording's time). The second tap never removes the star.
  Covers: MARK 1 (full, with P0-2a and P0-2b).
- [ ] **P0-2d** Tap Pause on the recording screen and look at the shade,
  then Resume. Press Home, pull down Quick Settings and tap the **Record
  meeting** tile. Then lock the phone for 30 s and unlock.
  **Expect:** while paused there is no Mark moment (Android 16: the chip
  reads "Paused"), and on Android 12 and later the microphone indicator
  goes off within a few seconds and comes back on Resume (3.24.0-beta1:
  Pause turns the microphone off; 6.M has the rest); after Resume the
  time runs again. The tile opens the
  same recording screen, its timer still running (3.22.0-beta1: no second
  screen). After the lock the recording is still running and its time
  kept counting.
  Covers: MARK 3 (partial), LU 2 (partial: Paused), RF 13 (partial: the
  tile; Back is checked in P0-2e), MICOFF 1 (partial: the screen's
  Pause, live transcription off).
- [ ] **P0-2e** Tap **Finish**.
  **Expect:** Android 16: the chip reads "Saving" briefly, then the
  notification goes. The meeting page opens (if "Does this follow on from
  an earlier meeting?" shows, tap **Not now**). The photo is under Photos.
  Press Back: the home screen, with no recording screen left behind.
  Covers: MARK 3 (full, with P0-2d), LU 2 (full, with P0-2d), RF 13 (full,
  with P0-2d).

### P0-3 Transcript after stop (3 min, mostly waiting)

- [ ] **P0-3a** Watch the shade and the home screen, then the meeting's
  Transcript tab.
  **Expect:** a notification "Checking …" (the meeting's name) with
  **Cancel**; on home a card "Importing …" with "Transcribing… N%" or
  "Transcribing · …". On Android 16 this is an ordinary notification, not
  a Live Update (deliberate, PD: the automatic transcript is not a Live
  Update). When it ends: "Import complete — tap to open", and the
  Transcript tab has timed lines, the quiet passage included. The line at
  the star and the line at the Mark moment time are starred. Logcat:
  `loaded libmeetily_native_v82.so` (tag `meetily_native`;
  `libmeetily_native.so` on a phone without dot-product cores),
  `whisper_full: … encoder pass(es)` and `VAD model loaded` (tag
  `meetily_whisper`), and no `speech gate off`.
  Watch for: while the pass runs, the Transcript tab may still say "No
  transcript yet. The audio is saved: choose ⋮ → Check transcript accuracy
  to transcribe it on this phone." Do not start a check by hand. If lines
  appear while it runs, tap one's time label → **Edit text…**: "This
  meeting is still being recorded or transcribed. Lines can be edited once
  that finishes." (3.22.0-beta1). Note whether the lines appear without
  leaving the page. The notification's "Checking" and the card's
  "Importing" wording for the same pass is known and minor.
  Covers: MPROC 1 (full), NATLIB 1 (partial: this phone only), NATLIB 2
  (partial: this phone only), NATLIB 5 (partial: Whisper only, this phone
  only), CONT 14 (partial: marks land on lines), VAD 2 (partial: the
  after-meeting transcript; the live part is P1-10).
### P0-4 Summarise and ask (5 min)

From 3.24.0-beta1 this is one of the engine gates (section 6.E): run it
on the phone with dot-product instructions, on llama.cpp v1.1.1. From
3.25.0-beta1 the load line also names the attention cache's type.

- [ ] **P0-4a** On M1 tap the sparkle (**Summarize**) in the toolbar, or
  **Generate summary**.
  **Expect:** "Summary style" with **Brief** / **Standard** / **Detailed**
  and the styles; tap **General minutes**. Notification "Summarizing “…”",
  then "Summary ready — tap to open". The card shows the summary and a
  checklist under "Action items", a "General minutes" pill and a **+**
  pill, and "Showing: General minutes, written …". Each action item is a
  whole sentence on a row of its own, with the owner in the line under it
  where the meeting names one, and can be ticked off. The text is sane: no
  runaway repetition, no visible think block, no `<|im_end|>`-style
  markers. Logcat (tag `meetily_llama`): `local model loaded (n_ctx=8192,
  …; F16 KV)` for Qwen 2.5 1.5B on a 6 GB or larger phone (4096 and `q8_0
  KV` on a smaller one) and `prompt: … jinja=1`, several times, since a
  prompt is measured before it runs.
  Covers: NATLIB 4 (partial: a 4-minute meeting), CTX 1 (partial: load
  line only), ENG 1 (partial: this one model), SEC 17 (partial: a fresh
  download of one model), AITEXT 1 (full).
- [ ] **P0-4b** Tap **+**.
  **Expect:** the same "Summary style" list with "General minutes ·
  replaces its summary". Tap **Standup (by person)**: two pills, and
  "Showing: Standup (by person), written …". Tap the General minutes pill:
  it shows at once, with no progress, and the action items stay as they
  are.
  Covers: SUMS 1 (full), SUMS 2 (full), SUMS 4 (partial: the marker only).
  Deliberate: each new summary refreshes the one action-item list (PD:
  several summaries).
- [ ] **P0-4c** On M1's Summary tab, under Ask this meeting ("Ask a
  question about this meeting…"), ask what was decided.
  **Expect:** an answer from the on-device model drawn from the meeting,
  saved with the meeting; logcat `prompt: …` (tag `meetily_llama`), and a
  `reusing N cached prompt tokens` line on a follow-up question.
  Covers: ENG 1 (partial: the Ask path), JNI 1 (partial).

### P0-5 Play back (3 min)

**Video** (mediaPlayback): record P0-5b and P0-5c.

- [ ] **P0-5a** On M1 tap **Play** in the player bar. Tap a word in the
  middle of a line. Tap **Back 15 seconds** and **Forward 15 seconds** near
  the start and near the end.
  **Expect:** playback jumps to the tapped word; with "Follow transcript
  during playback" on, the highlighted word moves with the audio; the skips
  clamp at both ends and the highlight jumps with them. The transcript's
  last line ends just above the player bar, with no extra gap.
  Covers: PLAY 14 (full), E2E 4 (partial: no keyboard).
- [ ] **P0-5b** Lock the phone while it plays. Pause from the lock screen,
  then Play, then a 15-second skip.
  **Expect:** the audio carries on when locked. The lock-screen controls
  show "Meeting audio" and "Recap", never the meeting's name or transcript
  text (deliberate, PD: background playback). Play works at the first
  press, and so does the skip. App lock is still off here; with it on,
  Play there does nothing while the lock holds, and the skips work only
  while the audio plays (5.D3).
  Covers: PLAY 1 (partial: Android 15/16), PLAY 5 (full).
- [ ] **P0-5c** Unlock and press Back to the home screen while it plays.
  **Expect:** the audio carries on; the shade's media controls (Android
  13+) have back 15 s and forward 15 s in the previous and next places and
  a **Stop**, and no track arrows. **Stop** ends the audio and the
  notification.
  Covers: PLAY 12 (partial), PLAY 17 (full).

### P0-6 Edit a line (1 min)

- [ ] On M1 tap a line's time label.
  **Expect:** "Who said this?" lists "▶ Play from here", "Someone else…",
  "Edit text…", "Split into two…", "Fix a word everywhere…", (where
  offered) "Re-time words", "Share clip…" and "Remove passage…".
  Tap **Edit text…** → "Edit transcript line" → change one word → **OK**.
  **Expect:** the line shows the change; tapping the words you left alone
  still seeks to them, and the changed word seeks close to its place. Its
  timing stays estimated in this plan (P1-6 re-times lines of "team sync
  long", not M1); W3 checks that the line still offers Re-time words.
  Covers: REPL 5 (full).

### P0-7 Search (2 min)

- [ ] **P0-7a** On home, type a distinctive word said in the middle of M1
  into "Search meetings…".
  **Expect:** M1's row shows a snippet "0:02:10 · …" with the word
  highlighted. Tap the row: the meeting opens on the Transcript tab at
  that line, outlined for about 2.5 s, with the find bar open on your word
  and its count on that line's match (for example "3 of 12").
  Covers: FIND 1 (partial: no 2-hour meeting with chapters).
- [ ] **P0-7b** Tap **Next match** and **Previous match** past both ends,
  then press Back. Then search home for a word that is only in the Standup
  summary (the one not shown), and for a word printed on the photo from
  P0-2b.
  **Expect:** the bar steps through every match, wraps at both ends and the
  count follows; Back closes it and clears the marks. The summary search's
  snippet starts "Other summary · …"; the photo search's starts "Photo text
  · …" (ML Kit read the photo on the phone).
  Covers: FIND 4 (full), SUMS 7 (partial: search), HSEARCH 1 (partial:
  one photo).

### P0-8 Export and share (3 min)

- [ ] **P0-8a** On M1, ⋮ → **Export**.
  **Expect:** "Markdown (.md)", "PDF (.pdf)", "Word document (.docx)",
  "Subtitles (.srt)", "Subtitles (.vtt)", "Action items → calendar/tasks
  file (.ics)" and "Action items → share as text". Export Markdown, PDF,
  Word and .srt into Download/RecapTest through Android's picker:
  "Exported" each time. `adb pull /sdcard/Download/RecapTest/ ~/recap-test/out/`
  and open them: title, the summary shown (only that one), action items,
  notes and the timed transcript with speakers. The .docx opens in Word or
  LibreOffice with no "unreadable content" prompt and no author in its
  properties. The .srt has timed cues of at most two lines. In the
  Markdown file, as in the Word one, the line for M1's photo ends "stored
  in the Recap app." (3.25.0-beta3).
  Covers: EXP 1 (partial: no Word or Google Docs import check), EXP 2
  (partial: text only, no VLC), SUMS 7 (partial: exports), A17 9 (partial:
  no .ics or library export).
- [ ] **P0-8b (+)** Rename M1 to "Встреча команды" (⋮ → Rename) and
  export it as Markdown. Do not record another meeting for this: P0-10
  expects M1 to be the only one. The new name can stay; the plan still
  calls it M1.
  **Expect:** the picker suggests a name with the Cyrillic letters kept,
  not "meeting".
  Covers: RF 12 (partial: the export half).
- [ ] **P0-8c** Tap the toolbar share icon (**Share meeting**) and share to
  a notes or mail app.
  **Expect:** text with the title, the summary shown, the notes and the
  transcript.
  Covers: A17 9 (partial), SUMS 7 (partial: share).

### P0-9 Encrypted backup (2 min, gate)

- [ ] Settings → Data → **Export backup** → "Protect this backup?" →
  **Encrypt**. Android's save picker opens first, suggesting
  `recap-backup.recapbak`: save it in Download. Then type a 9-character
  passphrase twice and tap **OK**; then a 10-character one and a different
  repeat; then the same passphrase twice → **OK**.
  **Expect:** the field's hint reads "Passphrase (at least 10
  characters)". "Use at least 10 characters. A few unrelated words work
  well." on the field (3.23.0-beta1; it was 6; PD: backup passphrase),
  then "Passphrases don't match.", the dialog staying open each time;
  then "Backup saved".
  Covers: RF 4 (partial: no Cancel or rotation; see P0-9 (+)), SEC 11
  (partial: the new minimum), RESTORE 2 (partial: the export), setup for
  P0-10.
- [ ] **P0-9 (+)** Start another encrypted export, rotate the phone while
  the passphrase dialog is up, then press Back.
  **Expect:** after the rotation the passphrase is asked for again; Back
  gives "Backup cancelled." and no empty `.recapbak` is left in Download.
  (7.F1 cancels one over a file that was there before.)
  Covers: RF 4 (full, with the step above).

### P0-10 Delete, undo, Recently deleted and restore (6 min, gate)

- [ ] **P0-10a** On home, long-press M1.
  **Expect:** the header becomes the selection bar ("1 selected", Select
  all, Delete, More actions); a long press no longer opens the options
  sheet (deliberate, PD: long press starts multi-select). Tap More actions
  → **Meeting options** → "Delete meeting?": a dialog "Delete meeting?"
  whose message is the meeting's name in quotes, then "moves to Recently
  deleted with its transcript, summary, notes, photos, attachments and
  audio. You can restore it from there for 30 days; after that it's erased
  for good." → **Delete**. A bar reads "Moved to Recently deleted" with
  **Undo**. Tap **Undo**: "Restored 1 meeting." and M1 is back.
  Covers: TRASH 1 (full).
- [ ] **P0-10b** Long-press M1 again and tap the selection bar's Delete:
  "Delete 1 meeting?" with "It moves to Recently deleted with its
  transcript, summary, notes, photos, attachments and audio. …"
  (3.22.0-beta1: the singular) → **Delete**; let the bar time out. Then
  Settings → Data → **Restore** → the `.recapbak`.
  **Expect:** "Reading backup…" right after the file is picked, then
  "Encrypted backup" with "This backup is passphrase-protected." Enter a
  wrong passphrase: "Restore failed: Wrong passphrase for this backup."
  Restore again with the right one: a dialog "Restored 0 meeting(s)" and
  "1 meeting in the backup is in Recently deleted on this phone and was
  left there. Restore it from Recently deleted to get it back." with
  **Open Recently deleted**. No "Meetings already on this phone" question
  appears: M1, the only meeting so far, is in Recently deleted, not in the
  library.
  Covers: STOR 6 (partial: bulk delete of one), TRASH 10 (full).
- [ ] **P0-10c** Tap **Open Recently deleted**.
  **Expect:** M1 with "Deleted … · erased in 30 days · …", **Restore** and
  **Delete permanently**. Tap **Restore**: the message is "Restored" and
  the meeting's name in quotes. Open M1: the transcript, both summary
  pills, the stars, the photo and the audio are all there and it plays.
  Covers: TRASH 3 (full).
- [ ] **P0-10d** On M1 tap **Edit notes**, add a line, save. Restore the
  same `.recapbak` again.
  **Expect:** after the passphrase, "Meetings already on this phone" with
  "1 meeting in this backup is already on this phone. Keep this phone's
  copy, or replace it with the backup's? …", **Keep this phone's**,
  **Replace** and **Cancel**. Tap **Keep this phone's**: "Restored 0
  meeting(s)" and "1 meeting already on this phone was kept as it is
  here."; M1 still has the new notes line, its audio and its photo
  (3.22.0-beta1: this used to be a silent replace).
  Covers: RF 1 (partial: Keep; Replace is P0-10e).
- [ ] **P0-10e** Restore once more and tap **Replace**.
  **Expect:** "Restored 1 meeting(s)", with nothing about items that were
  skipped. M1 comes back as it was in the backup, without the notes
  line; its audio and photo play and show.
  Covers: RF 1 (full, with P0-10d), RESTORE 2 (full, with P0-9, P0-10b
  and P0-10d).

### P0-11 App lock (5 min)

- [ ] **P0-11a** Settings → Security → "Require unlock to open" on →
  **Save settings**.
  **Expect:** "Settings saved" and Settings closes. (With no device screen
  lock: "Set up a device screen lock (PIN, pattern, or biometric) first.")
- [ ] **P0-11b (gate)** Press Home, wait 35 s, open Recap. On the lock
  screen press Back once (it cancels Android's prompt), then Back again.
  Open Recap again and unlock. Then leave and come back within 30 s.
  **Expect:** "Recap is locked", "Unlock to open your meetings",
  **Unlock** and Android's fingerprint, face or PIN prompt, covering the
  app straight away with no slide-in animation (3.22.0-beta1). The home
  list, M1's title included, may show for a moment before the lock covers
  it: expected, not a failure (PD: app lock and the Recents preview).
  "Hide content from screenshots" (off here) does not change that; what it
  does change, a blank Recents card, is checked in P2-5 (+). The first
  Back closes only the prompt and leaves the lock screen with its Unlock
  button; the second leaves for the launcher. After unlocking, the home
  list, with no second lock screen flashing over it. Within 30 s, no
  lock.
  Covers: RF 10 (partial: from the launcher only; Recents and a
  notification are P1-5c), T36 2 (partial: the lock screen's Back, Android
  16 only), SEC 12 (partial: the ordinary lock), LOCK10 6 (partial: this
  phone).
- [ ] **P0-11c (gate)** Away for more than 30 s, share `short_call.mp3` to
  Recap from the Files app. On Recap's lock screen press Back twice. Open
  Recap from the launcher and unlock. Then share the file again, unlock
  this time, and tap **Cancel** on the question. Last, press Home, wait 35
  s, long-press Recap's icon → **Import audio** and pick `notes.txt`; on
  Recap's lock screen wait a few seconds, then unlock.
  **Expect:** no "Add 1 file to Recap?" question behind the lock; Back
  twice leaves you in the Files app, not on Recap's home screen, and
  reopening Files does not show Recap's lock (3.22.0-beta1). Home has no
  "short call" meeting: a share adds nothing until Recap is unlocked
  (3.23.0-beta1). The second share shows the question only after the
  unlock, and Cancel adds nothing (PD: sharing to Recap). Then
  Android Settings → Apps → Recap → Storage → **Manage space** (names vary
  by phone): Recap's lock first. Press Back twice: you are back on
  Android's storage page for Recap, not on Recap's home screen. Tap
  **Manage space** again and unlock: Recap's "Storage" screen
  ("Measuring storage…", then the totals), not Android's clear-storage
  dialog (deliberate, PD: Manage space). The shortcut opens Android's file
  picker before Recap's lock, which is expected: the picker is Android's
  and shows nothing of Recap's. The lock follows the pick, and only after
  the unlock does Recap look at the file, without a question and once:
  "That file is not audio, video or a WebVTT or SRT transcript."
  (3.25.0-beta2; PD: files picked behind the lock).
  Covers: RF 9 (full), STOR 1 (full), SEC 3 (partial: the app lock),
  IMPORTS 1 (partial: the shortcut). Keep the lock on for P0-12 and P1-5c;
  turn it off at the end of P1.

### P0-12 Sharing from another app asks first (6 min, release gate)

From 3.23.0-beta1 other apps reach Recap's import screen only through a
new entry, the share alias, and nothing is read from them or added before
you tap **Add** (PD: sharing to Recap). If P0-12a or P0-12b fails, stop:
the release does not go out (RELEASE_BLOCKERS.md A18). App lock is still
on: if Recap's lock screen comes first, unlock, and the question follows.

- [ ] **P0-12a** In the Files app, Download → RecapTest, share
  `share_test.vtt` to Recap. Tap **Cancel**. Share it again and tap
  **Add**.
  **Expect:** "Add 1 file to Recap?" with "Another app is sending this
  file to Recap. Tap Cancel if you did not share it yourself.", **Cancel**
  and **Add**, over a screen reading "1 file" and "Nothing is added until
  you tap Add."; no file name is shown. **Add** is greyed out for about
  half a second each time the question appears, then works; **Cancel**
  works at once. Cancel returns you to Files, and
  home has no "share test" meeting. After Add, "share test" opens with
  Ana Lopez's line. If no question appears and the meeting is added at
  once, stop the release: the share alias is not being recognised (tell
  Claude, who has a fallback ready).
  Covers: SEC 1 (full).
- [ ] **P0-12b** Share `short_call.mp3` to Recap and tap **Add**. While it
  is transcribing, run
  `adb shell am start -n com.recap.mobile/com.meetily.mobile.ImportActivity -a android.intent.action.SEND -t text/vtt`,
  then
  `adb shell am start -n com.recap.mobile/com.meetily.mobile.ShareImportActivity -a android.intent.action.SEND -t text/vtt`.
  **Expect:** the first fails in the terminal with a `SecurityException:
  Permission Denial … not exported` error, and nothing opens on the
  phone. The second shows "Recap could not read what was shared. Nothing
  was added." and closes; it does not open the running import's progress
  screen, and "short call" carries on and finishes.
  Covers: SEC 2 (full), IMPORTS 1 (partial: a share).
- [ ] **P0-12c** Start a recording and keep speaking. Run
  `adb shell am start -n com.recap.mobile/com.meetily.mobile.ShareImportActivity -a android.intent.action.SEND -t audio/mpeg --es android.intent.extra.STREAM notafile`,
  speak for another 10 s, then **Finish**.
  **Expect:** "Recap could not read what was shared. Nothing was added.";
  the recording never stops (its timer runs on and its notification
  stays) and saves with the speech from before and after the command.
  P1-14 runs this kind of check on Android 9 to 12, where the platform
  reads a share differently.
  Covers: no single item (the current-Android half of SEC 4; SEC 4 is
  P1-14).

## 3. P1 riskiest paths (57 min core)

Run these in order: the long import transcribes in the background while
you do Clear voice and Remove a passage, and Re-time words waits until no
transcription or summary is running. P1-1b is a gate of 3.25.0-beta2. P1-14
and P1-15 are release checks of 3.23.0-beta1; P1-14 runs on a second phone
whenever suits, and S1.6, in 1.1, is a P1 step too.

### P1-1 Import video, several files and a transcript (6 min, Batch 5)

- [ ] **P1-1a** In the Files app, Download → RecapTest, share
  `talk_video.mp4` to Recap and tap **Add** on "Add 1 file to Recap?".
  **Expect:** "Import recording" with "Extracting the sound from the
  video…", then "Transcribing… N%" (you can leave). The meeting is named
  "talk video". Settings → Data → **Storage and clean-up** → "Largest
  recordings": its audio is a few MB, not the size of the video.
  Covers: IMP 1 (full), IMP 10 (partial), SEC 15 (partial: MP4).
- [ ] **P1-1b (gate)** While "talk video" is still transcribing, Home →
  **Import a recording**.
  **Expect:** Android's picker opens (3.22.0-beta1; it used to open the
  running import's progress screen). Stay in it for more than 30 s, then
  long-press to select `team_sync_long.m4a`, `stereo_44k.wav`,
  `silent_video.mp4`, `zoom_call.transcript.vtt` and `notes.txt`. App lock
  is still on, so Recap's lock comes first: unlock, and press Back right
  after that ("Adding 1 of 5: …" lasts only a moment for small files).
  **Expect:** nothing is added behind the lock; after the unlock the import
  goes on by itself, once (3.25.0-beta2), with no "Add 5 files to Recap?"
  question: Recap's own picker does not ask (3.23.0-beta1). Back keeps you
  there with "Still adding files to the queue. Stay on this screen until it
  is done, or tap Cancel to stop adding the rest." Then an "Import"
  summary: 2 recordings queued and transcribed one after another behind
  "talk video", "1 transcript was imported as a
  meeting without audio.", "Not added, because there is no sound to
  transcribe: silent_video.mp4." and "Not added, because it is not audio,
  video or a WebVTT or SRT transcript: notes.txt." Tap **OK**. Home shows
  "File n of 3 · …" once "talk video" is done: the silent video still
  counts in the batch, so "team sync long" can be file 1 or 2 by the
  picker's order. (No model sheet appears with only an English-only
  model; with a multilingual one, "Transcribe 3 recordings with which
  model?", counting the silent video too.)
  Covers: IMP 5 (partial: no 21-file cap, .srt or PDF), IMP 6 (partial:
  Back, no Cancel), IMP 10 (partial), RF 24 (partial: behind an import,
  not a recording's transcript), SEC 3 (partial: Recap's own picker), SEC
  15 (partial: M4A and WAV, a silent video, two queued behind a running
  import), IMPORTS 1 (full, with P0-11c and P0-12b).
- [ ] **P1-1c** Open "zoom call". In its toolbar open **Find in meeting**
  and type "cafe".
  **Expect:** three lines by Ana Lopez and Ben Okafor at about 0:00:01,
  0:00:04 and 0:00:09. No Audio tab and no player. ⋮ has no "Check
  transcript accuracy…", "Remove audio (keep transcript)", "Share audio…"
  or "Re-time edited lines". A line's menu has no "▶ Play from here",
  "Share clip…" or "Re-time words" ("Remove passage…" is there; without
  audio it removes lines only). Find marks Ben's line and reads "1 of 1"
  ("cafe" finds "café"). Home search for "cafe" finding nothing is
  current behaviour (home search does not fold accents): note it as an
  enhancement at most.
  Covers: IMP 7 (full), RETIME 8 (partial: caption part), FIND 5 (full).

### P1-2 Continue an interrupted transcription (4 min, Batch 5)

- [ ] **P1-2a** When "team sync long" is at about 30 %, open it and tap a
  line's time label → **Edit text…**; tap a line's time label again →
  **Someone else…**, type a name and confirm (the speaker tag); and
  long-press a line. Then tap **Cancel** on its notification. On home
  long-press it → More actions → **Meeting options**.
  **Expect:** while it runs, all three edits are refused with "This
  meeting is still being recorded or transcribed. Lines can be edited once
  that finishes." (3.22.0-beta1). After Cancel the meeting keeps the words so
  far and shows "This transcript is unfinished. Transcription can carry on
  from 7:40." with **Continue transcription** (the same item is in ⋮). The
  options sheet has "Continue transcription" with "From 7:40". Leave the
  selection with Back.
  Covers: CONT 3 (partial), RF 36 (full).
- [ ] **P1-2b** Tap **Continue transcription**.
  **Expect:** if lines run past the point, a "Continue transcription"
  dialog first: "N lines from 7:40 on are transcribed again and replaced as
  the transcription reaches them, including any edits made to them." →
  **Continue transcription**. Then "Continuing the transcript from 7:40 in
  the background." (or "Queued — the transcript will continue from 7:40
  when the current job finishes."), and progress "Continuing from 7:40 ·
  …" ("… matching voices so far" first with speaker detection on). On
  Android 16 it is a Live Update.
  Covers: CONT 3 (full, with P1-2a), LU 7 (partial: Continue).
- [ ] **P1-2c** A few minutes on, `adb shell am force-stop com.recap.mobile`
  and reopen Recap. Rotate, press Home and come back, then tap **Resume**.
  **Expect:** "Resume interrupted work?" with "“team sync long” was still
  being transcribed when Recap closed. Its transcript can carry on from
  …." and **Resume** / **Discard**; it is shown once, not stacked, through
  the rotation and the return. Resume carries on from that point.
  Covers: CONT 2 (partial), START 5 (partial: resume part).
- [ ] **P1-2d** Once it finishes (carry on with P1-3 meanwhile), look at the
  transcript around both carry-on points.
  **Expect:** no repeated and no missing lines; tapping lines just before
  and after each point plays the matching audio.
  Covers: CONT 1 (partial: the seam), CONT 2 (full, with P1-2c).

### P1-3 Clear voice (3 min, Batch 5, on M1)

**Video** (mediaProcessing, Clear voice): record P1-3a.

- [ ] **P1-3a** In M1's player tap **Clear voice**.
  **Expect:** "Make a clear-voice copy?" with "… saves the result beside
  the original recording, which is not changed. Nothing leaves the phone."
  and "The copy takes about … MB." Tap **Make copy**: the player shows
  "Preparing clear voice… N%", and a "Preparing clear voice" notification
  has Stop (a Live Update on Android 16). Rotate, leave the meeting and
  come back: the progress is still shown and it finishes with "Clear voice
  is ready. Tap Clear voice in the player to switch."
  Covers: CV 3 (full), LU 8 (partial: Clear voice), CV 2 (partial: no
  leftover-file check, which needs a debug build), SEC 15 (partial: Clear
  voice on a stored recording).
- [ ] **P1-3b** Play, and tap **Clear voice** on and off while playing (in
  the middle of a word) and while paused. Turn on follow-along and play the
  copy.
  **Expect:** each switch keeps the position, with no audio repeated or
  skipped (3.22.0-beta1: the copy is on the recording's timeline), and the
  chip shows which version is playing. Follow-along on the copy highlights
  each word as it is heard.
  Covers: CV 4 (full), RF 41 (partial: no accuracy check of the copy).
- [ ] **P1-3c (+)** Settings → Data → Storage and clean-up.
  **Expect:** "Meeting audio" includes the copy, and M1 under "Largest
  recordings" counts its copy with it.
  Covers: CV 7 (full).

### P1-4 Remove a passage (4 min, Batch 6, on M1)

**Video** (mediaProcessing, Remove a passage): record P1-4a to P1-4c.

- [ ] **P1-4a** Tap the time label of a line about a minute in → **Remove
  passage…**.
  **Expect:** "Remove a passage" with "From the line", "Starting at the
  word", "To the line" and "Ending after the word", and a status line such
  as "1:10 – 1:25 (15 s). 2 lines go." Choose a span of two or three lines
  and tap **Next**.
- [ ] **P1-4b** Read the confirmation.
  **Expect:** "Remove 1:10 – 1:25?" with "This removes 15 s of the
  meeting:", "• 2 lines of the transcript are deleted", "• the audio,
  which becomes silence. …", "The clear-voice copy is deleted, because it
  holds the passage. You can make it again from the player." (only when
  P1-3 made a copy), "Every summary of this meeting is marked out of date.
  …", "The title, notes, action items, answers under Ask this meeting and
  chapter titles are kept as they are, …" and, last, "This cannot be
  undone." Tap **Remove passage**.
  Covers: PASS 6 (partial), PASS 7 (partial), PASS 8 (full: the
  confirmation).
- [ ] **P1-4c** Let it run, then play across the span.
  **Expect:** "Removing the passage… N%" with **Hide** and **Stop** (a Live
  Update on Android 16), then "Removed 1:10 – 1:25." The span plays as
  silence with soft edges and the meeting keeps its length; tapping a word
  after the span seeks to that word. Both summary pills are out of date
  and the card shows "Transcript changed since this summary was written".
  The Clear voice chip offers to make the copy again: make it now (W3 needs
  a copy). Deliberate: the copy is deleted, not silenced (PD: Remove a
  passage).
  Covers: PASS 1 (full), PASS 6 (full), PASS 7 (full), SUMS 6 (full), LU 8
  (partial: Remove a passage).
- [ ] **P1-4d (+)** When "stereo 44k" has its transcript, remove a passage
  from it.
  **Expect:** the confirmation adds "The whole recording, not only the
  passage, is saved again as compressed audio (AAC), and the original file
  is deleted. A lossless original, such as WAV or FLAC, loses some
  quality." Afterwards it plays in stereo with the silence in place.
  Covers: PASS 9 (full).
- [ ] **P1-4e (+)** On "stereo 44k" (not M1, whose clear-voice copy W1 and
  W3 need), start another removal and run
  `adb shell am force-stop com.recap.mobile` mid-run; reopen.
  **Expect:** the meeting is unchanged or fully changed, never half. If a
  transcription was running, "Resume interrupted work?" appears too:
  **Resume**.
  Covers: PASS 15 (full).

### P1-5 Background playback controls (2 min, Batch 6)

- [ ] **P1-5a** Play "team sync long", press Back to home, then start music
  or a video in another app.
  **Expect:** Recap pauses and does not resume by itself.
  Covers: PLAY 4 (full).
- [ ] **P1-5b** Play a meeting, then start a recording (the orb, or the
  Quick Settings tile). Press Back (Recap goes to the background with the
  recording running), open a meeting with audio from a notification that
  opens one ("Import complete — tap to open" or "Summary ready") and tap
  **Play**. Return through the recording notification, then use the
  recording screen's toolbar **Discard** → "Discard this recording?" →
  **Discard**.
  **Expect:** playback stops the moment the recording starts. **Play**
  during the recording shows "Playback is off while a recording is
  running." and nothing plays. (Back on the recording screen sends the
  whole app to the background, not to the home list.)
  Covers: PLAY 8 (full).
- [ ] **P1-5c** Play, then leave Recap entirely (Home, or Back to the
  launcher), wait more than 30 s and tap the media notification. Then
  pause, and swipe Recap away in Recents. Play again, leave, and swipe it
  away while it plays. Last, away for more than 30 s again, return from
  Recents.
  **Expect:** Recap's lock comes first (app lock is on), then the meeting,
  each time without a slide-in animation. Swiped away while paused, the
  notification goes; while playing, the audio carries on. With "Hide
  content from screenshots" off, the Recents card shows the last screen
  (PD: app lock and the Recents preview).
  Covers: PLAY 12 (full, with P0-5c), PLAY 13 (partial: swipe part), RF
  10 (partial: Recents and a notification; Hide content on is the (+)
  in P2-5).
- [ ] **P1-5d (+)** Call the phone while it plays; with a Bluetooth headset,
  press next and previous. Do it with the phone unlocked and Recap open:
  app lock is on, and while its lock holds the headset can pause and
  stop, and skip only while the audio plays, but not play (5.D3).
  **Expect:** it pauses for the call and resumes after it; next and
  previous skip 15 s.
  Covers: PLAY 3 (full), PLAY 6 (full).

### P1-6 Re-time words (6 min, Batch 7: never run on a device yet)

First let every import and summary finish (no progress card on home).

**Video** (mediaProcessing, Re-time words): record P1-6b to P1-6e.

- [ ] **P1-6b** In "team sync long", **Edit text…** one word of a line,
  then tap that line's time → **Re-time words**.
  **Expect:** "Is this meeting in English?" comes first only if the
  meeting's language was never recorded (with English-only Small Q it is
  recorded as English, so it should not appear; if it does, **It's
  English, re-time**). Then "Download the word re-timing model?" with
  "Re-timing words needs an English pronunciation model: a 49 MB download
  from GitHub (the sherpa-onnx project), 57 MB once unpacked. …" Tap
  **Download**: "Downloading the word re-timing model. Re-time the words
  again once it has finished." Re-timing does not start by itself when it
  lands (deliberate, PD: Re-time words).
  Covers: RETIME 1 (partial: download offer).
- [ ] **P1-6c** When the notification says "English MFA v3.0.0 (95,000
  words) model ready", tap the line → **Re-time words** again.
  **Expect:** a "Re-timing words" dialog shows "Loading the word re-timing
  model…", then "Re-timing words: 0 of 1 line", with **Hide** and
  **Stop**; then "1 line re-timed." Tapping the edited word starts
  playback at it, and the follow highlight is in step with the audio. The
  line's menu no longer offers "Re-time words".
  Covers: RETIME 1 (full, with P1-6b), RETIME 5 (partial: the just
  re-timed line), SEC 15 (partial: Re-time words on a stored
  recording), SEC 17 (partial: the re-timing model's archive), PINS 3
  (partial: the word re-timing model).
- [ ] **P1-6d** ⋮ → **Find & replace…**: a common word said on 20 or more
  lines, with "Whole word only" on → **Replace**.
  **Expect:** before you tap, "Replace makes N changes. Word timings are
  kept, and you can undo it."; after, "Replaced N matches" with **Undo**
  (and maybe "Add “…” to custom vocabulary?": tap **Not now**).
  Covers: REPL 1 (partial: counts and message).
- [ ] **P1-6e** ⋮ → **Re-time edited lines** → "Re-time N lines?" →
  **Re-time** → **Hide**, then press Back to home and lock the phone for a
  moment.
  **Expect:** a "Re-timing words" notification with Stop and no meeting
  name (also on the lock screen); an ordinary notification even on Android
  16 (deliberate, PD: Re-time words). Then "Words re-timed". Reopen the
  meeting: tapping a replaced word seeks to it, and none of those lines
  offers "Re-time words".
  Covers: RETIME 2 (full), RETIME 12 (full).
- [ ] **P1-6f (+)** Replace another common word (20 or more lines, so the
  run lasts long enough), run **Re-time edited lines** again, and during
  the run try ⋮ → **Remove audio (keep transcript)** and deleting the
  meeting from home; then tap **Stop** in the notification.
  **Expect:** both are refused with a message and nothing is removed;
  "Stopped. N lines were re-timed before that; the rest keep their
  timings."
  Covers: RETIME 8 (partial: busy part), RETIME 9 (full).
- [ ] **P1-6g (+)** Start a summary of another meeting during a **Re-time
  edited lines** run; then start a recording and, from a notification
  that opens a meeting, try **Re-time words** on a line.
  **Expect:** the summary waits and starts when the run ends; during the
  recording: "Words can't be re-timed while a recording is running…".
  Discard the recording.
  Covers: RETIME 13 (partial: no pending accuracy check).
- [ ] **P1-6h (+)** Settings → Transcription → "Word re-timing (English)",
  then the Storage screen.
  **Expect:** "English MFA v3.0.0 (95,000 words), downloaded (… MB)." with
  **Delete model**; Storage lists "Word re-timing model"; **Delete unused
  models** does not offer it.
  Covers: RETIME 6 (full).
- [ ] **P1-6i (+)** Batch cancel. It needs an empty import queue, so it
  comes here: earlier, "team sync long" and "stereo 44k" from P1-1b were
  still queued, and Cancel all on the running one's notification stopped
  "team sync long" and removed "stereo 44k", which P1-4d/e need. Wait
  until home shows no progress card, then share `short_call.mp3`,
  `stereo_44k.wav` and `talk_video.mp4` together from Files and tap
  **Add** on "Add 3 files to Recap?" (a new batch of 3). When file 1 runs
  ("File 1 of 3 · …"), tap **Cancel all** in its notification. Share the
  three again (**Add**), open the import progress screen and tap
  **Cancel**.
  **Expect:** after Cancel all: "Import stopped" with "2 more files of
  this batch were not imported. Share or pick them again to import them."
  and nothing more starts. The progress screen's Cancel asks "Stop the
  other files too?" ("File 1 of 3 is being transcribed. The files after
  it have not started yet.") with **Stop all** and **Only this file**; Only
  this file lets file 2 start. Delete the meetings these made, the second
  "stereo 44k" and "talk video" included (or keep them out of W1's count).
  Covers: RF 22 (partial: not while files are being added).

### P1-7 Live Updates (3 min, Batch 6, Android 16 QPR1 or later)

On Android 15 instead: start a recording, lock with hidden content, and
check the ordinary notification and that Mark moment works on the lock
screen (LU 10 full, MARK 2 full); then unlock, tap **Pause** and lock
again: the card reads "Recording paused" and has no Mark moment
(3.25.0-beta2; FILES 4 full).

- [ ] **P1-7a** Set the lock screen to hide sensitive notification content
  (Android Settings → Notifications; the wording varies). Start a
  recording and lock the phone. Unlock, tap **Pause** on the recording
  screen and lock again.
  **Expect:** the lock-screen card reads "Recording in progress" and the
  time, never the meeting's name, and has no Mark moment (deliberate, PD:
  Live Updates lock-screen trade-off). While paused it reads "Recording
  paused" and shows no running time (3.25.0-beta2). Finish the recording
  from the app.
  Covers: LU 3 (full), FILES 4 (full).
- [ ] **P1-7b** Import `short_call.mp3` and lock the phone while it runs.
  **Expect:** a Live Update with a bar and a percentage chip; on the
  hidden lock screen "Transcribing a recording" with only minutes, no file
  name.
  Covers: LU 6 (partial: one file), LU 9 (full).
- [ ] **P1-7c (+)** Turn off Live Updates for Recap (Android Settings →
  Apps → Recap → Notifications; the wording varies) and start a recording.
  **Expect:** an ordinary notification, and the lock screen shows Mark
  moment again. Discard the recording; turn Live Updates back on.
  Covers: LU 4 (full).

### P1-8 Automatic clean-up (2 min, Batches 4 and 6)

This fresh install has nothing old enough, so it checks the rule's set-up
and the daily job; the runs that really remove audio or hold a batch for
review are in extra A.

- [ ] **P1-8a** Settings → Data → "Automatic clean-up" → **Change** →
  **Delete old meetings completely** → "Clean up meetings older than" →
  **30 days**.
  **Expect:** "Checking which meetings this reaches…", then "Turn on
  automatic clean-up?" with "Now: nothing is old enough yet.", then "After
  that, Recap checks once a day and deletes meetings as they pass 30 days.
  … Deleted meetings can be restored from Recently deleted for 30 days;
  after that they're erased for good." and "Never touched: starred
  meetings, …". Tap **Cancel**: the row still reads "Off".
  Covers: STOR 4 (partial: preview and Cancel), TRASH 5 (partial: preview
  text).
- [ ] **P1-8b (+)** **Change** → **Remove old audio, keep transcripts** →
  **30 days** → **Turn on**. Then run
  `adb shell cmd jobscheduler run -f com.recap.mobile 7302` and
  `adb shell dumpsys jobscheduler com.recap.mobile | grep 'JOB #.*/7302'`.
  Then **Change** → **Off**, and the same dumpsys.
  **Expect:** "Automatic clean-up is on." and the row "Remove the audio of
  meetings older than 30 days". The forced run posts nothing (nothing is
  old enough) and does not crash; the job is listed. After Off:
  "Automatic clean-up is off."; job 7302 stays listed while Recently
  deleted holds a meeting (by design), and goes once it is empty.
  Covers: STOR 5 (partial: forced run and Off).

### P1-9 Crash recovery of a recording (3 min; Batch 7 moved it off the main thread)

- [ ] **P1-9a** Start a recording, speak for 30 s, tap Mark moment, wait at
  least 5 s (marks reach disk through a 2.5 s autosave), then run
  `adb shell am crash com.recap.mobile` (where `am crash` is unknown, use
  `adb shell am force-stop com.recap.mobile`, which skips the crash
  prompt).
  **Expect:** the recording notification goes; logcat shows the crash
  (here that is expected).
- [ ] **P1-9b** Open Recap. Tap **Share report…** and read the text, then
  go back.
  **Expect:** "Recap crashed last time" with **Share report…** and **Not
  now**; the prompt says that the report "holds the time, the app and
  Android versions, the phone model and processor type, and the technical
  error, and can include fragments of what the app was working on"
  (3.25.0-beta2). The report names "App: Recap 3.25.0-beta3 (122), build
  …", the last part being the first seven characters of the commit in the
  release's notes, the Android version, the phone, its processor type, the
  time and the stack trace. A toast "Recovered a recording that was
  interrupted". The meeting is in the list and its audio plays up to about
  the moment of the crash.
  Covers: START 5 (full, with P1-2c), EXIT 4 (partial: plain Java crash),
  AITEXT 5 (full).
- [ ] **P1-9c** Watch the shade, then open its Transcript tab. Then
  `adb shell dumpsys activity exit-info com.recap.mobile | head -40`.
  **Expect:** its transcript is queued on its own ("Checking …", then
  lines; 3.22.0-beta1: no manual accuracy check needed), and the Mark
  moment star lands on the line at that moment. exit-info lists the crash.
  Covers: CONT 14 (full, with P0-3a), EXIT 4 (full, with P1-9b), RF 15
  (partial: audio-only, recovered by opening Recap; not the live-recording
  kill nor the tile start after a kill).

### P1-10 (+) Live transcription (4 min, Batches 3 and 5, the review fixes)

- [ ] **P1-10a** Settings → Transcription → "Transcribe live" on → **Save
  settings**. Start a recording and speak from the very first second,
  including a quiet phrase; record for a minute. If the status reads "Loading the
  model…" for more than a few seconds (a large model), tap the star once
  while it does, saying "star here" as you tap. If the first lines then
  appear while you are still speaking and more keep coming in, tap Mark
  moment on the notification just after they appear, saying "mark here".
  **Expect:** words appear under "Live transcript" as you speak, quiet
  speech included, and the opening words are there (3.22.0-beta1: the
  microphone opens before the model has loaded); Finish keeps them. The
  star lands on the line with "star here" (or the one just before it),
  not on the first line, and the toast at the tap read "Will highlight
  the line being spoken now once it's transcribed" (3.22.0-beta1). The
  Mark lands on the line with "mark here" (or the one just before it),
  not on the newest line when you tapped (3.22.0-beta1). Leave
  "Transcribe live" on for P1-10b.
  Covers: NATLIB 3 (partial: this phone only), VAD 2 (full, with P0-3a),
  RF 16 (partial, with P1-10b: no failing model, and no Finish during
  the load with "Keep meeting audio" on), RF 49 (full; only when
  the load lasted long enough to tap).
- [ ] **P1-10b (+)** Turn "Keep meeting audio" off. With the same large
  model, start a recording, say one sentence, and tap Finish while the
  status still reads "Loading the model…".
  **Expect:** "Finishing transcription…" on the screen, where Finish,
  Pause, the star and the camera are disabled, and in the notification,
  which has no buttons, until the model has loaded and then up to 15 s
  more (a minute after Finish at most); then the meeting opens with
  that sentence in its transcript or, if it opens without it, the
  sentence is there when you go back and reopen the meeting a few
  seconds later. Turn "Keep meeting audio" back on, turn "Transcribe
  live" off again, and save.
  Covers: RF 16 (partial, with P1-10a: no failing model, and no Finish
  during the load with "Keep meeting audio" on).

### P1-11 Short recordings and "Keep meeting audio" off (3 min, the review fixes)

- [ ] **P1-11a** Record 5 seconds of speech and Finish.
  **Expect:** it gets a transcript too: the work that reads the recording
  is queued once its file is closed (3.22.0-beta1; a recording this short
  used to get none).
  Covers: RF 14 (full).
- [ ] **P1-11b** Settings → Transcription → "Keep meeting audio" off → **Save
  settings**. Record 30 seconds and Finish; wait for its transcript.
  **Expect:** once the transcript is made, the meeting has no player and
  no Audio tab, and Storage lists no recording for it (deliberate, PD:
  "Keep meeting audio" off; before 3.22.0-beta1 the audio was kept). (+)
  Before you turn it back on, record 10 seconds without a word and import
  `stereo_44k.wav`: both keep their player, as the text under the switch
  says (3.25.0-beta2 names what stays). Delete these two again, not the
  "stereo 44k" imported before, which 5.F2 and 5.I4 need. Then record two
  or three minutes of speech, Finish, and tap **Cancel** on the
  notification once the first lines are there: the recording still plays;
  tap **Continue transcription**, and once that has reached the end the
  recording is gone. Turn "Keep meeting audio" back on and save.
  Covers: RF 20 (partial: the switch not turned back on before a
  transcript waiting for the charger).

### P1-12 AI safety and Report AI output (3 min)

Play's AI-generated content policy relies on Report AI output, and the
Health apps declaration on the fixed clinical notice.

- [ ] **P1-12a** On M1 tap **+** → **Clinical visit note (SOAP)**.
  **Expect:** the summary card starts with "AI-generated draft for review
  by a qualified clinician. … not a medical record, a diagnosis or medical
  advice. …", and the same notice is in **Share meeting**'s text and at the
  top of a Markdown export. Tap the General minutes pill: the card shows
  no clinical notice, but a notice above the action items does (the SOAP
  run wrote them).
  Covers: AISAFE 1 (partial: no legal summary, Copy or PDF), SUMS 8
  (partial: no Follow-ups or exports after the switch).
- [ ] **P1-12b** On that summary tap **Report AI output**.
  **Expect:** "Report AI output" with a reason and an optional comment and
  a box for including the text, off by default, with a line under it that
  names what the email holds without that text; then an email draft in
  your email app that holds just that, addressed to the support address
  (`support@example.com` until A8 is done). Do not send it.
  Covers: no Device checks item (Play's AI-generated content declaration,
  RELEASE_BLOCKERS.md A14).
- [ ] **P1-12c (+)** Disable every email app (Android Settings → Apps →
  … → Disable) and report again.
  **Expect:** "No email app found. The report was copied to the clipboard:
  paste it into a message to …". Re-enable the apps.
  Covers: AISAFE 1 (partial: the clipboard fallback).

### P1-13 Leaving while a recording finishes (3 min, the review fixes)

The work that follows a recording (here the automatic summary) is started
by the recording's own foreground service, which now stays until it has
started that work; and swiping Recap away mid-recording is a Finish, last
words included.

- [ ] **P1-13a** Settings → Transcription → "Transcribe live" on → **Save
  settings**; then "Summarise after the meeting" on, set to When the
  meeting ends (it saves at once). Stay on the charger or above 40 %
  battery. Record about a minute, tap **Finish** and press Home at once.
  **Expect:** a "Summarizing “…”" notification within seconds, not at the
  next app open; the recording notification goes only once that work has
  started (3.22.0-beta1).
  Covers: RF 48 (partial, with P1-13b).
- [ ] **P1-13b** Record again, press Home, and about a minute later, while
  still speaking, swipe Recap away in Recents.
  **Expect:** the recording notification stays, reading "Finishing
  transcription…" with its clock stopped and no Pause or Finish
  (3.22.0-beta1), while the last words are transcribed (about 15 s at
  most), and the summary notification comes only after it. Tap the
  notification as it is about to go: after Recap's lock (still on), the
  recording screen shows the save, or the home list opens; no new
  recording starts. Open the meeting: the sentence you were saying at the
  swipe is in its transcript. Turn "Summarise after the meeting" and
  "Transcribe live" off again (save), and let the summary finish before
  P2.
  Covers: RF 48 (partial: no accuracy check, no look at the lock screen
  while it reads "Finishing transcription…", and no swipe while a tapped
  Finish still reads it).

### P1-14 Malformed shares on Android 9 to 12 (15 min on a second phone, release check)

Android 9 to 12 read what an app puts in a share differently from
current versions, so the check of P0-12c needs one of them too. You need
a phone running Android 9 (repeat on 8.1 if you have one; 10, 11 or 12
will do otherwise, and extra A's phone will do) with this APK and a
transcription model, and a small test app that adds an item of its own
data type, or one of Android's own autofill extras, to what it sends
Recap, or sends extras that cannot be read at all. Nothing in the
repository does this yet: ask Claude for the test app before the pass.
Without such a phone, write the decision to ship without this check
beside SEC 4 in PLAY_RELEASE.md §11 (dated, and who decided) before the
upload (RELEASE_BLOCKERS.md A18). A failure here blocks the release.

- [ ] **P1-14a** On that phone start a Recap recording and keep
  speaking. From the test app, one case at a time, going back to the
  recording between them: (a) open Recap's share entry with no action;
  (b) open it as a view request with a content address, then bring the
  test app back to the front; (c) start Recap's home screen for a result
  and close it from the test app; (d) open the share entry with no
  action and no file but with Android's autofill "restore session"
  extra, once alone and once followed by an item of the test app's own
  type; (e) start the home screen for a result with that same extra,
  then close it from the test app; (f) open the share entry, and then
  the home screen, with extras that cannot be read at all, and press
  Back on the home screen. Then **Finish**.
  **Expect:** the recording survives every case: its timer keeps
  running, its notification stays, and the meeting saves with speech
  from before, between and after the cases. (a), (b), (d) and the share
  entry in (f) show "Recap could not read what was shared. Nothing was
  added."; (c) and (e) only close the home screen; the home screen in
  (f) opens as usual and Back leaves it. At the next start there is no
  "Recap crashed last time", and logcat has no `FATAL EXCEPTION` for
  `com.recap.mobile`. These cases are reasoned from Android's sources and
  have never been run on a phone.
  Covers: SEC 4 (full, with P1-14b).
- [ ] **P1-14b** On the main phone (Android 14 or later), with the same
  test app, start a recording and run case (f) of P1-14a; then
  **Finish**.
  **Expect:** as in P1-14a: the toast for the share entry, the home
  screen as usual, and the recording surviving both.
  Covers: SEC 4 (partial: a current version).

### P1-15 The approved certificate, checks 1 to 5 (15 min, gate for its description)

3.23.0-beta1 lets you approve the certificate of your own https AI server
at an IP address or `localhost`; Recap then sends there only while the
server presents that same certificate (PD: approved certificates). It has
never run on a phone. Until checks 1 to 5 pass, nothing may describe it
as working (RELEASE_BLOCKERS.md A18); if any fails, tell Claude: the
feature's three commits can be reverted. A failure of check 2 or 5, where
something reaches a server Recap promised not to send to, is a blocker.
Needs the computer and certificates of S0.4 (`<IP>` is its address) and
"short call"; without them skip P1-15, and the feature stays described as
untested. If you can, run it again on extra A's phone when that runs
Android 8 to 10. Checks 6 to 18 are 5.F15.

- [ ] **Check 1, approve.** Start the https front with `cert.pem` (S0.4).
  Settings → Summaries → "Use an LLM for summaries" on → **Private
  endpoint** → address `https://<IP>:8443/v1`, model `llama3.2:1b` →
  **Save settings**. Then summarise "short call" with a new style (**+** →
  a style).
  **Expect:** Save waits while it checks (after a moment "Checking the
  server's certificate…"), then "Trust this server's certificate?", whose
  SHA-256 fingerprint matches, pair for pair, the one S0.4 printed for
  `cert.pem`, with **Trust this certificate** and **Not now**. After
  **Trust this certificate**, "Settings saved"; under the address,
  "Certificate approved for https://<IP>:8443. Recap trusts only this
  certificate there." with the fingerprint and **Forget certificate**.
  The server writes the summary: the front's terminal shows the request
  and Ollama's a `POST "/v1/chat/completions"` line.
  Covers: SEC 5 (partial).
- [ ] **Check 2, another server at the same address.** Stop the front
  (Ctrl-C) and start it with `cert2.pem` and `key2.pem` instead, on the
  same port. Summarise "short call" with another style.
  **Expect:** the summary of check 1 stays, and a message at the bottom
  begins "Nothing was sent to <IP>: Recap could not verify the server with
  the certificate you approved. …" (the notification "Summary not updated"
  has the whole sentence). The front's terminal shows a failed handshake at
  most, and no request; Ollama's terminal has no new line.
  Covers: SEC 5 (partial).
- [ ] **Check 3, replacing an approval.** With the `cert2.pem` front still
  running, open Settings and tap **Save settings**. Summarise again. Then
  tap **Forget certificate** → "Forget this certificate?" → **Forget
  certificate**, tap **Save settings**, trust what it shows, and
  summarise once more.
  **Expect:** the first Save asks nothing and returns at once, and the
  summary is still refused as in check 2. Forget removes the approved line
  at once, without Save. The next Save asks "Trust this server's
  certificate?" with `cert2.pem`'s fingerprint; once it is trusted, the
  server writes the summary.
  Covers: SEC 5 (partial).
- [ ] **Check 4, a certificate that does not name the address.** Stop
  the front and start it with `cert3.pem` and `key3.pem`. Tap **Forget
  certificate** (confirm), then **Save settings**. Summarise.
  **Expect:** no approval question; after saving, "Settings saved, but
  Recap cannot use the certificate that https://<IP>:8443 presented. …
  The usual
  reason is that it does not list <IP> as a subject alternative name. …".
  The summary is refused as in check 2, with "Nothing was sent to <IP>:
  Recap could not make a verified https connection. …".
  Covers: SEC 5 (partial).
- [ ] **Check 5, nothing leaks on refusal.** Read the front's terminal
  output from checks 2 and 4 (or a traffic capture on the computer, if
  you ran one).
  **Expect:** handshakes only: no request line (`POST …`), no
  `Authorization:` header and no meeting text; Ollama's terminal has no
  line from those moments.
  Covers: SEC 5 (full, with checks 1 to 4).

When P1-15 is done, stop the front and set Settings → Summaries back to
**On-device**: later steps summarise on the phone.

- [ ] **End of P1.** Settings → Security → "Require unlock to open" off;
  cancel the prompt that appears; switch it off again, unlock, and tap
  **Save settings**. Leave Recap for 40 s and reopen it. Put the
  lock-screen notification setting back.
  **Expect:** as soon as the switch moves off, Android's prompt "Unlock
  to turn this off" (3.23.0-beta1); cancelling puts the switch back
  on. After the unlock and Save, Recap opens with no lock.
  Covers: SEC 12 (partial: switching app lock off).

## 4. P2 platform specifics (12 min core)

### P2-1 Foreground-service types, Android 15 and 16 (3 min)

While each job below runs, run
`adb shell dumpsys activity services com.recap.mobile | grep -E 'ServiceRecord|isForeground|types='`
(the field names vary a little between builds; read the hex type mask).

- [ ] During a recording.
  **Expect:** RecordingService in the foreground, type microphone (`0x80`;
  a device-audio recording adds mediaProjection, `0x20`).
- [ ] During an import or a transcript (import `short_call.mp3` again if
  nothing is running).
  **Expect:** ImportService, type mediaProcessing (`0x2000`).
  Covers: MPROC 1 (full, with P0-3a).
- [ ] During background playback.
  **Expect:** PlaybackService, type mediaPlayback (`0x2`).
  Covers: PLAY 19 (full).
- [ ] **(+)** During Clear voice, Remove a passage and Re-time words.
  **Expect:** ClearVoiceService, PassageService and AlignService, each
  mediaProcessing (`0x2000`); during a model download or a summary,
  ModelDownloadService or SummaryService, dataSync (`0x1`).
  Covers: CV 11 (partial: the type part), PASS 21 (partial), RETIME 15
  (partial).

### P2-2 (+) The daily media-processing limit, Android 15+ (5 min)

- [ ] `adb shell device_config put activity_manager media_processing_fgs_timeout_duration 60000`
  (if it does not stick, run
  `adb shell device_config set_sync_disabled_for_tests until_reboot`
  first). Import `team_sync_long.m4a` again.
  **Expect:** after about a minute it stops with "Import incomplete" and
  "Android stopped this after its daily background time limit. The part
  that finished has been kept — start it again to continue."; the partial
  transcript is kept, with the "This transcript is unfinished" card and
  Continue; no crash and no `ForegroundServiceDidNotStopInTimeException`
  in logcat.
  Covers: MPROC 4 (full).
- [ ] Bring Recap to the foreground (that resets the limit), then on "team
  sync long" ⋮ → **Check transcript accuracy…** → run it.
  **Expect:** after about a minute "Transcript check incomplete" with
  "Android stopped this after its daily background time limit. Your
  transcript is unchanged — run the check again later." (3.22.0-beta1), and
  the transcript is unchanged.
  Covers: RF 25 (partial: no failed check, which needs a debug build;
  see What this plan leaves out).
- [ ] In the foreground again, edit 15 or more lines spread across the
  meeting so the run outlasts a minute, and run **Re-time edited lines**.
  **Expect:** "Re-timing stopped: Android's daily limit for background
  media work was reached. Lines already re-timed keep their new timings.
  Try the rest again later."
  Covers: RETIME 15 (partial: limit part).
- [ ] Reset: `adb shell device_config delete activity_manager media_processing_fgs_timeout_duration`.

### P2-3 Notification permission refused, Android 13+ (3 min)

- [ ] `adb shell pm revoke com.recap.mobile android.permission.POST_NOTIFICATIONS`
  and
  `adb shell pm clear-permission-flags com.recap.mobile android.permission.POST_NOTIFICATIONS user-set user-fixed`,
  then start a recording and answer **Don't allow**; record 20 s and
  Finish.
  **Expect:** Android asks; the recording starts anyway with no
  notification; Finish saves the meeting and its transcript is still
  made. (Where `clear-permission-flags` is missing, turn Recap's
  notifications off in Android Settings → Apps → Recap → Notifications
  instead: there is no prompt then, but the recording must still work the
  same.)
  Covers: no item in §11 (worth adding).
- [ ] **(gate)** Still without notifications: Settings → Transcription →
  **Manage models…** → pick a large model you do not have (Whisper Small,
  say). Tap that model again while it downloads, then tap **Cancel
  download** under its progress bar in Settings. Pick it again, and let it
  finish.
  **Expect:** the second tap shows its progress with no "Queued" toast;
  Cancel reads "Stopping the download…", then the row returns to its old
  state; the new pick goes on from the kept part, so its progress starts
  near where it stopped and not at zero, and once it finishes it
  is the selected model (3.22.0-beta1). The kept part is used only while
  the server still offers the same file (3.25.0-beta2), and the finished
  file must be the one Recap expects (3.25.0-beta3): "Download failed: Not
  the file Recap expects. Update Recap, then try again" would be a
  failure. Switch the selection back to Small Q, delete the new model, and
  run
  `adb shell pm grant com.recap.mobile android.permission.POST_NOTIFICATIONS`.
  Covers: RF 42 (full), RF 44 (full), RF 45 (full), SEC 17 (partial:
  Whisper Small within its size ceiling), AISEND 4 (full), PINS 4 (full).

### P2-4 Exact alarms and reminders (2 min, then a few minutes' wait)

- [ ] Settings → Meetings → **Calendar check…**.
  **Expect** (fresh install, Android 14+): "Exact alarms" "Not allowed",
  with "Without this, Android may deliver a nudge a few minutes late. …"
  and **Allow exact alarms**.
- [ ] On M1 long-press an action item → **Remind me…** → a time 15 minutes
  ahead; lock the phone and carry on with P2-5.
  **Expect:** "Reminder set for …". The reminder arrives within a few
  minutes of its time with "From: …" (3.22.0-beta1 re-arms an inexact
  reminder in steps as its time approaches; it used to be able to land up
  to an hour late); tapping it opens the meeting.
  Covers: OPEN 3 (full), RF 18 (partial: no nudge).
- [ ] **Allow exact alarms** → allow Recap under "Alarms & reminders" →
  back; set another reminder 3 minutes ahead. Then revoke Alarms &
  reminders (Android closes Recap), reopen Recap, and wait.
  **Expect:** after allowing, the row reads "Granted". After the revoke the
  row reads "Not allowed" again, and the reminder still arrives within a
  few minutes of its time.
  Covers: RF 19 (partial: no re-grant).

### P2-5 Edge-to-edge, navigation modes and predictive back (3 min)

- [ ] With 3-button navigation, in light and in dark (the sun/moon "Switch
  theme" on home): the home list, a meeting with audio, Settings down to
  **Save settings**, Recently deleted and Storage.
  **Expect:** nothing important under the status or navigation bar; lists
  scroll under the navigation bar and their last item scrolls clear of it;
  bar icons readable in both themes.
  Covers: E2E 1 (partial: this phone).
- [ ] Open the keyboard in the recording notes ("Type your notes here…")
  and in a meeting's notes (**Edit notes**).
  **Expect:** the field stays above the keyboard; on a meeting with audio
  the player bar sits on the keyboard with no gap.
  Covers: E2E 1 (partial: keyboard), E2E 4 (full, with P0-5a).
- [ ] Settings → Transcription → **Manage models…**; drag the sheet to full
  height.
  **Expect:** its background runs under the navigation bar with readable
  icons, and its top clears the status bar.
  Covers: E2E 2 (partial: one sheet).
- [ ] With gesture navigation on Android 16, start a recording and swipe
  back from the recording screen.
  **Expect:** no system back-to-home preview animation (the screen handles
  Back itself); Recap goes to the background and the recording carries
  on. Finish it.
  Covers: T36 2 (partial: Android 16 only; tick it only there).
- [ ] **(+)** Turn on "Hide content from screenshots" and app lock, leave
  Recap for more than 30 s, and look at its Recents card, then return
  from it. Leave for more than 30 s again and return from a notification
  (play a meeting and tap the media notification, as in P1-5c), and once
  more from the launcher icon. Then record the screen, as for a **Video**,
  while you open three dialogs: the passphrase of an encrypted export
  (Settings → Data → **Export backup** → **Encrypt**, then save in the
  picker), which you cancel; the question Save asks about an AI address
  (tap **Private endpoint**, type `http://192.168.1.50:11434/v1` as the
  address, tap **Save settings**), where you press Back and leave
  Settings, which saves nothing; and **Remove passage…** on a line of M1
  (P1-4a), where you open the list under "From the line" and then cancel.
  **Expect:** the Recents card is blank, and so is the picture Android
  shows while Recap reopens; then the lock screen, with no slide-in
  animation, each way in. Recap's last screen may still show for a moment
  before the lock covers it: Hide content keeps it out of screenshots and
  previews, not off the screen (PD: app lock and the Recents preview).
  In the recording Recap, the three dialogs and the open list are black
  (3.25.0-beta2; a screenshot could not tell, since Android refuses it as a
  whole while any hidden window is up). Turn both off again: each asks
  "Unlock to turn this off" first (3.23.0-beta1). Cancel that prompt for
  Hide content once: the switch goes back on and a screenshot still comes
  out black; then unlock, and a screenshot of Settings works at once.
  Covers: RF 10 (full, with P0-11b and P1-5c), SEC 12 (partial: Hide
  content off), FILES 5 (full).

### P2-6 (+) Large screen, approximated on the phone (Android 16 only, 3 min)

- [ ] `adb shell wm size` gives the width W in pixels; set
  `adb shell wm density D` with D at most W × 160 / 600 (280 for 1080 px).
  Rotate during a recording, right after tapping **Finish**, and during
  "Adding 2 of 5" of a five-file import. Then `adb shell wm density reset`.
  **Expect:** on Android 16 the portrait-only recording and import screens
  now rotate (Android 16 ignores `screenOrientation` at 600dp and wider for
  apps targeting 36; on Android 15 they stay portrait, as expected); one
  session, no second recording, nothing lost, the import keeps adding.
  Covers: T36 1 (partial: a real tablet or unfolded foldable is the real
  check), IMP 6 (partial: rotation).

### P2-7 (+) Device audio, Android 15 QPR1+ or 16 (3 min)

**Video** (mediaProjection): record this step.

- [ ] Long-press the orb → "Record from" → **Device audio — webinars &
  videos**.
  **Expect:** "Keep the screen unlocked" with "Don't show this again",
  **Continue** and **Use microphone**, before Android's screen-capture
  consent. Continue, consent, and play a video.
  Covers: DEVAUD 1 (full).
- [ ] Lock the phone for 10 s and unlock.
  **Expect:** the notification reads "Device audio stopped — tap Finish
  to save" with no Pause, no Mark moment and a frozen time; the recording
  screen reads "Device audio stopped — the screen locked or sharing
  ended. Tap Finish to keep what was recorded.", with a longer account in
  place of the note under the clock; the home screen's orb, reached as in
  7.R3, reads "Recording stopped — tap to return" (3.25.0-beta1); Finish
  saves the audio up to the lock. A second device-audio recording ended
  with the status bar's stop-sharing button reads the same, and Finish
  saves it too.
  Covers: DEVAUD 2 (full), MARK 3 (full, with P0-2d), SCREEN 6 (full).

### P2-8 Per-app language (1 min)

- [ ] Android 13+: Android Settings → Apps → Recap → Language.
  **Expect:** only "English (United States)" and the system default.
- [ ] Android 15: set the phone's system languages to German only (or
  another language Recap lacks), open Recap, then put your languages back.
  **Expect:** Recap opens normally (the launch crash of issuetracker
  b/399131926 does not happen).
  Covers: A17 8 (full).

## 5. Security fixes of 3.23.0-beta1 (58 min core)

The fixes of that release, and those of their review, that the earlier
parts do not reach, by area. What 3.25.0-beta2 changes in the same areas is
checked in the same steps, or in (+) steps at the end of a part; two of
them, 5.F1 and 5.F4, are gates of 3.25.0-beta2. The release checks of
3.23.0-beta1 are elsewhere: S1.3, S1.4 and S1.6 (installing over
the previous build, and the leftover-file sweep), P0-12 (sharing asks first),
P1-14 (malformed shares on Android 9 to 12) and P1-15 (the approved
certificate). Build and install has no part of its own here: it is S0.1,
S1.3, S1.4 and extra C. Run the parts in order: 5.D turns app lock on and
off again, and 5.F changes the AI engine and puts it back. Each (+) step
gives its own time.

### 5.A Share and import (6 min core)

From 3.23.0-beta1 every way into the import screen takes only files that
another app hands over by content address; a caption file is held to 4 MB
and 200,000 lines, and one share or pick to 20 caption files, 16 MB and
200,000 lines of them; and importing a recording needs its size plus
100 MB free (PD: sharing to Recap).

- [ ] **5.A1** In Files, Download → RecapTest, select `short_call.mp3`,
  `share_test.vtt` and `notes.txt`, share them to Recap and tap **Add**.
  Then open `stereo_44k.wav` with Files' ⋮ → **Open with** → Recap, and
  tap **Add**. While it transcribes, tap its notification, then home's
  progress card. Last, try Recap's own ways in: home's **Import a
  recording**, the **Import audio** shortcut (long-press Recap's launcher
  icon) and, if you use the widget, its **Import**; press Back in each
  picker.
  **Expect:** "Add 3 files to Recap?" with "Another app is sending these
  files to Recap. Tap Cancel if you did not share them yourself." over a
  screen reading "3 files"; after Add, an "Import" summary that counts the
  recording and the transcript and says "Not added, because it is not
  audio, video or a WebVTT or SRT transcript: notes.txt." Recap is listed
  once under Open with, and "Add 1 file to Recap?" comes before that
  import. The notification and the progress card open the import's
  progress screen with no question, and none of Recap's own ways in asks.
  Keep or delete the meetings these made; nothing later needs them.
  Covers: SEC 3 (partial: several files, Open with, Recap's own ways in).
- [ ] **5.A2** On the computer, in `~/recap-test/media`, run
  `python3 -m http.server 8000`. Then run
  `adb shell am start -n com.recap.mobile/com.meetily.mobile.ShareImportActivity -a android.intent.action.SEND -t audio/mpeg --eu android.intent.extra.STREAM http://<IP>:8000/short_call.mp3`,
  `<IP>` being the computer's address. Then, on M1, ⋮ → **Share audio…** →
  Recap. Stop the server (Ctrl-C).
  **Expect:** both times "Nothing was added. Recap could not open what
  was shared this way.", and nothing is added. The server's terminal has
  no request line (no `GET /short_call.mp3`): Recap never fetches a
  shared link.
  Covers: SEC 3 (partial: a link, and Recap's own file).
- [ ] **5.A3 (+)** (2 min) Share `share_test.vtt` and, with "Add 1 file to
  Recap?" up, switch Android's dark theme in Quick Settings. Tap **Add**,
  and switch the theme back while the import screen shows.
  **Expect:** the question comes back once after the switch; at the end
  there is one new "share test" meeting and no second question.
  Covers: SEC 3 (partial: the question re-created).
- [ ] **5.A4 (+)** (5 min) Push the three `format_test` files of S0.2 if
  they are not on the phone yet, and pick them with **Import a
  recording**. When they are done, tap a line's time label →
  **Share clip…** on one of them, and open its Audio tab.
  **Expect:** OGG, FLAC and WebM each import and get a transcript
  (3.23.0-beta1 changed how every media reader opens a file; MP3, M4A,
  WAV and MP4 are covered in P0-12b and P1-1). The clip opens the share
  sheet with a short audio file, and the Audio tab draws the waveform.
  Covers: SEC 15 (partial: OGG, FLAC, WebM and stored audio).
- [ ] **5.A5 (+)** (15 min) Caption limits, with the caption files of S0.5
  (`adb push ~/recap-test/captions /sdcard/Download/RecapTest/`).
  With **Import a recording**, pick `small_01` to `small_22`; then the
  three `lines_` files; then `over_4mb.vtt` alone; then `long_name.vtt`
  and `late_cue.vtt`. Pick the three `lines_` files once more and tap
  **Cancel** while the first is being read. Last, in Files, select all
  41 `small_` files and share them to Recap.
  **Expect:** of the 22, 20 become meetings, and the summary lists the
  other two under "Not added, because at most 20 transcripts can be added
  at a time: … Add them again separately." Of the three `lines_` files
  (about 90,000 lines each), two are imported and the third is listed
  under "Not added, because too much transcript text was added at one
  time: …". `over_4mb.vtt` gives "… it is too large for a transcript."
  In "long name" the speaker's name is cut to 60 characters on one line,
  in the transcript and the attendees. "late cue" is dated yesterday, not
  three weeks ago. After Cancel, the file being read is listed under
  "Not added, because you cancelled: …" and is not in the library. The
  41-file share is refused whole with "Nothing was added. Recap adds at
  most 40 files at a time." (Recap's own picker is not held to 40.)
  Delete the meetings these made (select them on home → Delete).
  Covers: SEC 3 (full, with P0-11c, P1-1b, 5.A1, 5.A2 and 5.A3), SEC 15
  (partial: the caption limits).
- [ ] **5.A6 (+)** (10 min) Free space for imports. On the computer make a
  recording of about 100 MB (`ffmpeg -t 600 -i "$SRC" -vn -ar 44100 -ac 2
  big.wav`, with `SRC` as in S0.2) and push it. Fill the phone so about
  150 MB stay free: `adb shell df -h /data` shows the free space; then run
  `adb shell dd if=/dev/zero of=/sdcard/Download/fill.bin bs=1048576
  count=<free MB minus 150>`. Import `big.wav`. Then remove the fill
  (`adb shell rm /sdcard/Download/fill.bin`), fill again so about 300 MB
  stay free, import `short_call.mp3`, and remove the fill again.
  **Expect:** `big.wav` ends with "Not enough free space to import this
  file. Free some space and try again. Nothing was kept.", with no new
  meeting and Storage's "Meeting audio" unchanged. With about 300 MB free,
  `short_call.mp3` imports normally: a recording needs its size plus
  100 MB free.
  Covers: SEC 15 (partial: free space).
- [ ] **5.A7 (+)** (6 min) With **Import a recording**, pick a large
  recording from a cloud drive (Google Drive, say) that is not on the
  phone, and tap **Cancel** while the screen still reads "Preparing…". Pick
  it again, answer the question about the model if one comes, turn airplane
  mode on as soon as the screen reads "Transcribing… 0%", and tap
  **Cancel**. Turn airplane mode off and import `short_call.mp3`.
  **Expect:** the first time the screen closes at once, without a message.
  The second time "Import cancelled. Nothing was kept." comes within a
  second or two, as soon as the models are loaded, although the cloud app
  sends nothing (3.25.0-beta2). Neither leaves a new meeting or a change in
  Storage's "Meeting audio", and `short_call.mp3` then imports. If the
  import goes on instead, the whole file had arrived already: take a larger
  one. The cloud app may give up before you do: the message then begins
  "Import failed:". (Left alone, an import whose app sends nothing ends
  after ten minutes with "Import failed: the app the file comes from did
  not answer in time. Save the file on this phone first, then import it. If
  that fails the same way, restart the phone.", in a dialog while the
  import's screen is open; PD: apps that do not answer.)
  Covers: SEC 15 (partial: Cancel while copying), IMPORTS 2 (full).

- [ ] **5.A8 (+)** (3 min) The Add button's wait. In Files share
  `share_test.vtt` to Recap. With "Add 1 file to Recap?" up, press Home
  and come back through Recents within 30 s; then switch Android's dark
  theme in Quick Settings (a rotation re-creates this screen only on a
  tablet or unfolded foldable on Android 16; phones keep it in
  portrait). Last, with the test app of P1-14, have it open the
  share entry with a file of its own when you tap one of its buttons, and
  tap again at the same spot within half a second.
  **Expect:** each time the question comes back into view, **Add** is
  greyed out for about half a second, then works; **Cancel** works at
  once. The quick second tap adds nothing, and the question stays.
  Covers: SEC 3 (partial: the Add wait).
- [ ] **5.A9 (+)** (5 min) Exact transcript limits, with the caption files
  of S0.5. With **Import a recording**, pick `big_1.vtt` to `big_4.vtt`,
  `over_4mb.vtt` and `three_mb.vtt` together. Then pick the one file
  listed under "too much transcript text" on its own.
  **Expect:** `over_4mb.vtt` gets "Couldn't import over_4mb.vtt: it is
  too large for a transcript."; exactly one of the other five is listed
  under "Not added, because too much transcript text was added at one
  time: … Add them again separately.", and on its own it then imports.
  Delete the meetings these made.
  Covers: SEC 15 (partial: the exact limits).
- [ ] **5.A10 (+)** (10 min) Names from outside Recap. On the computer:

  ```bash
  cd ~/recap-test/media
  cp short_call.mp3 "$(printf 'Budget\xd8\x9c 2024-25.mp3')"   # U+061C, the Arabic letter mark
  python3 -c 'cues = ["<v Alice\U000E0041\U000E0042\U000E0043>Hello", "<v \u0645\u06cc\u200c\u062e\u0648\u0627\u0647\u0645>Hi", "<v Family \U0001F468\u200d\U0001F469\u200d\U0001F467>Hello again"]; open("names.vtt", "w", encoding="utf-8").write("WEBVTT\n\n" + "".join(f"00:00:0{2 * i + 1}.000 --> 00:00:0{2 * i + 2}.000\n{c}\n\n" for i, c in enumerate(cues)))'
  adb push Budget*.mp3 names.vtt /sdcard/Download/RecapTest/
  ```

  In Files share the "Budget" file to Recap and tap **Add**; then share
  `names.vtt` and tap **Add**. Export "names" as Markdown and open it in
  an editor that shows code points (or `python3 -c "print(ascii(open('<file>').read()))"`).
  With calendar access on, start a recording during an ordinary event
  that has guests, then Discard.
  **Expect:** the import screen's file name reads "Budget 2024-25.mp3"
  and the meeting is titled "Budget 2024-25", not "Budget25-2024". In
  "names" the first line's speaker and attendee read "Alice", and in the
  export that name is exactly the five letters, with nothing after it.
  The Persian name keeps the letter shapes it has in the file (the
  zero-width non-joiner inside it is kept), and the family stays one
  emoji. The calendar prefill's title and guest names are exactly as
  before this build.
  Covers: SEC 16 (partial: the one cleaning rule).

### 5.B Restore and backups (4 min core)

From 3.23.0-beta1 a restore reads the whole file before it asks anything,
always confirms a plain zip, writes only the files of the meetings it
restores (and the missing files a kept meeting's own copy names), skips
meetings past its new limits, and stops while 200 MB are still free.
P0-9, P0-10, S1.5, W3 and W4 (+) cover the rest.

- [ ] **5.B1** Settings → Data → **Export backup** → **Plain zip** → name it
  `plain-check.zip` in the picker → save. Then **Restore** →
  `plain-check.zip` → **Cancel**. **Restore** it again → **Restore** →
  **Keep this phone's**. Last, **Restore** → a photo or any other file
  that is not a backup → **Cancel**.
  **Expect:** "Reading backup…", then "This backup is not encrypted" with
  "This file is a plain zip with no passphrase, so Recap can't tell who
  made it or whether it has been changed. It holds N meeting(s) and M
  file(s) such as recordings, photos and attachments.", N being the
  number of meetings on home and M at least the number of recordings and
  photos. Cancel changes nothing. The second time, "Meetings already on
  this phone" follows, and Keep gives "Restored 0 meeting(s)" with "N
  meetings already on this phone were kept as they are here." The file
  that is not a backup gets the same first question with 0 meeting(s)
  and 0 file(s), and no crash.
  Covers: SEC 11 (partial: the plain-zip question).
- [ ] **5.B2 (+)** (5 min) A file that no meeting names. On the computer:

  ```bash
  cd ~/recap-test && adb pull /sdcard/Download/plain-check.zip
  mkdir -p stray/audio && head -c 5000000 /dev/urandom > stray/audio/stray.bin
  cp plain-check.zip stray.zip && (cd stray && zip ../stray.zip audio/stray.bin)
  adb push stray.zip /sdcard/Download/RecapTest/
  ```

  Restore `stray.zip` (**Restore**, **Keep this phone's**), then export a
  new plain backup and list it with `unzip -l`.
  **Expect:** the first question counts one more file than in 5.B1;
  Storage's "Meeting audio" does not grow by 5 MB, and the new backup has
  no `audio/stray.bin`: files that no restored meeting names are left
  out.
- [ ] **5.B3 (+)** (10 min, needs a computer and test backups from
  Claude) Backups made by hand to get past the restore's checks: a
  meeting whose file reads differently when the parts a screen skips are
  left out; a meeting with a photo name 256 characters long, and one
  whose file name is over 255 bytes; a meeting that names a photo or
  attached file after the folder Recap copies new ones into; a meeting
  whose recording is named after a folder in the audio folder. Restore
  each with **Keep this phone's**. Afterwards, on any meeting page, add a
  gallery photo and attach a file, and share a clip.
  **Expect:** each such meeting is counted as skipped, the others
  restore, and the result explains the skipped ones. Every meeting that
  was already on the phone still plays its recording and shows its
  photos, also after the restored ones are deleted and erased. The photo
  and the file attach normally, and the clip is shared.
  Covers: SEC 11 (partial: hand-made backups).
- [ ] **5.B4 (+)** (5 min) A round trip after the restore changes:
  export an encrypted and a plain backup of the library, and restore each
  with **Keep this phone's**, then with **Replace**.
  **Expect:** the same results as in P0-10 and W3; the home list,
  Recently deleted, Follow-ups and reminders still show every meeting
  (the way those screens read meeting files changed).
  Covers: SEC 11 (partial: a round trip).

### 5.C Reminders (10 min core, with a reboot)

From 3.23.0-beta1 only the nearest 50 reminders hold an Android alarm at a
time, topped up as they fire; reminders of a restored meeting whose time
has passed are not shown; and deleting a meeting cancels its reminders and
takes down its reminder notifications (PD: reminders). From 3.25.0-beta2 a
pass that finds reminders whose time went by without an alarm shows at most
50 of them, and the next pass shows more. These checks use
test backups that the script of S0.5 makes on the computer.

- [ ] **5.C1** With the script of S0.5 on the computer, make a backup
  with one reminder an hour ago and one 3 minutes ahead, push it, and
  restore it at once:
  `cd ~/recap-test && python3 make_reminders.py reminders-due.zip
  "Reminder due" 2 -60 63 && adb push reminders-due.zip
  /sdcard/Download/RecapTest/`, then Settings → Data → **Restore** →
  `reminders-due.zip` → **Restore**. When "Reminder due 2" arrives,
  delete the "Reminder due" meeting from home with that notification
  still showing, then tap **Undo**.
  **Expect:** the plain-zip question counts 1 meeting(s) and 0 file(s);
  "Restored 1 meeting(s)", and no reminder notification as the restore
  ends: "Reminder due 1", an hour past, is never shown. About 3 minutes
  after you made the file, "Reminder due 2" arrives. Deleting the meeting
  takes that notification down at once; after Undo the meeting is back
  and the reminder is not posted again.
  Covers: SEC 10 (partial: past reminders and a deleted meeting).
- [ ] **5.C2** `python3 make_reminders.py reminders-600.zip "Reminder load"
  600 1576800 1` (600 reminders a minute apart, three years ahead); push
  and restore it the same way. Tap **Save settings** in Settings; open
  "Reminder load" and long-press its first action item → **Remind me…**
  → any time next week. Run `adb reboot`, unlock the phone and open
  Recap; run `adb shell am force-stop com.recap.mobile` and open it again
  (restart the logcat terminals of 1.4 after the reboot). Then run
  `adb shell dumpsys alarm | grep -c com.meetily.mobile.reminder.ACTION_ITEM`.
  Last, delete "Reminder load", choose **Delete permanently** for it in
  Recently deleted, and run the count again.
  **Expect:** no crash and no "Recap crashed last time" at any point. The
  count is about 50 (a few more lines from the statistics part of that
  output are normal), not 600; "Reminder due 1" has still not appeared
  after the reboot. After Delete permanently the count falls to the few
  reminders of other meetings.
  Covers: SEC 10 (partial: several hundred reminders).
- [ ] **5.C3 (+)** (15 min of work over an hour) Topping up. `python3
  make_reminders.py reminders-60a.zip "Reminder tick" 60 10 1`, push,
  restore, and right away tick the first ten "Reminder tick" items done; a
  minute later run 5.C2's count, then delete "Reminder tick" permanently.
  Then `python3 make_reminders.py reminders-60.zip "Reminder run" 60 5
  1`, push, restore, and leave the phone alone for an hour (screen off,
  on the charger, logcat's terminal 1 running). If you have another hour,
  repeat that with "Alarms & reminders" not allowed for Recap (P2-4).
  **Expect:** after the ticks the count is still about 50, not 40: the
  next ones take the freed places. All 60 "Reminder run" notifications
  arrive, each within a few minutes of its time, numbers 51 to 60
  included; logcat has no `ANR in com.recap.mobile` and no broadcast
  timeout naming ReminderReceiver. Delete "Reminder run" permanently
  afterwards.
  Covers: SEC 10 (full, with 5.C1 and 5.C2).
- [ ] **5.C4 (+)** (10 min) On M1 set a reminder 3 minutes ahead, delete
  M1, and wait 5 minutes; restore M1 from Recently deleted. Set another
  reminder 3 minutes ahead, delete M1 and restore it a minute later. Once
  more, but restore M1 only after the reminder's time.
  **Expect:** nothing arrives while M1 is deleted. Restored before its
  time, the reminder arrives on time; restored after it, the reminder is
  posted when M1 comes back.
- [ ] **5.C5 (+)** (15 min) Ordinary use: set a reminder 3 minutes ahead
  and leave it; set one and tick its item done; set one and change its
  time; set one and reboot; set one and reword its task with ⋮ → **Find &
  replace…**.
  **Expect:** the first fires; the ticked one does not; the changed one
  fires once, at the new time; the one across the reboot fires; the
  reworded one fires under its new wording.
- [ ] **5.C6 (+)** (20 min) Restore speed. With the script of S0.5:
  `python3 make_meetings.py load-1000.zip 1000 -60` and `python3
  make_meetings.py load-5000.zip 5000 -60` (each meeting has one reminder
  an hour ago). Push both; restore `load-1000.zip`, timing it from
  **Restore** to the result, then delete those meetings permanently;
  then the same with `load-5000.zip`. Afterwards tap **Save settings**
  in Settings, and run `adb shell run-as com.recap.mobile ls no_backup`
  where `run-as` works (a debug build).
  **Expect:** the 5,000 restore takes about 5 times as long as the
  1,000 one, not about 25 times. No reminder notification at the end,
  and none after Save. Where `run-as` works, `no_backup` lists no
  `reminder_restored`.
  Covers: SEC 10 (partial: restore time).
- [ ] **5.C7 (+)** (10 min) An interrupted restore: restore
  `load-5000.zip` again and swipe Recap away in Recents half-way; reopen
  Recap; tap **Save settings**; reboot.
  **Expect:** no reminder notification for the restored meetings at any
  point, and no crash. Delete the restored meetings permanently.
  Covers: SEC 10 (partial: a restore cut off).
- [ ] **5.C8 (+)** (5 min) A very long task: `python3 make_meetings.py
  long-task.zip 1 3 2048` (one reminder 3 minutes ahead, about 2 MB of
  task text); push and restore it at once.
  **Expect:** the reminder arrives on time, and nothing crashes (an
  older build never armed it).
  Covers: SEC 10 (partial: task length).
- [ ] **5.C9 (+)** (10 min, then a few days' watch) The swap at the cap:
  `python3 make_reminders.py reminders-days.zip "Reminder days" 60 60 60`
  (60 reminders an hour apart, from an hour ahead); push and restore.
  Open another meeting, set a reminder 5 minutes ahead, and at once swipe
  Recap away in Recents. Run 5.C2's count after a minute.
  **Expect:** the 5-minute reminder arrives on time, and the count stays
  about 50. Over the next days the "Reminder days" reminders keep
  arriving on time, the one that gave up its alarm included. Delete
  "Reminder days" permanently when done.
  Covers: SEC 10 (partial: a nearer reminder at the cap).
- [ ] **5.C10 (+)** (12 min) In one meeting make two action items with the
  same text, with reminders 3 and 10 minutes ahead. Meanwhile, delete a
  meeting that has no reminder and tap **Undo**; then delete one with a
  reminder 5 minutes ahead and tap **Undo**.
  **Expect:** one notification at about 3 minutes and the second at
  about 10, not both at 3. Each Undo brings its meeting back at once, and
  the 5-minute reminder fires on time.
  Covers: SEC 10 (partial: the same task twice, Undo).
- [ ] **5.C11 (+)** (5 min of work over 75 minutes) More than 50 late
  reminders. `python3 make_reminders.py reminders-late.zip "Reminder
  late" 60 5 1`, push, restore, and at once `adb shell am force-stop
  com.recap.mobile`, which takes its alarms away. After 70 minutes open
  Recap. Swipe the reminders away, force-stop Recap again and open it.
  **Expect:** nothing while Recap is stopped. The first start shows at
  most 50 of the 60, late (Android itself may show fewer from one app at a
  time), and Recap opens as fast as usual; the second start shows the
  others, and none twice (3.25.0-beta2). Delete "Reminder late"
  permanently.
  Covers: RESTORE 6 (full).

### 5.D App lock and notifications (16 min core)

From 3.23.0-beta1 the app lock is checked whenever a Recap screen comes
back to the front; while the lock holds, the playback controls outside the
app cannot start playback, and seek and skip only while it plays (PD: app
lock and playback); notification buttons that pause or end work need the
phone unlocked, while Mark moment does not (PD: notification buttons); a
lock screen that hides notification contents shows a neutral line for
reminders, meeting nudges, summaries and imports; and with app lock on an
attachment's viewer is closed once you leave it (PD: app lock and the
Recents preview).

- [ ] **5.D1** Settings → Security → "Require unlock to open" on → **Save
  settings**. Start a recording, press Home and wait 40 s. Then, three
  times over: tap Recap's Quick Settings tile twice quickly (or the
  home-screen widget's **Record** twice), and unlock when Recap's lock
  screen shows. After the last unlock press Back once.
  **Expect:** each time Recap's lock screen ends up on top, and the
  recording screen is never left showing without it. After unlocking,
  the recording screen, still recording; Back sends Recap to the
  background with no second lock screen flashing. Keep the recording
  running.
  Covers: SEC 12 (partial: a screen returning without a restart).
- [ ] **5.D2** With the lock screen showing notification contents (the
  usual setting), lock the phone. On the lock screen tap **Mark moment**,
  then **Pause** on the recording notification and unlock when asked;
  lock again and tap **Resume**, then **Finish**. Then, on the unlocked
  phone, start another recording and use **Pause**, **Resume** and
  **Finish** in the shade.
  **Expect:** Mark moment marks without asking ("Marked at …"). Pause,
  Resume and Finish on the lock screen ask for your PIN, pattern,
  fingerprint or face first and act once you unlock (Android 12 and
  later; on Android 16 the card stays a Live Update with its chip). The
  first recording is saved. On the unlocked phone the three buttons act
  at once (note whether the shade closes after a tap). Android 8 to 11 is
  in extra A.
  Covers: SEC 12 (partial: Android 12 and later).
- [ ] **5.D3** On M1 tap **Play**, then **Pause**, and lock the phone. On
  the lock screen tap Play and drag the seek bar. Unlock the phone but do
  not open Recap; after 30 s tap Play in the shade's media controls. Open
  Recap (unlock its lock) and tap **Play**; lock the phone while it plays
  and try the lock screen's 15-second skips, then **Pause**, then Play.
  Unlock, open Recap, Play, and use **Stop** in the shade. Last, Play,
  Pause, press Home and wait about a minute with the screen on.
  **Expect:** while Recap's lock holds (the phone locked, or Recap out of
  view for more than 30 s), Play does nothing, with no message. The seek
  bar and the skips work while the audio is playing (the skips on the
  locked phone move it) and do nothing while it is paused. Pause and Stop
  always work, and audio already playing carries on when the phone
  locks. Inside Recap, after unlocking, Play plays. Within about a minute on Home while paused, the playback
  notification goes; reopening the meeting, Play works from the screen.
  (+) With a headset: pause on the meeting screen for a minute, then
  press the headset's play button: it resumes, and the notification is
  still there.
  Covers: SEC 12 (partial: playback).
- [ ] **5.D4 (+)** (2 min) Within 30 s of using Recap, share
  `share_test.vtt` from Files: "Add 1 file to Recap?" appears. Press Home,
  wait 35 s, and go back through Recents to the entry showing Recap's
  question (it may carry Files' name).
  **Expect:** Recap's lock screen; after unlocking, the question is back,
  and no "share test" meeting was added meanwhile. Tap **Cancel**.
  Covers: SEC 3 (partial: the lock coming back under the question).
- [ ] **5.D5** App lock is on (5.D1). On M1, under Files, tap **Attach
  file** → `notes.txt`, and attach a PDF (Files or Drive) too: "Adding…",
  then each file is listed. Open each and press Back. Open the PDF again,
  press Home, wait 40 s and open Recents. Then open it once more, switch
  to another app and back to Recap within 30 s. Add an image the same
  way (Photos or Gallery) and repeat the first part with it.
  **Expect:** each file opens in its viewer, and Back returns to M1. After
  Home and 40 s, no Recents card opens the document, and tapping Recap's
  card shows the lock screen. Note whether Recap's card thumbnail shows
  the page (a known limit), with "Hide content from screenshots" off and,
  if you can, on. After switching apps within 30 s, the meeting shows and
  the viewer is closed: reopen it from the meeting (3.23.0-beta1).
  Covers: SEC 12 (partial: attachments).
- [ ] **5.D6** Set the lock screen to hide sensitive notification content
  (Android Settings → Notifications; the wording varies). On M1 long-press
  an action item → **Remind me…** → 2 minutes ahead. Start a summary of
  "short call" (**+** → a style) and lock the phone at once; wait for the
  reminder. Then let the lock screen show all content again and set
  another reminder a minute ahead.
  **Expect:** on the hiding lock screen the summary reads "Generating
  summary" with its progress and no meeting name, and the reminder
  "Reminder from a meeting", with no task and no meeting title
  (3.23.0-beta1). With contents shown, the second reminder shows its task
  in full: the neutral line replaces only what a hiding lock screen
  shows. (+) A calendar nudge there reads "A meeting is starting", and a
  finished import "Import complete — tap to open" with no file name.
  Covers: SEC 12 (partial: the lock screen's neutral lines).
- [ ] **5.D7 (+)** (5 min) Lock the phone while each of these runs and tap
  its button on the lock screen: Cancel and Cancel all on a two-file
  import, Stop on Clear voice, on Remove a passage and on Re-time words,
  and Cancel on a model download. Then use the import screen's own Cancel,
  and the Cancel beside a download in Settings.
  **Expect:** each lock-screen button asks for the unlock first (Android
  12 and later) and acts after it; the buttons inside Recap act at once.
- [ ] **5.D8 (+)** (2 min) Lock the phone, pull down Quick Settings on the
  lock screen and tap Recap's tile.
  **Expect:** the recording screen opens only after you unlock (Android
  14 and later; Android 8 to 13 is in extra A).
- [ ] **5.D9 (+)** (5 min) Switch "Require unlock to open" off, unlock, and
  leave Settings with Back instead of Save; reopen Settings. Switch it
  off, unlock, and rotate the phone before Save. Switch it off and rotate
  while the prompt is up, then unlock. Last, remove the phone's screen
  lock in Android's settings and switch app lock off in Recap; set the
  screen lock again afterwards.
  **Expect:** without Save, the switch is on again and the lock still
  engages. A rotation after the unlock asks nothing more and keeps the
  switch off. A rotation during the prompt ends with the switch plainly on
  or off, and Save stores what it shows. With no screen lock there is no
  prompt, and Save stores the change.
- [ ] **5.D10 (+)** (10 min) Attachment viewers that hand the file on. With
  app lock on, open a PDF attachment in Google Drive's viewer, and in any
  viewer that opens a second screen of its own or its own task; also
  with two viewers installed and no default, so "Open with" asks: pick
  one. After Home and 40 s each time, check Recents and the launcher.
  **Expect:** no Recents card and no launcher icon of the viewer shows
  the document; the "Open with" choice behaves as in 5.D5. Record any
  viewer that does show it, as a known limit.
  Covers: SEC 12 (partial: attachments in other viewers).
- [ ] **5.D11** Turn app lock off again (Settings asks "Unlock to turn this
  off" first) and **Save settings**. Then open M1's PDF, press Home,
  and return through Recents.
  **Expect:** with app lock off, the viewer is still there as before, and
  Back returns to M1.

### 5.E Recording privacy and voice enrolment (3 min core)

From 3.23.0-beta1 the text under "Prefer on-device transcription" says
what Recap will do on this phone; switching that off with Android's
speech service as the engine asks first; with the switch on, a missing
offline language pack gets a status line of its own (Android 12 and
later); a voiceprint capture keeps the screen on, and ends, saving
nothing, when its Settings screen is left or reloaded; and from Android
10 other apps cannot record the audio Recap plays.

- [ ] **5.E1** Settings → Transcription: read the text under "Prefer
  on-device transcription", turn that switch off, and on again. Then turn
  "Transcribe with on-device Whisper" off, read the dialog and tap **Use
  speech service**. Now turn "Prefer on-device transcription" off and tap
  **Cancel**; again, and press Back; again, and tap **Use speech
  service**. Last, turn both switches back on and **Save settings**.
  **Expect:** the text matches this phone. With an offline speech model
  (a Pixel on Android 12 or later, for example) it reads "…This phone has
  an offline speech model and it will be used…", and with the switch off
  "…but it is not used while this is off: Android's speech service may
  send audio to its servers.", with no dialog while Whisper is on.
  Without one it reads "…This phone has no offline speech model, so
  Android's speech service will be used and may send audio to its
  servers. With this on, Recap asks it to work offline, but it may not."
  either way. "Use Android's speech service?" speaks of the offline
  model on the first kind of phone, and of "no offline speech model" and
  Google's servers on the second. "No offline speech model" means only
  that Recap found none it can use: every Android 8 to 11 phone gets it,
  since Recap cannot ask there (PD: review notes left as they are). With
  the speech service as the engine, switching "Prefer on-device
  transcription" off asks "Use Android's speech service?"; Cancel and
  Back put the switch back on. (+) Rotate with that dialog up: it comes
  back once, and Cancel still puts the switch back on.
  Covers: SEC 13 (partial: the texts and the question).
- [ ] **5.E2 (+)** (10 min, with the speaker model of S2.5) Set Android's
  screen timeout to 15 seconds. Settings → Voice profiles → **＋ Add a
  voice…** → a name → **Start voiceprint recording**, and read the
  script without touching the phone. Then **Start** again and press the
  power button after 3 s. Again, and rotate the phone after 3 s. Again,
  and press Home after 3 s, then come back. Open it once more and press
  Home before tapping Start, come back, and record the full 15 s. Then,
  with the same name: **Done** after 5 s; **Done** after 1 s; **Cancel**
  during the capture. Put the screen timeout back.
  **Expect:** above the script the dialog says "The recording is kept with
  the voiceprint. Read this in your normal voice — no need to rush or
  finish:" (3.25.0-beta2). With the 15-second timeout the screen stays on
  through the capture and "Updated <name>'s voiceprint" follows; afterwards
  the screen times out as usual (3.23.0-beta1). The power button, a
  rotation or Home ends the capture: the dialog goes,
  "Voiceprint recording stopped because the Settings screen was left or
  reloaded (rotating the phone does that). Nothing was saved.", Android's
  microphone indicator goes off within a second, and no profile is added
  or changed. Home before Start leaves the dialog usable, and the full
  15 s gives "Updated <name>'s voiceprint". Done after 5 s saves; Done
  after 1 s gives "Couldn't save that voiceprint — try again with at
  least a few seconds of clear speech."; Cancel saves nothing and says
  nothing. Keep the saved voice for W3.
  Covers: SEC 13 (partial: voice enrolment).
- [ ] **5.E3 (+)** (5 min, Android 10 or later) Install a screen recorder
  from Play that can record device audio. Record the screen while you
  play M1 in Recap, then in the background, then a line in **Check
  transcript accuracy…**'s review; play the screen recording back. Turn
  on Live Caption and play M1.
  **Expect:** the screen recording is silent where Recap played
  (3.23.0-beta1); Live Caption still captions it; playback through the
  speaker, wired and Bluetooth headphones sounds as before. Android's own
  Screen record tile is part of the system and may behave differently:
  note what it does.
  Covers: SEC 13 (partial: capture by other apps).
- [ ] **5.E4 (+)** (10 min, Android 12 or later with an on-device speech
  recognizer, such as a Pixel) In Android's settings remove the offline
  language pack for the phone's language, or do not download it. In
  Recap: "Transcribe with on-device Whisper" off (confirm), "Prefer
  on-device transcription" on, **Save settings**. Start a recording and
  speak; after a minute download the pack in Android's settings while it
  runs. Finish, and turn the on-device engine back on.
  **Expect:** the recording's status reads "No offline speech model for
  this language — download its language pack in system settings, or
  turn off "Prefer on-device transcription". Retrying…" and it keeps
  retrying, with no crash. Note whether recognition starts within the
  same recording once the pack is there. (Other phones: extra A.)
  Covers: SEC 13 (partial: the missing-model status).
- [ ] **5.E5 (+)** (6 min, after 5.E2) A saved voice deleted. Save a second
  voice under another name, as in 5.E2, and export a plain backup
  (`voices-1.zip`). Settings → Voice profiles → **Saved voices…** → the
  second voice → **Delete**. Export another plain backup (`voices-2.zip`)
  and list both on the computer with `unzip -l`.
  **Expect:** the question reads "Delete <name>'s voiceprint and any
  speech kept with it?", and nothing follows it: "Recap couldn't delete
  everything it keeps of <name>'s voice. Some of it is still on this
  phone.", with **Try again**, would be a failure. The first backup lists
  two files under `voiceprint-audio/`, the second one only: the voice of
  5.E2, which W3 needs (3.25.0-beta2).
  Covers: RESTORE 4 (full).

### 5.F AI endpoint and approved certificate (12 min core)

From 3.23.0-beta1 a plain-http AI address is confirmed once at Save, for
its exact scheme, host and port, and a LAN address is used only on
networks confirmed for it; the API key and the agreement to send meetings
automatically belong to one address; and what a failed request leaves
behind names the host at most (PD: plain-http AI addresses). From
3.25.0-beta2 a tap on **Private endpoint** puts nothing in use before
**Save settings**, and networks are told apart for IPv6 addresses too, and
for addresses reached through a router (PD: private endpoint and Save).
This needs the computer of S0.4 with Ollama on `<IP>:11434`, "short call",
"stereo 44k", and another phone's hotspot for the phone to join. Without
them skip 5.F and leave SEC 6 to 8 and AISEND 1 to 3 open. When 5.F and
7.F2, which uses the same server, are done, set Settings → Summaries back
to **On-device**.

- [ ] **5.F1 (gate)** Settings → Summaries → "Use an LLM for summaries" on
  → **Private endpoint**. Read the line that comes up under the two
  buttons, press Back without saving, and open Settings again. Then
  **Private endpoint** → address `http://<IP>:11434/v1`, model
  `llama3.2:1b` → **Save settings**. Then summarise "short call" with a
  new style.
  **Expect:** the line reads "Private endpoint is used once you tap Save
  settings, at the end of this page.", and after Back Settings shows
  **On-device** again: the tap alone put nothing in use (3.25.0-beta2).
  Then "Use this address on this network?", which says that the
  address uses plain http, which is not encrypted, that Recap sends to it
  only while the phone is on a network you confirm here, and, last, that
  a server with a certificate of its own can be verified over https;
  **Use on this network** and **Not now**. After **Use on this network**,
  "Settings saved", and the server writes the summary (a
  `POST "/v1/chat/completions"` line in Ollama's terminal).
  Covers: SEC 7 (partial), AISEND 1 (full).
- [ ] **5.F2** Turn off the home Wi-Fi and join the hotspot. Summarise
  "stereo 44k", which has no summary yet, then "short call" with another
  style. Then ask a question on M1 under Ask this meeting, and look at M1's
  ⋮ → **Report AI output**. (+) Open the **Weekly digest** from home and tap
  **Write with AI**.
  **Expect:** at once, with no 20-second wait, "stereo 44k" gets a summary
  made on the phone, headed "Nothing was sent to <IP>: this is not a
  network you confirmed for it. If it is the right network, open Settings
  and tap Save."; "short call" keeps the summary it had, and a message at
  the bottom begins with that sentence (on Android 12 and later it is cut
  after two lines); nothing new in Ollama's terminal. The question's saved
  answer is "Couldn't get an answer:" with the same sentence, and the
  report list offers M1's earlier answers but not this one, which no AI
  wrote. (+) The digest keeps the phone's listing, with the same sentence
  under its button. (+) Set the lock screen to hide notification contents,
  summarise "short call" once more and lock the phone at once: the lock
  screen shows "Summary not updated" with no reason; with contents shown,
  the reason shows (3.23.0-beta1).
  Covers: SEC 7 (partial), AITEXT 3 (full).
- [ ] **5.F3** Still on the hotspot, change an unrelated setting ("Mute
  recognizer chime while recording", say), tap **Save settings** and
  answer **Not now**; then tap **Save settings** again. Summarise
  (refused, as in 5.F2), then open Settings, tap **Save settings** once
  more and answer **Not now**. Put the unrelated setting back.
  **Expect:** the first Save asks "Use this address on this network?",
  because the refusals of 5.F2 on this network were noted; Not now saves
  the rest, and summaries stay refused. The second Save asks nothing:
  "Settings saved". After the refused summary, Save asks again.
  Covers: SEC 7 (partial).
- [ ] **5.F4 (gate)** Back on the home Wi-Fi, summarise. Turn Wi-Fi off and
  on and summarise again. (+) Reboot, and summarise once more. Then run
  7.F2, while the server is in use.
  **Expect:** the server writes each summary, with no question, also on a
  network that gives the phone IPv6 addresses beside its IPv4 one (S0.4).
  Covers: SEC 7 (partial), AISEND 2 (full).
- [ ] **5.F5 (+)** (10 min) An address on the phone. In Termux (`pkg
  install socat`) run `socat TCP-LISTEN:8080,reuseaddr,fork
  TCP:<IP>:11434`, which passes requests on to the computer, and save
  `http://localhost:8080/v1` as the address. Summarise. Then change
  network and tap **Save settings** again.
  **Expect:** "Use an address on this phone?", which says that while your
  own server is not running any other app on this phone can answer at
  this address, and would receive the meeting text and the API key;
  **Use this address** and **Not now**. After **Use this address**, the
  summary works. The later Save asks nothing: an address on the phone is
  not tied to a network.
  Covers: SEC 7 (partial: an address on the phone).
- [ ] **5.F6 (+)** (8 min) The key follows the address. Turn "Local-only
  AI" off, set the address `https://api.example.com/v1` with the key
  `test-key-123`, and **Save settings**. On the computer run `nc -l
  11435` (on some systems `nc -l -p 11435`). Change only the address to
  `http://<IP>:11435/v1` and **Save settings**; choose **Remove key**,
  confirm the address, and summarise; read what `nc` printed and stop it
  with Ctrl-C. Repeat from the example address and key, and this time
  choose **Send**. Turn "Local-only AI" back on and put the address of
  5.F1 back.
  **Expect:** "Send the API key to this address?" with "This key was
  entered for api.example.com. Send it to <IP> too?" and a paragraph
  saying that <IP> uses plain http, which is not encrypted; then the
  plain-http question. After **Remove key** the key field is empty when
  Settings is reopened, and the request `nc` printed has no
  `Authorization:` line; after **Send** it has one.
  Covers: SEC 7 (full, with S1.5 (+), 5.F1 to 5.F5, 5.F10, check 8 of
  5.F15 and 5.F16 to 5.F18).
- [ ] **5.F7 (+)** (2 min) Paste a key with a line break in the middle
  (copy two lines from a note) and tap **Save settings**. Then switch to
  **On-device** and Save.
  **Expect:** "The API key contains a space, a line break or another
  character a key cannot have. Enter it again, then save.", and nothing
  is saved. With On-device selected, the endpoint fields hidden, Save
  works whatever the stored key. Then open Settings again, tap **Private
  endpoint**, clear the key field and **Save settings**.
- [ ] **5.F8 (+)** (7 min) Automatic sending follows the address. Settings
  closes after each Save, so open it again each time. With the address of
  5.F1 saved, turn on "Summarise after the meeting", read the question,
  answer **Send automatically**, and **Save settings**. Turn on "Name
  meetings from the transcript", then turn it off again. Change the port to
  11436 and Save: answer the plain-http question, then **Don't send
  automatically**. Put the port back, turn on only "Name meetings from the
  transcript" and Save: answer the plain-http question, which comes again
  for the address put back, then **Keep on device**. Save once more.
  **Expect:** "Send every meeting to <IP>?" at the switch, with a list of
  what is sent along with the transcript (3.25.0-beta2), and again at the
  Save with the new port. Turning on the titles after **Send
  automatically** asks nothing: there is one answer for an address, and it
  covers both. After Don't send automatically, "Summarise after the
  meeting" is off when Settings reopens. For titles alone "Improve titles
  with <IP>?", which says that the answer also holds for automatic
  summaries; after Keep on device, the last Save asks nothing.
  Covers: AISEND 7 (full).
- [ ] **5.F9 (+)** (3 min) Clear the address field and turn on "Summarise
  after the meeting"; type the address back, **Save settings** and answer
  **Send automatically**. Open Settings again, tap **On-device**, then
  **Private endpoint**, turn the phone once, and **Save settings**; answer
  **Send automatically** again.
  **Expect:** with the field empty there is no question and the switch
  stays on; the Save then asks "Send every meeting to <IP>?". The taps on
  the engines ask nothing and leave the switch on (3.25.0-beta2; it used to
  turn off); but **On-device** counts at the tap and ends the agreement to
  send automatically, so the Save asks "Send every meeting to <IP>?" once
  more. The line under the two buttons (5.F1) comes back with **Private
  endpoint**, stays when the phone is turned, and is gone when Settings is
  opened after the Save.
- [ ] **5.F10 (+)** (3 min) Save `http://somename.invalid:11434/v1`; then
  save it again and rotate the phone while Save waits.
  **Expect:** for at most 5 s Save is greyed out and the address, API key
  and model fields cannot be edited (3.23.0-beta1); then they all work
  again, with "Settings saved. Recap could not look up somename.invalid,
  so that address is not confirmed yet. Connect to its network and tap
  Save again." in place of "Settings saved". After the rotation the new
  screen's fields can be edited. Put the real address back.
- [ ] **5.F11 (+)** (3 min) With automatic summaries on and agreed for the
  address, join the hotspot, record a short meeting and Finish.
  **Expect:** its summary is made on the phone and headed by 5.F2's
  network sentence, and the summary notification carries the same
  sentence.
- [ ] **5.F12 (+)** (10 min) If you use Tailscale: save the computer's
  100.x address and confirm it on Wi-Fi with Tailscale up; summarise on
  mobile data with Tailscale still up, then with Tailscale off. If you
  use a VPN that carries all traffic: at home, with it up, summarise, then
  Save and confirm, and summarise with it up and with it down.
  **Expect:** Tailscale: summaries work on mobile data with no question,
  and are refused with the network sentence once Tailscale is off. VPN:
  the first summary is refused, Save asks, and once confirmed, summaries
  work with the VPN up and down.
- [ ] **5.F13 (+)** (2 min) Change the port so Save asks a question, and
  rotate the phone while it is open.
  **Expect:** the question goes, nothing is saved, and Save works again.
- [ ] **5.F14 (+)** (30 min, mostly waiting) Broken or hostile replies.
  This needs a small test server that answers in each of the ways below;
  nothing in the repository does it yet, so ask Claude for one. Point the
  address at it and confirm it. Start a recording and use **Catch me up**
  during it for (a) a reply of 20 MB of text, (b) a reply nested very
  deeply, (d) an error 500 with a long body holding a made-up key, (e)
  one byte a minute, and (f) a compressed reply although Recap asked for
  none; summarise a meeting for (c) a normal summary followed by a very
  deeply nested action-item list, one that has no summary yet for (d), and
  any one for (h) a normal summary, a line `ACTION_ITEMS_JSON:` and then
  `[{"task":"Send the deck","owner":"Maria Gonzalez, Priya Raman, Johannes
  Schneider, Emily Carter"},{"task":null,"owner":null}]`.
  **Expect:** the recording keeps running and saves, and Recap never
  closes. (a) "The reply from the AI endpoint at <IP> was too large, so
  Recap stopped reading it." or "The request to the AI endpoint at <IP>
  failed."; (b) Catch me up shows its on-device fallback; (c) the summary
  is saved; (d) a passing message (Ask your library, say) may show the
  start of the body, but a saved summary line, a saved answer and the
  notification say only "The AI endpoint at <IP> answered with an error
  (HTTP 500).", and the summary run also shows a long toast with that
  sentence and "This summary was made on the phone instead."; (e) after
  about 20 minutes, "The AI endpoint at <IP> took longer than 20
  minutes, so Recap stopped waiting.", and queued work then starts (the
  same 20 minutes for every endpoint, cloud ones included, from
  3.23.0-beta1); (f) the request-failed sentence, never garbled text in
  a meeting; (h) one action item, "Send the deck", with all four names
  under it and in the shared checklist, and none called "null"
  (3.25.0-beta2). (g) Last, record the known limit for the owner: a reply
  whose header line never ends, during Catch me up in a recording. Note
  whether Recap keeps running and the recording survives; that is not a
  failure of this build (PD: the AI reply limit).
  Covers: SEC 8 (full).
- [ ] **5.F15 (+)** (40 min, plus a two-day wait for check 16) The approved
  certificate, checks 6 to 18 (P1-15 has 1 to 5). Start the https front
  of S0.4 with `cert.pem`, set `https://<IP>:8443/v1`, and approve it
  again (Save, **Trust this certificate**).
  6. Tap **Forget certificate** and confirm. **Expect:** the approved
     line goes without Save; a summary is refused as in check 4; Save
     brings the approval question back.
  7. On the approval question tap **Not now**, then on the next one press
     Back. **Expect:** Not now saves the other changes and approves
     nothing (no line under the address); Back saves nothing.
  8. Stop the front, change the port to 8444 and Save; Save again; start
     the front on 8444 and Save. **Expect:** while the first Save checks
     (up to 12 s), Save and the address, key and model fields are greyed
     out; then "Settings saved. Recap could not check the certificate of
     https://<IP>:8444, because it could not reach that address over
     https. …"; the
     second Save shows no notice; the third shows the approval question.
  9. On the phone, in Termux (`pkg install socat openssl-tool`): make a
     certificate as in S0.4 but with `-addext
     "subjectAltName=DNS:localhost,IP:127.0.0.1"`, serve it with `socat
     OPENSSL-LISTEN:8443,reuseaddr,fork,cert=cert.pem,key=key.pem,verify=0
     TCP:<IP>:11434`, save `https://localhost:8443/v1`, compare the
     fingerprint the question shows with the one `openssl` prints for
     this certificate (on the phone another app could hold the port at
     this first Save), approve, and summarise. Then stop it, serve another certificate on the same port,
     and summarise. **Expect:** the first summary works; the second is
     refused, and nothing reaches the second listener.
  10. Set `https://<IP>:8443/v1` again, with the front on 8443, and
      approve it; turn Local-only AI off, Save, and summarise.
      **Expect:** it works (the connection is made directly).
  11. A cloud https address with Local-only AI off, if you have one; a
      plain-http LAN address; the on-device engine; AI off. **Expect:**
      no new dialog and no delay at Save for the cloud address, and its
      requests work; the plain-http address behaves as in 5.F1, with the
      https sentence at the end of its notice; Save is unchanged for the
      other two.
  12. A host name in place of the IP (`https://<computer name>.local:8443/v1`,
      or a Tailscale name). **Expect:** Save shows no certificate
      question and makes no connection (nothing new in the front's
      terminal); a summary fails as before, since Android does not trust
      that certificate.
  13. Set a manual proxy on the Wi-Fi (any address with nothing running
      there) and summarise against the approved address. **Expect:** it
      works (a direct connection). Remove the proxy.
  14. Rotate while the approval question is open. **Expect:** the
      question goes, nothing is saved, and Save works again.
  15. With the approval in place, join the hotspot and summarise; then go
      home and summarise. **Expect:** away, "Couldn't reach the AI
      endpoint at <IP>."; at home it works with no new question.
  16. Approve a certificate made with `-days 1` and summarise two days
      later. **Expect:** note whether it still works (expected: yes) and
      tell Claude: the documents say nothing about an approved
      certificate's end date until this has been run.
  17. Tap Save with the server running. **Expect:** it returns within
      about a second.
  18. After the next internal-track upload, read Play's pre-launch
      report. **Expect:** no warning about an unsafe trust manager or host
      name verifier.
  Covers: SEC 6 (full).

- [ ] **5.F16 (+)** (10 min) One connection per request. On the computer
  run a plain-http front that prints what passes through it: `socat -v
  TCP-LISTEN:11435,reuseaddr,fork TCP:127.0.0.1:11434`. Save
  `http://<IP>:11435/v1` and confirm it on the home Wi-Fi. Summarise a
  long meeting ("team sync long"), and within 5 minutes ask a question
  under Ask this meeting; while that answer is still being written, join
  the hotspot (or, with a 100.x address, turn the VPN off). Then, if you
  have a cloud provider, summarise once with it and use Ask, an
  automatic title and Suggest speakers. Put the address of 5.F1 back.
  **Expect:** the front's output shows every request with
  "Connection: close" and "Accept-Encoding: identity", each on a
  connection of its own; the question reaches the server once only,
  nothing reaches the other network, and the phone shows a failure
  sentence for it. With the cloud provider, all four still work
  (3.23.0-beta1).
  Covers: SEC 7 (partial: one connection per request).
- [ ] **5.F17 (+)** (8 min) Automatic sending and an address not yet
  saved. Start with the address of 5.F1 saved, **Send automatically**
  answered for it and "Summarise after the meeting" on. Type another
  address (port 11437, say) in the field, without saving, and turn on
  "Name meetings from the transcript"; press Back and reopen Settings.
  Record a minute of speech and Finish. Then type the other address again
  and tap **Save settings**. Last, with the saved address in the field
  and no answer given for it, turn a switch on.
  **Expect:** no question at the switch for the unsaved address; after
  Back, Settings shows the saved address, and the meeting gets its
  automatic summary from it. The Save asks about the new address, naming
  it. With the saved address and no answer, the switch asks at once
  (3.23.0-beta1). Put the address of 5.F1 back.
  Covers: SEC 7 (partial: the switches).
- [ ] **5.F18 (+)** (15 min, with calendar access) In one Save, turn on
  "Suggest recording at meeting start" and set the address to
  `http://somename.invalid:11434/v1`. While "Settings saved. Recap could
  not look up …" shows, rotate the phone. Then make a calendar event
  starting about 10 minutes later, and wait without opening Settings
  again.
  **Expect:** the meeting nudge arrives at the event's start without
  another Save or a restart. Put the address of 5.F1 back and turn the
  nudges off again if you do not use them.
  Covers: SEC 7 (partial: Save re-arms reminders and nudges).
- [ ] **5.F19 (+)** (8 min, only where the router gives out private IPv6
  addresses, which begin with `fd`) An IPv6 address. Stop Ollama and start
  it with `OLLAMA_HOST=[::]:11434 ollama serve`; find the computer's `fd…`
  address (`ifconfig`, or `ip -6 addr` on Linux) and save
  `http://[<that address>]:11434/v1`. Summarise, join the hotspot and
  summarise, then go home and summarise again. Put the address of 5.F1
  back and start Ollama as in S0.4.
  **Expect:** "Use this address on this network?" at Save, as for an IPv4
  address; the server writes the first and the last summary, and on the
  hotspot nothing is sent (3.25.0-beta2).
  Covers: AISEND 5 (full).
- [ ] **5.F20 (+)** (10 min) The engine changed while a summary is being
  written. Import `team_sync_long.m4a` again, so that it has no summary,
  and summarise the new meeting with the server; while it works, open
  Settings and tap **On-device**. Then the other way round: summarise it
  in another style on the phone, and while that works set up **Private
  endpoint** again, with Save. Delete that meeting afterwards.
  **Expect:** the request already sent may still finish, and nothing more
  goes to the server. Where a request was still to come, the summary is
  made on the phone, headed "The AI settings were changed, so Recap
  stopped and sent nothing more."; a meeting that goes in one request gets
  the server's summary. The other summary is finished on the phone: Ollama's
  terminal shows no new line for it (3.25.0-beta2).
  Covers: AISEND 6 (full).

### 5.G Exports, copying and AI text (3 min core)

From 3.23.0-beta1 text from a meeting is written into Markdown exports so
that a notes app shows it as text: a backslash goes in front of what
would make an image, a link or an HTML tag. Code is not exempt: the same
backslashes go inside code spans and code blocks, whose fence lines are
left alone, so a diagram block can stop drawing, and a second wikilink
written straight after another gets one too. The backslash before "<"
needs a notes app that follows CommonMark (Obsidian does). Subtitle
cues, export file names, calendar names and titles, and automatic titles
are cleaned too (PD: calendar prefill), and text copied with the
selection toolbar from a summary, an Ask your library answer, the digest
or the brief is marked sensitive.

- [ ] **5.G1** Android 13 or later: in M1's summary (General minutes,
  shown since P1-12a) select a few words → **Copy**, then paste them into
  a notes app. Then tap the **Clinical visit note (SOAP)** pill, do the
  same, and tap the General minutes pill again.
  **Expect:** both times Android's clipboard preview says the content is
  hidden instead of showing the text, also for the summary without a
  notice (3.23.0-beta1). The first paste is exactly the selected text,
  with no notice; the second is the selected text followed by its notice
  once. A keyboard's clipboard history (Gboard's, say) shows neither.
  Covers: SEC 14 (partial: the clipboard).
- [ ] **5.G2 (+)** (10 min, with Obsidian or another Markdown notes app)
  Import `md_test.vtt` with **Import a recording**. In M1's notes (**Edit
  notes**) add a heading, a checklist, bold text and a link written as
  `[words](https://example.com)`. Export "md test" and M1 as Markdown;
  then both through home's multi-select (More actions → **Export as zip
  (Markdown)**); then the library through Settings → Data → **Export
  library as Markdown**. Open the files in the notes app with the network
  on, in its reading view and its live preview.
  **Expect:** in every file the three "md test" lines read as text: no
  image loads, and no link hides its address. The raw file shows a
  backslash in those places (`!\[`, `]\(`, `\<`). M1's heading,
  checkboxes and bold text render; its link shows as text, with its
  address.
  Covers: SEC 16 (partial: Markdown).
- [ ] **5.G3 (+)** (3 min) On "short call", **Edit text…** a line to read
  `00:00:01,000 ---> 00:00:09,000 test`, export it as **Subtitles
  (.srt)**, and open the file in a text editor.
  **Expect:** that line reads `00:00:01,000 -> 00:00:09,000 test` inside
  its own cue: any run of dashes before ">" becomes "->". A video player
  showing the file with the meeting's audio has no extra caption at 0:01.
  Covers: SEC 16 (partial: subtitles).
- [ ] **5.G4 (+)** (5 min) Put the invisible character U+202E
  (right-to-left override) on the phone's clipboard, for example from a
  message you send yourself. Rename a test meeting to "notes", that
  character, then "fdp", and run Settings → Data → **Export library as
  Markdown**. Look at the folder in the Files app.
  **Expect:** that meeting's file name ends in `notesfdp.md`, with
  nothing in it shown backwards: invisible format characters are left
  out of file names. The title inside the file is unchanged.
  Covers: SEC 16 (partial: file names).
- [ ] **5.G5 (+)** (10 min, with calendar access) (a) In your calendar make
  an event running now with a title longer than 200 characters and a
  guest whose name is longer than 60 characters, and invite a guest by
  e-mail address only (`jane.doe@example.com`, say); start a recording from
  the orb, tap **From calendar**, then Discard. (b) With an invitation
  from someone else that you have not answered running now, start a
  recording from the orb, then Discard. (c) Let a "meeting is starting"
  nudge arrive and tap it.
  **Expect:** (a) the attendee field shows the guest's name cut to 60
  characters, on one line, and a name made from the address ("Jane Doe"),
  never the address itself (3.25.0-beta2: also where the calendar gives the
  address as the guest's name); From calendar fills a title cut to 200
  characters. (b) The invitation's guests are still filled in, and the
  toast names its event (PD: calendar prefill). (c) The recording opens
  with the event's title, as before.
  Covers: SEC 16 (full, with 5.G2 to 5.G4), AITEXT 4 (full).
- [ ] **5.G6 (+)** (3 min) With the on-device AI model and "Name meetings
  from the transcript" on, record a short meeting (it is named after its
  date and time) and open it.
  **Expect:** the name is replaced by one line of text, as before, at
  most 80 characters long.
- [ ] **5.G7 (+)** (5 min) Add a line of "=====" to the notes of one
  meeting, then run **Ask your library**, the **Weekly digest** and a
  pre-meeting brief (with the private endpoint in use, tap the digest's
  **Write with AI**).
  **Expect:** answers still come back and still name meetings by title
  and date.

- [ ] **5.G8 (+)** (10 min, with Obsidian) Code, diagrams and wikilinks.
  In M1's notes (**Edit notes**) add: the line Use `` `List<String>` `` here
  (backticks included);
  a fenced block whose first line is three backticks and `html`, then
  `<div class="x">hi</div>`, then three backticks; three Mermaid blocks
  (three backticks and `mermaid`, then the lines below, then three
  backticks): (1) `classDiagram` and `A <|-- B`; (2) `flowchart LR`,
  `A[Label]:::hot --> B` and `classDef hot fill:#f96`; (3) `flowchart LR`
  and `A[Start] --> B[End]`; and the line `[[Alpha]][[Beta]] and
  [[Gamma]] [[Delta]]`. Export M1 as Markdown into an Obsidian vault, and
  again through the multi-select zip and Export library as Markdown.
  Open each in reading view and live preview.
  **Expect** (the documented behaviour): the inline code and the html
  block show a backslash before each "<", nothing is drawn as HTML, and
  the block is still a code block with its highlighting. Mermaid blocks
  1 and 2 show an error instead of a diagram (the raw file reads `A
  \<|-- B` and `A[Label]\:::hot`); block 3 draws. Alpha, Gamma and Delta
  are links, and the raw file shows `[[Alpha]]\[[Beta]]`. The same in
  every file. Record whether Beta is a link, and Obsidian's Mermaid
  version if blocks 1 or 2 draw anyway, so the docs can be adjusted.
  Covers: SEC 16 (partial: code, diagrams and wikilinks).
- [ ] **5.G9 (+)** (8 min) Other copies. On Android 13 or later, select
  and **Copy** a few words of an Ask your library answer, the weekly
  digest and a pre-meeting brief, and also of an answer under Ask this
  meeting and of the recording screen's Catch me up sheet. On a General
  minutes summary, select words and tap **Share**. On a phone with
  Android 12 or earlier, Copy from a summary and paste.
  **Expect:** the preview is hidden for the first three, and each paste
  matches the selection. The Ask this meeting answer and the Catch me up
  sheet use the system's own Copy and are not hidden (documented). Share
  opens the system share sheet with the selected text, as before. On
  Android 12 or earlier the paste is the selected text, with no error.
  Covers: SEC 14 (partial: other copies).

### 5.H Model files and downloads (core in other steps)

From 3.23.0-beta1 Recap checks which kind of model a downloaded on-device
AI file says it is, both when the download completes and before each
load, and stops any model download that grows past its catalogue size
plus 10 % or 16 MB, whichever is larger. From 3.25.0-beta3 it also
compares each file it has downloaded with the checksum its catalogue
holds (PD: model files). The core already downloads or loads Small Q and
Qwen 2.5 1.5B (S2.3, P0-4), Qwen 2.5 0.5B from the old build (S1.4), the
word re-timing model (P1-6), Whisper Small (P2-3, 7.G2), a speaker model
(7.G3) and Parakeet v3 (7.G4): none of those may stop with "Not the file
Recap expects. Update Recap, then try again", "The file is larger than
this model should be, so the download was stopped and what had arrived was
deleted" or "The file that arrived is not the model Recap expects, so it
was deleted".

- [ ] **5.H1 (+)** (45 min, mostly downloads of several GB) Settings →
  Summaries → **On-device** → **Manage AI models**: download, select and
  summarise with Gemma 3 1B, Gemma 4 E2B (or E2B QAT), Qwen 3.5 2B, and
  Llama 3.2 3B or Mistral 7B, one after another.
  **Expect:** each downloads, loads and writes a summary, with none of the
  messages above and no "The file for <model> is not the model Recap
  expects — delete it under “Manage AI models” in Settings and download it
  again". Select Qwen 2.5 1.5B again and delete the others (Storage →
  **Delete unused models**).
  Covers: SEC 17 (partial: one model of each kind).
- [ ] **5.H2 (+)** (10 min) Start the largest of those downloads again,
  turn airplane mode on half-way, turn it off, and tap the model again.
  **Expect:** it carries on from where it stopped, finishes and loads,
  with none of the messages above.
  Covers: SEC 17 (partial: a resumed download).
- [ ] **5.H3 (+)** (hours, and many GB) Download every other transcription,
  Parakeet/Nemotron and speaker model once, and delete them afterwards.
  **Expect:** each finishes, with none of the messages above.
  Covers: SEC 17 (partial: every model).

### 5.I Leftover files and the clean-up sweep (4 min core)

From 3.23.0-beta1 what cut-short work leaves behind is deleted: at the
source where it can be, and otherwise by a sweep at start-up and in the
daily job, which removes files that nothing on the phone refers to once
they are a day old, at most 16 a pass and one pass in 20 hours (PD:
leftover files). S1.6 is its release check, on the updated phone. Crash
reports are also removed at the first start once dated 30 days or more
before or after the phone's clock, and Report a bug asks before attaching
one.

- [ ] **5.I1** With nothing running, note Storage's "Meeting audio". Home →
  **Import a recording** → `team_sync_long.m4a`, and run `adb shell am
  force-stop com.recap.mobile` as soon as the import screen reads
  "Transcribing… 0%"; open Recap. (+) Repeat, but force-stop once the
  first lines appear in the meeting.
  **Expect:** no new "team sync long" meeting and no prompt for it, and
  "Meeting audio" back to the noted size: the cut-off copy is deleted at
  the next start (3.23.0-beta1). In the (+) repeat the meeting is kept
  with its audio, and "Resume interrupted work?" offers to carry on
  (**Discard**, or let it run).
  Covers: SEC 14 (partial: a direct import).
- [ ] **5.I2** Settings → **Report a bug** (P1-9 left a crash report): tap
  **Cancel**; again, **Don't attach**; again, **Attach**. Back out of the
  share sheet each time without sending.
  **Expect:** first "Attach the last crash report?" with "Recap saved a
  report on this phone on <date>. …", the date of P1-9's crash, and
  **Attach**, **Don't attach** and **Cancel** (3.23.0-beta1). Cancel
  shares nothing; Don't attach opens the share sheet with a "Recap bug
  report" whose draft has no crash part; Attach adds "--- Most recent
  crash (…) ---" at its end. With no crash report stored, as after W2's
  clean install, Report a bug opens the share sheet at once.
  Covers: SEC 14 (partial: Report a bug).
- [ ] **5.I3 (+)** (5 min) Discard with files. Note Storage's "Photos and
  attachments". Start a recording and try to reach the home list while it
  records: Back only sends Recap to the background (P1-5b), but **Import
  audio** on Recap's icon (7.R3), or a notification that opens a meeting,
  then Back, may get there. If it does, open the meeting being recorded,
  add a photo (Photos → **Gallery**) and a file (Files → **Attach
  file**), go back to the recording (the orb reads "Recording — tap to
  return"), and in its toolbar tap **Discard**. If no way works, note it.
  Either way, record again, take a photo with the recording screen's
  **Camera**, and Discard.
  **Expect:** "Discard this recording?" with "The recording, transcript
  and notes from this session will be lost, with any photos and files you
  attached to it. It is not kept in Recently deleted." (3.23.0-beta1).
  After **Discard** the meeting is gone, also from Recently deleted, and
  "Photos and attachments" is back to the noted size. (+) After a session
  of 30 minutes or more with several photos and files, Discard pauses the
  screen at most briefly, with no "not responding" dialog.
  Covers: SEC 14 (partial: Discard).
- [ ] **5.I4 (+)** (3 min) On "stereo 44k", ⋮ → **Remove audio (keep
  transcript)** → confirm, and run `adb shell am force-stop
  com.recap.mobile` right after; open Recap and the meeting.
  **Expect:** either the audio is still there and plays, or it is gone and
  "Meeting audio" dropped by its size; never a player that fails to open.
- [ ] **5.I5 (+)** (5 min) Settings → Transcription → "Keep meeting audio"
  off → **Save settings**. Record 2 minutes with live transcription off,
  Finish, and run `adb shell am force-stop com.recap.mobile` the moment its
  transcript notification says it is done; open Recap and wait a few
  seconds on home. Then record again, tap **Cancel** on its transcript
  notification part-way, and force-stop and reopen Recap twice. Turn
  "Keep meeting audio" back on and save.
  **Expect:** after the reopen the first recording's audio is gone: an
  interrupted removal is finished at the next start. The second, whose
  transcript did not finish, keeps its recording.
- [ ] **5.I6 (+)** (5 min) On a meeting, Files → **Attach file** → a large
  file from a cloud drive, and force-stop Recap while "Adding…" shows;
  open Recap. Attach it again, go back to home while "Adding…" shows, and
  open the meeting again after a minute. Then start attaching it
  to another meeting and, while it copies, go back and delete that
  meeting.
  **Expect:** after the force-stop nothing is attached and "Photos and
  attachments" did not grow; the second time the copy goes on without its
  screen, and the file is listed under its own name (3.25.0-beta2) and
  opens. Deleting during the copy gives no crash, "Couldn't attach that
  file." (or nothing, if the screen had closed), and no growth in
  "Photos and attachments". (+) With the phone filled as in 5.A6, attach a
  file larger than what is free: "Not enough free space to import this
  file. Free some space and try again. Nothing was kept.", with 100 MB
  still free and nothing attached (3.25.0-beta2).
  Covers: SEC 14 (partial: an attachment cut off), FILES 3 (full).
- [ ] **5.I7 (+)** (5 min) Start importing `team_sync_long.m4a`; while it
  runs, pick a large recording from a cloud drive with **Import a
  recording**, and force-stop Recap while that one is still being copied
  into the queue; open Recap.
  **Expect:** the queue does not show the second file, and "Meeting
  audio" does not include a part of it.

- [ ] **5.I8 (+)** (10 min) Erasing on a large library. With a few hundred
  meetings on the phone (`python3 make_meetings.py load-300.zip 300 600`
  of S0.5, restored, will do), delete about twenty of them and some
  meetings with recordings, photos and attachments; note Storage's
  totals; then in Recently deleted use **Delete permanently** on one and
  **Empty** for the rest. Delete the load-test meetings afterwards.
  **Expect:** Recently deleted updates within a second or two after each
  confirmation (it reads every meeting once to keep files another
  meeting names), and Storage's totals drop by the erased meetings'
  recordings, photos and attachments.
  Covers: SEC 14 (partial: erasing).

## 6. Changes of 3.24.0-beta1 (97 min core; release gates)

The three changes of 3.24.0-beta1. None of this section has run on a
phone, so it stays, as gates, for the 3.25.0-beta3 build, which carries
them all on the same engines (CI has built those with the NDK).
Their gates (marked **gate**) block any Play upload, whatever else
passes. Run 6.E on the main phone, which must have dot-product
instructions; 6.L only on a test phone or a test profile with the
generated library of S0.6, never on a phone with real meetings; and 6.M
on the main phone, with the extra phones its steps name where you have
them. Where a step compares with 3.23.0-beta1, take the 3.23.0-beta1
figures on the same phone before S1.2a, or on a second phone of the same
model, with `old323.apk` (S0.1).

### 6.E Engine upgrade: llama.cpp v1.1.1 and whisper.cpp 140136ef (45 min core, plus model downloads)

llama.cpp moves from v1.0.0 to v1.1.1, which fixes CVE-2026-133710, and
whisper.cpp from b5907 to master commit `140136ef`, so both keep one
ggml. ggml's ARM kernels, the Gemma 4 graph and the tokeniser changed
upstream: summaries and transcripts may differ a little from
3.23.0-beta1's, and speed may move either way. On a phone without dot
product, models now load with weight repacking off, keeping
3.23.0-beta1's memory layout. Phones: **P1**, the main phone (arm64 with
dot product and fp16, 8 GB or more); **P2** (+), a 12 GB or larger
flagship from 2025 or later, with SME2 if possible; **P3** (+), a phone
without dot product (Cortex-A53/A73 class). Keep terminal 2 of 1.4
running. The gates are P0-4, 6.E2, 6.E4 and 6.E5, on P1; both engine
digests are recorded and confirmed (RELEASE_BLOCKERS.md D).

- [ ] **6.E1** (1 min) After S1.4, or after S2.1's clean install, find
  the first `meetily_native` line.
  **Expect:** `loaded libmeetily_native_v82.so` on P1 (on a phone
  without dot product, `loaded libmeetily_native.so`), and no
  `UnsatisfiedLinkError`, `did not load` or `native engines
  unavailable`.
  Covers: ENGUP 1 (full, with S1.4).
- [ ] **6.E2 Gate: one model per architecture** (25 min, plus about
  7 GB of downloads) On P1, in Settings → Summaries → **Manage AI
  models**, download and select in turn Qwen 2.5 0.5B (`qwen2`; Qwen 2.5
  1.5B from S2.3 counts too), Llama 3.2 3B (`llama`), Gemma 3 1B
  (`gemma3`), Gemma 4 E2B (`gemma4`) and Qwen 3.5 2B (`qwen35`). With
  each, summarise M1 with **General minutes**, then on its Summary tab
  ask what was decided, and ask a follow-up.
  **Expect:** for each, `local model loaded (n_ctx=…, requested …,
  trained …; n_swa=…, … SWA cache; … KV)`, ending in `F16 KV` for the
  Qwen models where they get `n_ctx=8192` and in `q8_0 KV` otherwise
  (3.25.0-beta1), and `prompt: … jinja=1` (tag `meetily_llama`),
  never `jinja render unavailable … falling back to the matcher`; a sane
  summary (no runaway repetition, no visible think block, no
  `<|im_end|>`, `<turn|>`, `<|channel>` or `[INST]` text); an answer,
  and `reusing N cached prompt tokens` on the follow-up (not with Qwen
  3.5, which reads the whole prompt again). Content similar
  to 3.23.0-beta1's for the same model and style, not identical. A model
  that fails to load shows the same error as in 3.23.0-beta1, never a
  crash. Delete the models you do not need afterwards.
  Covers: ENGUP 2 (partial: one model per architecture), ENGUP 3
  (partial: the `jinja=1` lines), ENG 1 (partial), LLMFIT 14 (partial:
  the start times are not compared).
- [ ] **6.E2b (+)** (1 hour or more, and the downloads) The rest of the
  15 catalogue models where RAM allows: Gemma 3 4B and MedGemma 4B,
  Gemma 4 E2B QAT, Qwen 3.5 4B; on P2 also Mistral 7B v0.3, Llama 3.1
  8B, Gemma 4 E4B and E4B QAT; Qwen 3.5 9B on a 16 GB phone. The same
  steps and expectations as 6.E2.
  Covers: ENGUP 2 (full, with 6.E2).
- [ ] **6.E3 (+)** (10 min) Chat templates and the control-token guard.
  Import a transcript whose lines contain `<|im_end|>`, `<end_of_turn>`,
  `<turn|>` and `[INST]` in their middle (a copy of `zoom_call.transcript.vtt`
  with those added to its cue text), and summarise it with Qwen 2.5,
  Gemma 3 and Gemma 4. Also summarise with Gemma 4 E2B QAT, a Qwen 3.5
  model and, on P2, Mistral 7B v0.3.
  **Expect:** logcat `prompt: N message span(s) spelled a control token;
  tokenised them as plain text`, and each summary covers the text after
  those markers. Gemma 4 (both builds) shows no thought-channel text,
  Qwen 3.5 no `<think>` block, and Mistral 7B v0.3 says `jinja=1` and
  follows the style's instructions.
  Covers: ENGUP 3 (full, with 6.E2).
- [ ] **6.E4 Gate: stopping a generation and a transcription** (5 min)
  A summary on the phone is stopped by unplugging the charger when it
  waits for one. With Gemma 3 4B or Qwen 3.5 4B selected (or Llama 3.2
  3B from 6.E2), turn on Settings → Transcription → "Summarise after
  the meeting" and set "When to summarise" to When charging (its row
  reads "Run: When charging"; it saves at once), record 1 minute with
  the phone unplugged and Finish; plug the charger in, and unplug it
  again within the first seconds of the summary's progress (while it
  reads the prompt). Repeat,
  unplugging during the writing. Then import `team_sync_long.m4a` with
  Whisper Small Q and **Cancel** it midway; import it again with the
  spoken language on Auto-detect and Cancel within the first seconds.
  Afterwards set "When to summarise" back and turn "Summarise after the
  meeting" off again.
  **Expect:** each summary stops within about a second, with "Stopped —
  charger unplugged", no partial summary is saved, and logcat
  (`meetily_llama`) shows `generation was stopped`; the summary waits
  for the next charge. Each import stops promptly, with `whisper_full
  stopped on request` (tag `meetily_whisper`). No crash, and the app
  stays usable.
  Covers: ENGUP 4 (full on P1; P3's load time is 6.E9).
- [ ] **6.E5 Gate: each Whisper model** (14 min, plus about 2 GB of
  downloads) Cut a 2-minute clip (`ffmpeg -ss 120 -t 120 -i "$SRC" -vn
  -c:a aac -b:a 96k two_min.m4a`), push it, and import it once with each
  of the 9 Whisper models (pick the model in the import's model sheet):
  Tiny, Base, Small Q and Small, each English and multilingual, and
  Large v3 Turbo Q.
  **Expect:** each transcript has the same or nearly the same words as
  3.23.0-beta1's from the same model. Logcat shows `whisper_full: 2
  encoder pass(es)` on the first auto-language call of a file, then 1.
  Covers: ENGUP 5 (full).
- [ ] **6.E6 (+)** (5 min) Play one of those back with its transcript
  open; record 2 minutes with live transcription on and Whisper Base;
  import a Japanese or Chinese clip.
  **Expect:** the word highlight follows the words; live words appear
  as before; the CJK transcript has one record per character, never a
  single 28-second "word".
  Covers: ENGUP 6 (full).
- [ ] **6.E7 (+)** (5 min) With Settings → Transcription → "Skip silence
  with speech detection" on, import a file with long silences, with
  Whisper and with Parakeet.
  **Expect:** `VAD model loaded`, no `self-test failed` and no `speech
  gate off` (tag `meetily_vad`); the same transcript in a similar time
  as 3.23.0-beta1.
  Covers: ENGUP 7 (full).
- [ ] **6.E8 (+)** (10 min) KleidiAI and buffers on P1, and on P2 if you
  have it. Load in turn Qwen 2.5 0.5B, Gemma 3 1B, Qwen 3.5 2B and Gemma 4
  E2B QAT (a summary each), with `adb logcat -s meetily_ggml
  meetily_llama` running.
  **Expect:** `kleidiai: primary q8 kernel feature DOTPROD` or `I8MM`,
  and `kleidiai: SME disabled`, once per process. Every `… model buffer
  size = N MiB` line (`CPU_Mapped`, `CPU_REPACK`, `CPU_KLEIDIAI`) is
  identical to 3.23.0-beta1's for the same model. No `no dotprod: weight
  repacking off` line. On a phone that loads `libmeetily_native.so` but
  has dot product, the lines are identical too.
  Covers: ENGUP 8 (full).
- [ ] **6.E9 (+)** (15 min) On P3, a phone without dot product: load Qwen
  2.5 0.5B and Gemma 3 1B (and Gemma 4 E2B QAT if RAM allows), timing
  each from the tap to `local model loaded`, and summarise M1-sized
  meetings with them; transcribe with Whisper Base.
  **Expect:** before each load, `no dotprod: weight repacking off,
  weights stay in the file mapping` (tag `meetily_llama`); no
  `CPU_REPACK model buffer size` line; buffer lines and load times like
  3.23.0-beta1's; the summaries and the transcript complete without a
  low-memory kill (`lowmemorykiller` or `am_kill` in logcat). Without
  such a phone this stays unverified: say so in the sign-off.
  Covers: ENGUP 9 (full).
- [ ] **6.E10 (+)** (1 hour) Memory and speed against 3.23.0-beta1, same
  phone, meeting, model and style, in airplane mode, charged, screen on:
  Qwen 2.5 1.5B and Gemma 4 E2B QAT on P1, Llama 3.1 8B on P2. Run
  `while true; do adb shell dumpsys meminfo com.recap.mobile | grep
  'TOTAL PSS'; sleep 1; done` from the tap to the end. Also time a
  Whisper Small Q import of a 10-minute file, and on P2 summarise a
  30-minute meeting with Gemma 4 E4B.
  **Expect:** time to the first word, total time, tokens/s if shown and
  peak PSS within 15% (time) and 10% (PSS) of 3.23.0-beta1's; flag
  anything beyond. From 3.25.0-beta1 Qwen 2.5 1.5B keeps about 105 MB
  more attention cache on purpose, and its prompt can be longer: compare
  the time by prompt size too (7.A2). No low-memory kill on P2.
  Covers: ENGUP 10 (full).

### 6.L Large library (30 min core, on a test phone or test profile only)

The home list now holds a small card per meeting, read again only when
its file changed and kept between runs in the app's cache storage; the
home search keeps meeting text within a quarter of the app's memory and
reads the rest from the files; whole-library features read one meeting
at a time. The measuring tool is `adb logcat -s MainActivity`: one line
per home-list load, `library: N meetings, R read, S too large, T ms` (R
is how many meeting files that load read, S how many it left out for
their size). Nothing here was measured on a phone; a desktop JVM listed
3,000 hour-long meetings in 3.8 s the first time, 36 to 40 ms after
that, and 105 ms from the cache file after a restart. Gates: 6.L1,
6.L2, 6.L4, 6.L5 and 6.L9, and 6.L7 where a phone with an app heap of
128 MB or less is at hand. Run 6.L2 first: it uninstalls Recap to
install 3.23.0-beta1, which deletes everything Recap holds there,
including the library 6.L0 restores. Run it only on a phone with no
real meetings in any profile: an app is installed once for all of a
phone's users, so `adb uninstall` removes Recap, with its meetings,
from every profile, and 3.23.0-beta1 cannot be installed for one
profile alone.

- [ ] **6.L0** (5 min, plus the restore) On the test phone or test
  profile, run `adb shell getprop dalvik.vm.heapgrowthlimit` and note the
  app heap (256 MB or less is the case to test; one with 512 MB to
  compare, if you have it). `adb push ~/recap-test/library.zip
  /sdcard/Download/RecapTest/`, then Settings → Data → **Restore** →
  `library.zip`, answer the plain-zip question, and wait.
  **Expect:** the restore reports the meetings it added (3,020 with
  S0.6's command); note anything else it says. Back on home the list
  appears, with the count line matching.
  Covers: setup.
- [ ] **6.L1 Gate: first and later loads** (4 min) Force-stop Recap,
  clear its cache (Settings → Apps → Recap → Storage → **Clear cache**)
  and open it. Then press Home and return. Then force-stop and open
  again, with the cache kept.
  **Expect:** first, a line with R equal to N (every file read) and a T
  of seconds; after Home and back, `0 read` and T in tens of
  milliseconds; after the force-stop, `0 read` (or a few: meetings saved
  in the 2 s before the last list) and a short T. "N meetings" on the
  count line equals the number of meetings each time, and no meeting is
  missing or empty.
  Covers: BIGLIB 1 (full).
- [ ] **6.L2 Gate: the same list across the update** (6 min; run it
  before 6.L0, since it reinstalls Recap) S1.4 checks this on a small
  library; here on a larger one that 3.23.0-beta1 can still list. On the
  test phone: `python3 android/scripts/make_test_backup.py
  --hours 300 --captions 0 --seed 7 ~/recap-test/small.zip` (its own
  seed, so that none of its meetings is also in `library.zip`), push
  it, `adb uninstall com.recap.mobile; adb install old323.apk`, restore
  `small.zip`, and note
  the first 20 rows (title, date, lines, speakers, "Summary ready",
  tags, star) and the count. Then `adb install -r meetily-android.apk`
  and open Recap.
  **Expect:** the same 20 rows in the same order, and the same count.
  The first line after the update has R equal to N: the cache belongs
  to the build.
  Covers: BIGLIB 2 (full, with S1.4).
- [ ] **6.L3** (3 min) Star a meeting from the list; rename one on its
  page and come back; tag three with multi-select; summarise one; record
  a short meeting and come back during and after it.
  **Expect:** each row shows its change on return, and each line says
  `1 read` or a few.
  Covers: BIGLIB 3 (partial: no unfinished transcript continued).
- [ ] **6.L4 Gate: search** (3 min) Open a meeting from far down the list
  and note a word from its transcript that the newest meetings do not
  have; search for it from home. Then type a longer query fast, letter by
  letter. Meanwhile run `adb shell dumpsys meminfo com.recap.mobile |
  grep -E 'Java Heap|TOTAL'`.
  **Expect:** the right meetings with their quoted line; tapping one
  opens it at that line. A query may take seconds on this library: the
  count line reads "Searching…" after a moment, then "n of N meetings
  match". Typing fast shows only the last query's results. The Java heap
  stays well under the heap you noted.
  Covers: BIGLIB 4 (full).
- [ ] **6.L5 Gate: search after a rotation** (4 min) Open the app and wait
  for the list; rotate, or switch dark mode, and type a word at once;
  note how long "Searching…" shows. Force-stop, open, and type at once.
  Then wait about 30 s after the list appears and search again.
  **Expect:** no crash, the same results each time. On the
  3,000-meeting library a search may still take seconds after the wait
  (it is larger than a quarter of the heap; PD: large libraries). (+)
  Repeat on a library that fits a quarter of the heap: restore
  `make_test_backup.py --hours 100 --captions 0 ~/recap-test/fits.zip`
  on a test phone or test profile with no other meetings (a restore
  adds to the library and never removes meetings, so use a second test
  profile, or do this after 6.L16); there the search after the 30 s
  wait answers at once.
  Covers: BIGLIB 5 (full).
- [ ] **6.L6 (+)** (2 min) Clear the cache, open the app and type a query
  before the list appears.
  **Expect:** no crash; the results appear once the list does.
  Covers: BIGLIB 6 (full).
- [ ] **6.L7 Gate where such a phone is at hand** (12 min, plus the
  restore) On a phone with an app heap of 128 MB or less, restore
  `make_test_backup.py --hours 0 --captions 20`, then a meeting with a
  reminder 15 minutes ahead (`python3 make_reminders.py due.zip "Due" 1 15
  1`, from S0.5), and open the app three times as in 6.L1. At the last
  start type a word into the search at once, while the list is still
  loading. On a phone with an 80 MB heap, do the same. (From 3.25.0-beta2
  the list also leaves out a meeting whose content would take too much of
  the app's memory, and reads long meeting files one after the other, so
  this step matters for that release too.)
  **Expect:** no crash; the search may show "Searching…" for seconds and
  then answers; and the reminder "Due 1" arrives 15 minutes after you made
  its file. At 96 to 128 MB, every meeting is listed, with the same N
  and `0 too large` at every load. At 80 MB, the caption-sized meetings
  are counted as too large and missing from the list (PD: large
  libraries): check that the count matches, and that Ask your library
  and Follow-ups still reach those meetings.
  Covers: BIGLIB 7 (full).
- [ ] **6.L8 (+)** (5 min) Android 14 or later, with the library of
  6.L5's (+) part, which fits a quarter of the heap: wait about 30 s
  after the list appears and search once (at once). Then press Home
  and wait more than 60 s, or open another app, or on a debuggable
  build run `adb shell am send-trim-memory
  com.recap.mobile BACKGROUND`. Return, wait about 30 s and search again.
  **Expect:** the same results, at once; a search right after the
  return may show "Searching…" briefly. On Android 13 or older, Home and
  back within a few minutes without memory pressure does not slow the
  next search.
  Covers: BIGLIB 8 (full).
- [ ] **6.L9 Gate: restore** (5 min) Rename one of the meetings you
  noted in 6.L2 and note its new title. Then Settings → Data →
  **Restore** → `small.zip` from 6.L2, and choose to replace the
  meetings already on the phone when it asks. On a debuggable build,
  run `adb shell run-as com.recap.mobile ls -l cache/` as soon as the
  restore starts.
  **Expect:** the home list shows the restored meetings' titles and
  dates, not the replaced ones (the renamed meeting has its title from
  6.L2 again), with R equal to N on the first line after the restore.
  `ls` shows no `library-cards` or `library-cards.tmp`.
  Covers: BIGLIB 9 (full).
- [ ] **6.L10 (+)** (5 min) Right after a cold start on the large library,
  while the leftover sweep runs, delete two meetings from the list and
  restore one from Recently deleted; run `adb logcat -s OrphanSweep`.
  Then Delete permanently a meeting with a distinctive title, and on a
  debuggable build run `adb shell run-as com.recap.mobile grep -c '<that
  title>' cache/library-cards`.
  **Expect:** neither the delete nor the restore waits several seconds;
  no "skipped: a meeting could not be read" for that pass, unless a
  meeting file is damaged or a recording was discarded meanwhile; the
  `grep` prints 0 at once.
  Covers: BIGLIB 10 (full).
- [ ] **6.L11 (+)** (20 min) Share 40 to 50 of S0.6's `cap_NN.vtt` files
  to Recap, one per share (a share takes at most 200,000 lines), so they
  are all from the same week. Open the home menu's weekly digest ("Your
  week"), ask Ask your library a question, open a pre-meeting brief for
  a series, Follow-ups, Storage, and run **Review clean-up**.
  **Expect:** each completes and counts every meeting, with no crash;
  the digest's text matches 3.23.0-beta1's on a library small enough for
  both. On a small-heap phone note whether Ask quotes fewer than four
  meetings (PD: large libraries).
  Covers: BIGLIB 14 (full).
- [ ] **6.L12 (+)** (5 min, debuggable build) Start a recording titled
  "Zebra check", pause it, go to the home list until its row shows, and
  come back a few seconds later, until `adb shell run-as com.recap.mobile
  grep -c 'Zebra check' cache/library-cards` prints 1. Discard the
  recording from its screen and run the command at once, without opening
  the home list.
  **Expect:** 0. An import that fails (a text file renamed to `.m4a`)
  and shows its meeting on the list first leaves no title behind either.
  Covers: BIGLIB 11 (full).
- [ ] **6.L13 (+)** (3 min) Clear the cache and open the app on the large
  library; while the list loads, open the app again from a notification
  that opens the home screen (the playback notification of a meeting
  played earlier), and type a word at once in the new screen.
  **Expect:** "Searching…" may show, then the results, without waiting
  for the older screen's background read.
  Covers: BIGLIB 12 (full).
- [ ] **6.L14 (+)** (5 min) On a phone with an app heap of 128 MB or less,
  with some `cap_NN.vtt` imports: start the app and, in its first 30 s or
  so, open a caption meeting and ask Ask your library a question; then
  search for a word only a caption import has, and then for another word.
  **Expect:** neither the meeting nor Ask stalls; the first search may
  show "Searching…" for seconds (the background read leaves those files
  to the searches); the second is faster if the caption meetings fit a
  quarter of the heap.
  Covers: BIGLIB 13 (full).
- [ ] **6.L15 (+)** (2 min) Clear Recap's cache by hand (or fill the phone
  until Android clears app caches) and open the app twice.
  **Expect:** the first start lists every meeting, with R equal to N
  once and slower; the next start is fast again.
  Covers: BIGLIB 15 (full).
- [ ] **6.L16** When done, remove the test library: delete the test
  profile, or uninstall Recap on the test phone (`adb uninstall
  com.recap.mobile`; this deletes everything Recap held there), then
  reinstall it for the next steps.
  Covers: clean-up.

### 6.M Microphone off during a pause (22 min core)

On the on-device engine, Pause now stops the microphone and Resume
starts it again, so Android's microphone indicator (Android 12 and later)
goes off during a pause. A failed restart is tried three times, 300 ms
apart; then the recording stays paused and the recording screen says
"Could not resume: the microphone is not available. Still paused. Tap
Resume to try again, or Finish to save what was recorded." (the
notification gives no reason). Device audio and the speech-service
engine pause as before. Marking the capture privacy-sensitive was
deferred (PD: the privacy-sensitive microphone), so nothing here tests
it. Use the on-device engine with live transcription off unless a step
says otherwise, note the time of each tap, and keep terminal 1 running.
Gates: 6.M1, 6.M3 and 6.M7. Extra phones, where you have them: an
Android 12 to 14 phone from another maker (Samsung if possible), an
Android 11 one, and an Android 8 or 9 one (extra A's phone).

- [ ] **6.M1 Gate: the indicator** (3 min, Android 12 and later) Start a
  recording; look for the green microphone dot. Tap **Pause** on the
  recording screen, wait 5 s and pull down Quick Settings; tap
  **Resume**. Then open Settings → Security & privacy → Privacy
  dashboard → Microphone (names vary). Repeat with live transcription
  on.
  **Expect:** the dot goes off within a few seconds of Pause, and the
  privacy chip no longer lists Recap; Resume brings the dot back.
  Recap's microphone use shows as separate periods.
  Covers: MICOFF 1 (full on this phone; the other phones are (+)).
- [ ] **6.M2** (3 min) Say "one two three", tap Pause, say "secret words"
  for 10 s, tap Resume, wait about half a second, say "four five six",
  Finish, and let the transcript be made. Then record again and say
  "four" at the very moment you tap Resume.
  **Expect:** playback has "three" complete, no "secret words", and
  "four" complete; the transcript has no paused words; the meeting's
  length is the recorded time only. With live transcription on, "one two
  three" appears soon after Pause. Note whether the "four" said with the
  tap is cut at its start: if it is, report it (the cure is to stop the
  microphone only after about 2 s of pause; PD: the microphone during a
  pause).
  Covers: MICOFF 2 (full).
- [ ] **6.M3 Gate: Resume from the notification in the background** (5
  min; also on Android 11 and 16 where you can) Start a recording, press
  Home and wait 30 s. Tap **Pause** in the notification, lock the phone
  for 2 minutes, unlock, tap **Resume** in the notification without
  opening Recap, speak for 20 s, and **Finish** from the notification.
  On Android 16 do it once more from the Live Update.
  **Expect:** the dot goes off at Pause and comes back at Resume; the
  recording has the speech after Resume, not silence; no "No sound
  reaching the microphone". On a locked Android 12 or later phone,
  Resume asks for the unlock first, then resumes.
  Covers: MICOFF 3 (full).
- [ ] **6.M4** (1 min) With a paused recording and another app on screen,
  tap the Quick Settings tile, then **Resume**.
  **Expect:** the recording screen opens, paused; Resume records again,
  with the dot on.
  Covers: MICOFF 4 (full).
- [ ] **6.M5 (+)** (30 minutes, and once 2 hours) Pause, turn the screen
  off and leave the phone unplugged; then Resume from the notification,
  speak and Finish.
  **Expect:** the speech after Resume is recorded, the clock leaves out
  the pause, and no "Recording stopped".
  Covers: MICOFF 5 (full).
- [ ] **6.M6** (3 min core) Do 20 Pause and Resume cycles about 2 s apart,
  then Finish. (+) Then, with live transcription off, record again: 10
  cycles about 2 s apart, then tap **Mark moment** (or the star) as you
  start saying a distinctive word early in a long sentence; Finish and
  let the transcript be made.
  **Expect:** no crash, no "Recording stopped", no "Could not resume";
  the file plays to the end, its length is the sum of the recorded
  parts, and the timer never steps back by more than a second after a
  Resume. (+) The starred line holds that word; a star on the next line
  is acceptable if the word ended up near the end of its line (a small
  drift per pause is known; PD: the microphone during a pause). Report
  it if the star is two or more lines later.
  Covers: MICOFF 6 (full with the (+) part).
- [ ] **6.M7 Gate: Finish while paused** (4 min) Pause, wait 10 s, and
  tap **Finish** on the screen. Again with live transcription on. Again
  with Finish from the notification and Recap in the background. Once
  more by swiping Recap away in Recents while paused.
  **Expect:** "Saving" lasts about as long as from a running recording
  (not 15 s), the meeting opens (or, from the background, is in the
  list), and the audio ends at the pause; with live transcription on, the
  last line before the pause is in the transcript.
  Covers: MICOFF 7 (full).
- [ ] **6.M8** (1 min) Pause, then **Discard**.
  **Expect:** no crash, no dot, and the meeting is gone.
  Covers: MICOFF 8 (full).
- [ ] **6.M9 (+)** (10 min) (a) With a Bluetooth headset with a
  microphone connected, record, Pause and Resume; tap the phone's
  microphone, then the headset's, and listen. (b) During a pause, take a
  phone call on the headset, hang up, Resume. (c) Choose a USB microphone
  in Settings, record, Pause, unplug it and plug it back in, Resume, and
  tap it. (d) The same with a wired headset.
  **Expect:** (a) Recap records the phone's microphone throughout. (b)
  Recording continues from the phone's microphone, and the headset plays
  media normally afterwards. (c), (d) recording continues from the
  external microphone.
  Covers: MICOFF 9 (full).
- [ ] **6.M10 (+)** (5 min; also on Android 8 or 9) Pause, take a cellular
  call, hang up, Resume. Then Pause, take a call, and Resume during it.
  **Expect:** after the first call recording continues. Resuming during
  the call on Android 10 and later resumes but records silence ("No sound
  reaching the microphone" after 45 s); the call is unaffected and sound
  comes back after it. On Android 8 and 9 either the same, or "Could not
  resume: the microphone is not available…", still paused, and Resume
  after the call works. A hang, "Recording stopped" or a lost earlier
  part is a failure.
  Covers: MICOFF 10 (full).
- [ ] **6.M11 (+)** (5 min; also on Android 8 or 9) Pause Recap, start
  recording in a voice recorder app, go back to Recap and Resume. On
  Android 8 or 9 also tap Resume in the notification with Recap in the
  background.
  **Expect:** Android 10 and later: Recap records, and the other app gets
  silence while both are in the background; if the other app is on
  screen it keeps the microphone, and Recap records silence and warns
  after 45 s. Android 8 and 9: "Could not resume…", still paused, and
  Resume after stopping the other app works; from the notification the
  button goes back to Resume about a second later with no reason there,
  and the recording screen shows the message.
  Covers: MICOFF 11 (full).
- [ ] **6.M12 (+)** (2 min, Android 12 and later) During a pause, turn
  microphone access off in Quick Settings, then tap Resume. Turn it on
  again afterwards.
  **Expect:** either silence and the 45-second "No sound reaching the
  microphone" warning, or Android's prompt to unblock the microphone; no
  crash, and no repeating "Could not resume".
  Covers: MICOFF 12 (full).
- [ ] **6.M13 (+)** (3 min, Android 10 and later) In a device-audio
  session play a video, Pause for 10 s while it plays, Resume, Finish.
  **Expect:** no paused part in the audio; the screen-capture indicator
  stays on during the pause (expected); no microphone dot at any time.
  On Android 15 and later, locking the screen still ends the session as
  before.
  Covers: MICOFF 13 (full).
- [ ] **6.M14 (+)** (2 min) With the Android speech service engine, Pause
  and Resume.
  **Expect:** the recognizer stops and restarts, as in 3.23.0-beta1.
  Covers: MICOFF 14 (full).
- [ ] **6.M15** (2 min, Android 12 and later) Pause a Recap recording,
  record a voice note in a messaging app (or a voice recorder) and play
  it back, then Resume Recap.
  **Expect:** the note has sound, and while Recap is paused the
  microphone indicator and privacy chip show only the other app; after
  Resume, Recap records again.
  Covers: MICOFF 15 (full).
- [ ] **6.M16 (+)** (15 min, on extra A's phone and an Android 11 one) Run
  6.M2, 6.M6 and 6.M7 there; while paused run `adb shell dumpsys
  media.audio_policy` (there is no indicator before Android 12).
  **Expect:** as in those steps; where the dump lists record clients,
  no Recap client is active while paused.
  Covers: MICOFF 16 (full).
- [ ] **6.M17 (+)** (6 min) Settings → Transcription → **Capture tuning**
  "Far-field", then "Raw": run 6.M2 and the first part of 6.M6 with each.
  **Expect:** as in those steps.
  Covers: MICOFF 17 (full).
- [ ] **6.M18 (+) Known issue, informational, not a gate** (5 min) With
  the tuning on "Far-field" (the default), start a recording, then a VoIP call with
  another person (WhatsApp, Google Meet or Teams), with Recap's
  recording screen on top. During the call run `adb shell dumpsys audio |
  grep -i 'mode owner'`.
  **Expect:** nothing to pass or fail: note whether the other side hears
  you, the Android version, the app, and the mode owner's uid (1000
  means a call Android's telecom service manages). This is older than
  3.24.0-beta1 (README, Notes and limitations) and feeds the call-aware
  follow-up.
  Covers: MICOFF 18 (full).

## 7. Changes of 3.25.0 (146 min core; release gates)

7.R to 7.L are the four parts of 3.25.0-beta1: a recording that says when
its audio cannot be saved, a recording screen that may turn off, on-device
AI that counts its prompts and reads faster, and lists and background
starts that cost less. 7.F is what 3.25.0-beta2 adds and 7.G what
3.25.0-beta3 adds, as far as no earlier step has it. None of this has run
on a phone. The gates (marked **gate**) block any Play upload, whatever
else passes. Use the main phone, on Wi-Fi, with app lock off; 7.S2 needs
Android 15 or later, and 7.A1 to 7.A4 a phone with 6 GB of RAM or more.

### 7.R Recording that says when it cannot save (28 min core)

Until 3.24.0-beta1 a recording whose audio could not be written went on
showing "Recording" and could end as an empty meeting. Now a failed
encoder is replaced, and when the audio really cannot be saved, a
recording without live words stops and says why, and one with live words
goes on without audio. The part that drives the phone's audio encoder was
moved to another class, so an ordinary recording (7.R1) is a check of its
own. Use the default settings (Transcribe live off) unless a step says
otherwise. To fill the storage and free it again:

```bash
adb shell df -k /data                     # the Available column, in KB
adb shell dd if=/dev/zero of=/sdcard/Download/fill.bin bs=1048576 count=<free MB minus the MB to leave>
adb shell dd if=/dev/zero of=/sdcard/Download/fill2.bin bs=1048576 count=100000   # fills the rest, then fails: expected
adb shell rm -f /sdcard/Download/fill.bin /sdcard/Download/fill2.bin              # frees it all
```

Run `df` again after each fill: Android may clear app caches meanwhile,
which moves the figure. These commands were not tried here. Gates: 7.R1
to 7.R4.

- [ ] **7.R1 Gate: an ordinary recording, with 7.S1** (12 min) Set the
  phone's screen timeout to 30 seconds. Tap the orb and put the phone
  down where it hears speech, without touching it, for 10 minutes. Then
  wake and unlock it, **Pause**, wait a minute, **Resume**, speak for 20
  seconds and **Finish**.
  **Expect:** the audio plays from start to end with no gap or click; its
  length is the time recorded without the pause; the waveform shows; and
  the transcript is made by itself. 7.S1's expectations hold too.
  Covers: RECSAFE 1 (full), SCREEN 1 (full).
- [ ] **7.R2 Gate: a nearly full phone** (5 min) Fill the storage until
  about 40 MB are free, start a recording and pull down the shade. Fill
  it further, to about 20 MB, and wait up to a minute. Then free it all,
  wait up to a minute, and fill it to about 20 MB again. Leave the
  recording running for 7.R3.
  **Expect:** at the start "Recording. This phone is low on free space,
  so a long meeting may not fit." on the status line and "Recording —
  free space is low" in the notification; at 20 MB "Recording, but this
  phone is almost full. Free up some space soon, or the audio will stop
  being saved." and "Recording — this phone is almost full, free up some
  space"; once the space is free, plain "Recording" again; then the
  warning again. The recording goes on throughout.
  Covers: RECSAFE 2 (full), RECSAFE 5 (full).
- [ ] **7.R3 Gate: the phone fills up while recording** (5 min) Go on
  from 7.R2 and fill the rest (`fill2.bin`). When the recording has
  stopped, change the meeting's title and type a note. To see Recap's
  home screen, press Home, long-press Recap's icon → **Import audio** and
  close the file picker. Tap the orb to return, free the space and tap
  **Finish**.
  **Expect:** within about 10 seconds "Recording stopped: this phone's
  storage is full. What was recorded so far is kept. Free up some space,
  then tap Finish to save it."; the clock has stopped, the microphone
  indicator is off (Android 12 and later), only Finish is left, and the
  notification reads "Recording stopped: storage full — tap Finish to
  save"; the orb's caption is "Recording stopped — tap to return", and
  tapping it shows the stopped recording, not a new one. After Finish
  the meeting opens with the new title and the note, its audio plays to
  within about a second of the stop, and it is transcribed.
  Covers: RECSAFE 3 (full).
- [ ] **7.R4 Gate: a start refused** (2 min) Fill the storage until less
  than 10 MB are free and tap the orb. Tap **OK**, look at the list and
  the shade, free the space and record for 10 seconds.
  **Expect:** a dialog "Not recording": "There is not enough free space
  on this phone to record a meeting. Free up some space, then start
  again." OK goes back; there is no new meeting, no recording
  notification and no microphone indicator. The second recording works.
  Covers: RECSAFE 4 (full).
- [ ] **7.R5** (4 min) Note Meeting audio in Settings → Data → **Storage
  and clean-up**. Tap the orb and **Discard** as fast as you can, five
  times, and open Storage again. Then record for a minute, Discard,
  start another recording at once, speak for 20 seconds and Finish.
  **Expect:** no meeting from the discarded ones, and the same Meeting
  audio figure after the first five; the last recording plays and is
  transcribed.
  Covers: RECSAFE 7 (partial: no look into the recordings folder, which
  needs a debuggable build).
- [ ] **7.R6 (+)** (8 min) Live words on a full phone: with "Transcribe
  live" and "Keep meeting audio" on, start a recording, speak, and fill
  the storage completely. Speak on for a minute. Then go to the home
  screen as in 7.R3, open another meeting that has audio, and run the
  `fill2.bin` command again (Android may have cleared app caches
  meanwhile, and the removal would then go through). Tap ⋮ → **Remove
  audio (keep transcript)** and confirm. Press Home, free the space, come
  back to that page through the app switcher (Recap's icon would open a
  new home list over it), close it and open the meeting again. Go back to
  the home list, tap the orb to return, speak again and Finish. Turn
  "Transcribe live" off again.
  **Expect:** the status line says that the audio is not being saved and
  the live words go on ("This phone's storage is full, so the audio is
  not being saved. …"), and the notification "The audio is not being
  saved — only the live words go on"; new lines keep coming; after Finish
  every line is there, the audio plays up to the point where it stopped,
  and no automatic transcript replaces the lines. The other meeting says
  "Couldn't save this meeting, so its audio stays. Free up a little space,
  then try again.", and its audio still plays at the end.
  Covers: RECSAFE 6 (full).
- [ ] **7.R7 (+)** (5 min) 7.R2 and 7.R3 with TalkBack on.
  **Expect:** each warning, and the stop, is read out once.
  Covers: RECSAFE 8 (full).

### 7.S The recording screen may turn off (10 min core)

The recording screen used to keep the display on for the whole meeting.
Now it does so only while words are arriving, and for device audio, whose
capture a locked screen ends on Android 15 and later. Keep the phone's
screen timeout at 30 seconds, and put it back afterwards. Gates: 7.S1
(with 7.R1) and 7.S2.

- [ ] **7.S1 Gate: a default recording** (no extra time: run with 7.R1)
  **Expect:** the note under the clock begins "Recording audio, also
  while the screen is off."; the screen turns off by itself after about
  30 seconds and stays off; and the recording has the whole 10 minutes.
  Covers: SCREEN 1 (full).
- [ ] **7.S2 Gate: device audio, Android 15 or later** (8 min) Long-press
  the orb → **Device audio — webinars & videos**, consent, and stay on
  Recap's recording screen. Do not touch the phone for 3 minutes; tap
  **Pause** and wait 2 more; then **Resume**. Press Home, open the
  recording screen from the notification, and wait 2 minutes more.
  Finish.
  **Expect:** the screen stays on all the time the recording screen is in
  front, paused too, and "Device audio stopped" never shows. The note
  under the clock begins "Recording device audio." and says nothing about
  the screen, also after coming back from the notification.
  Covers: SCREEN 2 (full).
- [ ] **7.S3** (2 min) During a default recording let the screen turn off,
  then wake the phone without unlocking it. On the lock screen tap **Mark
  moment**, then **Pause** and unlock, then **Finish**.
  **Expect:** "Marked at …" without an unlock; Pause and Finish ask for
  the unlock first on Android 12 and later (earlier versions say "Unlock
  your phone to do that").
  Covers: SCREEN 4 (full).
- [ ] **7.S4 (+)** (3 min) With "Transcribe live" on and the recording
  screen in front, record for a minute without touching the phone, Pause
  and wait, then wake it, Resume and wait a minute.
  **Expect:** the screen stays on while recording, turns off by itself
  after Pause, and stays on again after Resume.
  Covers: SCREEN 3 (full).
- [ ] **7.S5 (+)** (3 min) With app lock on, let the screen turn off
  during a recording for more than a minute, then unlock the phone.
  **Expect:** Recap's lock screen first, then the recording screen with
  the right clock, notes and title.
  Covers: SCREEN 5 (full).
- [ ] **7.S6 (+)** (2 min) Set Android's font size to its largest, on a
  small phone if you have one, and start a default recording.
  **Expect:** the whole note under the clock can be read, and the notes
  field is still on the screen. Put the font size back.
  Covers: SCREEN 7 (full, on a small phone).

### 7.A On-device AI (38 min core)

A prompt is counted with the model's own tokeniser and sent whole when it
fits; when it does not, at most about a tenth of the transcript is left
out, and beyond that the meeting is condensed in sections. The small Qwen
models keep an uncompressed attention cache where they fit comfortably,
the model waits up to 5 minutes while the screen that asked is in front,
and a question that got no answer is no longer sent as one. The speed
figures so far are from a desktop processor. Keep `adb logcat -s
meetily_llama meetily_ggml` running. Gates: 7.A1 to 7.A4, with Qwen 2.5
1.5B on a phone with 6 GB of RAM or more.

- [ ] **7.A1 Gate: a whole meeting of 25 minutes** (8 min) Summarise
  "team sync long" (25 minutes) with **General minutes**. Note one thing
  said around its middle beforehand.
  **Expect:** `local model loaded (n_ctx=8192, …; F16 KV)`,
  `llama_kv_cache: size = 224.00 MiB` (tag `meetily_ggml`), no `dropping
  … tokens from the middle`, no crash and no low-memory kill, and a
  summary that has the thing you noted, or something close to it in the
  meeting. If the progress counts sections, the text was too long for one
  pass (more than about half an hour of talk): use a shorter recording.
  Covers: LLMFIT 1 (full), CTX 1 (partial: one meeting, one model).
- [ ] **7.A2 Gate: the time against 3.24.0-beta1** (15 min in all, half of
  it in S1.2a, while that build is installed, or on a second phone of the
  same model with `old324.apk`) Import `team_sync_long.m4a`, download Qwen
  2.5 1.5B and summarise the meeting with General minutes on both builds,
  in airplane mode, charged, with the screen on; note the time from the tap
  to the finished summary and the largest size in the `prompt:` lines,
  which is in bytes.
  **Expect:** clearly less time for the same amount of prompt on the new
  build (on a desktop processor a long prompt was read 1.5 to 2
  times as fast). Its prompt may be longer, since nothing is cut any
  more, so divide each time by the size.
  Covers: LLMFIT 2 (full).
- [ ] **7.A3 Gate: three questions in a row** (7 min) On that meeting ask
  three questions, one after the other, leaving the answer on the screen
  for about 2 minutes each time (touch the screen now and then).
  **Expect:** one `local model loaded` line for all three; from the
  second on, `reusing N cached prompt tokens of M` with N close to M, and
  an answer that starts within seconds.
  Covers: LLMFIT 3 (full).
- [ ] **7.A4 Gate: a recording frees the model** (2 min) Right after an
  answer, with the meeting still open, run `adb shell dumpsys meminfo
  com.recap.mobile | grep 'TOTAL PSS'`, start a recording from the Quick
  Settings tile and run it again.
  **Expect:** the figure falls by the model's size, more or less, at
  once, and the recording runs normally.
  Covers: LLMFIT 4 (full).
- [ ] **7.A5** (3 min) Ask, wait for the answer, press Home, wait 70
  seconds, return and ask again. Then ask, rotate the phone after the
  answer, wait 70 seconds without letting the screen turn off, and ask
  again.
  **Expect:** a new `local model loaded` line after Home, none after the
  rotation.
  Covers: LLMFIT 5 (full).
- [ ] **7.A6** (3 min, plus a download) Make a question fail: in Settings
  → Summaries → **Manage AI models** delete every model (with one left,
  Recap would select it and answer), ask on a meeting, then download Qwen
  2.5 1.5B again and ask another question. Reopen the meeting.
  **Expect:** the first question keeps "Couldn't get an answer: …" under
  it, the second gets an answer that does not mention the failure, and
  ⋮ → Report AI output offers the answer but not the failure.
  Covers: LLMFIT 10 (partial: no endpoint log).
- [ ] **7.A7 (+)** (10 min) On a 4 GB phone, ask with Qwen 2.5 1.5B, leave
  the answer on the screen for more than a minute and ask again.
  **Expect:** `n_ctx=4096` and `q8_0 KV`, and a second load line.
  Covers: LLMFIT 6 (full).
- [ ] **7.A8 (+)** (5 min) Summarise M1 with Gemma 3 1B on a phone with 4
  GB or more.
  **Expect:** `n_swa=512, full SWA cache; q8_0 KV`, and a normal summary.
  Covers: LLMFIT 7 (full).
- [ ] **7.A9 (+)** (20 min, plus the wait for the long meeting) With
  Llama 3.2 3B, or another 3B or larger model, summarise a 12-minute
  meeting and, if you have one, a meeting of three and a half to four
  hours (a caption file imported as a transcript will do). Then, without
  closing Recap or changing the model, ask the long one about something
  said only in its middle.
  **Expect:** `n_ctx=4096` in the load line, and both complete. Note the
  first one's time: its prompt is fuller than in 3.24.0-beta1. The long
  one's progress counts about 14 to 17 sections (3.24.0-beta1 stopped at
  12 and left text out of each); its summary covers the beginning, the
  middle and the end; the answer knows the middle part, and the sections
  do not start again for it.
  Covers: LLMFIT 8 (full), LLMFIT 13 (full).
- [ ] **7.A10 (+)** (15 min) Summarise a Chinese, Japanese or Thai meeting
  of an hour or more (a caption file imported as a transcript will do).
  **Expect:** the progress counts sections (one that fits a single pass,
  up to about 12,000 characters of Chinese with the 8,192-token window,
  counts none), there is no "(section notes unavailable)", and the
  summary covers the beginning, the middle and the end.
  Covers: LLMFIT 9 (full).
- [ ] **7.A11 (+)** (2 min; before 1.2's clean install) On the meeting
  where a question failed on 3.24.0-beta1 (S1.2b), ask something.
  **Expect:** the old failure still shows under its question, and the new
  answer does not refer to it. Asked through S0.4's https front instead
  (P1-15 sets it up), the request it prints has no "Couldn't get an
  answer" in it.
  Covers: LLMFIT 11 (full), LLMFIT 10 (full, with 7.A6).
- [ ] **7.A12 (+)** (with W1 and W3) After W3's restore, open a meeting
  with an answered and a failed question.
  **Expect:** both are there, unchanged.
  Covers: LLMFIT 12 (full).

### 7.L Lists and background starts (25 min core)

Storage, the weekly digest and the pre-meeting brief read the home list's
cards instead of every file, Follow-ups is a recycled list, and a change
in the phone's calendar starts Recap only while meeting nudges are on.
Gates: 7.L1 to 7.L4.

- [ ] **7.L1 Gate: nudges on across the update** (8 min; before 1.2's clean
  install) With "Suggest recording at meeting start" turned on in S1.2a, on
  3.24.0-beta1, and both updates done (S1.2c to S1.4), run `adb shell
  dumpsys package com.recap.mobile | grep -A8 enabledComponents`. Close
  Recap from Recents (not Force stop), add an event starting in 5 minutes
  in the calendar app, and leave Recap closed.
  **Expect:** `com.meetily.mobile.reminders.CalendarChangedReceiver` is
  listed; the nudge arrives at about the event's start.
  Covers: LISTS 1 (full).
- [ ] **7.L2 Gate: nudges off, then on** (8 min) With the setting on (after
  1.2's clean install, turn it on, allow calendar access and Save first),
  turn it off, **Save settings**, and run the `dumpsys` command again.
  Press Home, run `adb shell am kill com.recap.mobile`, add and delete two
  calendar events, wait a minute, and run `adb shell pidof
  com.recap.mobile`. Turn the setting on again, Save, close Recap and add
  another event 5 minutes ahead.
  **Expect:** the receiver is no longer listed; `pidof` prints nothing;
  after turning the setting on, the nudge arrives.
  Covers: LISTS 2 (full).
- [ ] **7.L3 Gate: unused models** (3 min) With two transcription models
  downloaded, import `short_call.mp3` with one and **Cancel** half-way;
  select the other in Settings; open Storage and clean-up and run
  **Delete unused models**.
  **Expect:** the unfinished transcript's model is not offered, and
  **Continue transcription** on that meeting still works.
  Covers: LISTS 3 (full).
- [ ] **7.L4 Gate: Follow-ups with many items** (4 min) Make 40 meetings
  with one open item each: `python3 make_meetings.py followups.zip 40
  1440` (S0.5), push and restore it. Open Follow-ups from home and scroll
  to the end and back; tick a row, scroll it away and back; repeat with
  three-button navigation. Delete the "Load test" meetings afterwards
  with multi-select.
  **Expect:** one row per open item, newest meeting first, each with its
  owner (if any), meeting, date and reminder; no row ticked that you did
  not tick; the ticked one still struck through with its box off, and
  done in its meeting; the last row clear of the navigation bar.
  Covers: LISTS 4 (partial: not compared with 3.24.0-beta1).
- [ ] **7.L5** (2 min) In that list scroll half-way, long-press a row to
  open its meeting and go back. Then tick an item, long-press it, reopen
  the item in its meeting and go back.
  **Expect:** the same place, with no flicker; then the item is open and
  can be ticked again.
  Covers: LISTS 5 (full).
- [ ] **7.L6 (+)** (3 min) Give one meeting two action items with the same
  text, tick one in Follow-ups, and tap the share icon → **Action items →
  share as text**. Then tick every item, leave and return.
  **Expect:** only that one is struck through, and the shared text still
  lists the other once; then "Nothing outstanding — every action item is
  done."
  Covers: LISTS 6 (full).
- [ ] **7.L7 (+)** (2 min) TalkBack through a few Follow-ups rows.
  **Expect:** the task, the line under it and the box are read, "Open
  meeting" is the long-press action, and focus stays on the box after a
  tick. TalkBack may also announce a list and positions.
  Covers: LISTS 7 (full).
- [ ] **7.L8 (+)** (3 min) Open Storage and clean-up twice, on 6.L's test
  library if you have it, then remove one recording's audio there.
  **Expect:** the same totals and largest recordings both times, and on
  the large library a clearly shorter wait the second time; the removed
  recording leaves the list at once.
  Covers: LISTS 8 (partial: not compared with 3.24.0-beta1).
- [ ] **7.L9 (+)** (3 min) On a library with several meetings on one day
  and a repeating title, open the weekly digest and a pre-meeting brief,
  tick an open item in the brief, leave and reopen it, and generate the
  written brief.
  **Expect:** the week's meetings and the series' last ones, newest
  first; the ticked item is gone and the written brief does not name it
  as open.
  Covers: LISTS 9 (partial: not compared with 3.24.0-beta1).
- [ ] **7.L10 (+)** (5 min) On a phone with an 80 MB app heap, import one
  of S0.6's `cap_NN.vtt` files.
  **Expect:** it is missing from the home list (PD: large libraries) but
  in the weekly digest and, under a repeating title, in its brief.
  Covers: LISTS 10 (partial: captions keep no audio, so not in Storage).
- [ ] **7.L11 (+)** (3 min) With speaker identification on (S2.5), name
  "Speaker 2" in a meeting of two hours or more that kept its audio.
  **Expect:** the offer to save the voice appears at once; it says "Up to a
  minute of their speech can be kept with the voiceprint, on this phone and
  in backups. Ask them first." (3.25.0-beta2), and saving it
  works.
  Covers: LISTS 11 (full).

### 7.F Security and privacy fixes of 3.25.0-beta2 (8 min core)

Most checks of this release are in the steps where the action already was:
the update in 1.1; backups in P0-9, P0-10, W3 and W4; picked and shared
files in P0-11c, P0-12b, P1-1b, 5.A7 and 5.I6; the lock screen during a
pause in P1-7a; a stopped model download in P2-3; "Hide content from
screenshots" in P2-5; late reminders in 5.C11; a deleted voice in 5.E5; and
the private endpoint in 5.F. This part has the rest. Gates: 7.F1 and 7.F2.

- [ ] **7.F1 Gate: saving over a file that is there already** (5 min)
  Export "team sync long" as PDF into Download/RecapTest under the name
  `again.pdf`, and run `adb shell ls -l /sdcard/Download/RecapTest`. Export
  "short call" as PDF: in Android's picker tap `again.pdf`, save, and agree
  that the file is replaced. Run the `ls` again and open the file. Then run
  `adb shell ls -l /sdcard/Download`, and in Settings → Data → **Export
  backup** → **Encrypt** tap P0-9's `recap-backup.recapbak` in the picker
  (not S1.1's, if that is there too: P0-9's name then has "(1)" in it), save
  over it, and tap **Cancel** at the passphrase; run that `ls` again. Do
  the same once more, with a passphrase, and restore that file with **Keep
  this phone's**.
  **Expect:** "Exported" both times; `again.pdf` is now the smaller file,
  opens, and holds "short call" alone. After Cancel "Backup cancelled. The
  file you chose was not changed.", and the file in Download has its size
  and date as before; then "Backup saved", and the restore takes the new
  passphrase and reports "Restored 0 meeting(s)", with nothing skipped
  (3.25.0-beta2).
  Covers: FILES 1 (full), FILES 2 (full).
- [ ] **7.F2 Gate: the weekly digest and the AI server** (3 min; right after
  5.F4, with the server in use) On home tap the clock (**Weekly digest**)
  and look at Ollama's terminal. Then tap **Write with AI**. (+) Stop
  Ollama before that first tap; after it turn the screen off, unlock the
  phone and read the digest again; then start Ollama and tap once more.
  **Expect:** at the top the button **Write with AI**, below it "Sends
  excerpts of this week's meetings to <IP>.", and below that a listing of
  the week made on the phone; nothing new in Ollama's terminal before the
  tap (3.25.0-beta2; it used to send as soon as the digest opened); after
  it, the written digest in the listing's place. (+) With Ollama stopped,
  "AI digest unavailable — showing the offline version."; the button and
  the listing stay, and the reason stands between the button and the line
  that names the server: "Couldn't reach the AI endpoint at <IP>. Check
  that its server is running …". It is still there after the unlock.
  Covers: AISEND 3 (full).
- [ ] **7.F3 (+)** (12 min) A very long meeting and many tags.
  `python3 make_long.py long.zip` (S0.5), push and restore it. Open the
  long meeting, scroll through its notes and action items, and export it as
  Markdown. On home look at the tag chips and search for "tag 60"; open the
  **Weekly digest** and **Follow-ups**, and there tap the share icon →
  **Action items → share as text**. Delete the 61 meetings afterwards:
  search for "tagged", long-press one, **Select all**, **Delete**, and the
  long one by itself.
  **Expect:** on home the long title ends in "…", and in the meeting it
  stands in full. The meeting opens as fast as others; the first 500 lines
  of the notes have boxes and bold words, and the rest stands as it was
  typed; under the action items' 300 rows "50 more action items are not
  shown here. They are kept, and exports include them.", and the export has
  all 350. Home has at most 50 tag chips and none for "tag 60", which the
  search finds. The digest's listing (with On-device the written digest
  takes its place after a while) has 300 open items, then "…and 50 more",
  or more than 50 if the week's other meetings have some; Follow-ups has
  them all, and does not share them as text (over 100,000 characters):
  "Too many action items to share as text. Export the calendar/tasks file
  instead." (3.25.0-beta2).
  Covers: AITEXT 2 (full), RESTORE 5 (full).

### 7.G Models, recordings and a full phone, 3.25.0-beta3 (37 min core)

What this release adds and no other step has. 7.G1 to 7.G3 need the
library of 1.1, so do them there, before 1.2's clean install. The unlock
with a PIN on Android 10 is in extra A, and voices that come back with a
backup are in W3 (+). That Recap refuses a model file which is not the one
it expects cannot be produced on a phone; tests cover it. Gates: 7.G1 to
7.G6.

- [ ] **7.G1 Gate: finished models across the update** (5 min; before 1.2)
  Turn airplane mode on. Look at Settings → Transcription and Summaries,
  and at Settings → Data → **Storage and clean-up**. On S1.4's 30-second
  recording tap ⋮ → **Check transcript accuracy…** → **Run the check** →
  "Parakeet TDT 0.6B v3 (25 languages)", open the notification "Transcript
  check ready", look, and tap **Keep the current transcript**. In S1.2a's
  first meeting tap the time of the line you edited → **Re-time words**
  (**It's English, re-time**, if Recap asks). Turn airplane mode off.
  **Expect:** every model of S1.2a and S1.2d is still downloaded, with
  Whisper Base, Qwen 2.5 0.5B and WeSpeaker ResNet34 selected, and Storage
  shows the five sizes you wrote down. The check has words from Parakeet
  v3, or reads "Both models agree" (with **Done** in place of that
  button), and the line ends with "1 line re-timed." Whisper Base and Qwen
  2.5 0.5B worked in S1.4, and 7.G3 uses ResNet34. Nothing was downloaded
  again or deleted.
  Covers: PINS 1 (full, with S1.3 and S1.4).
- [ ] **7.G2 Gate: a download stopped before the update** (2 min, plus 466
  MB; before 1.2) Settings → Transcription → **Manage models…** → "Small
  (English, slower)", which S1.2d stopped at about half. When it has
  finished, record 20 seconds, and select Whisper Base again.
  **Expect:** the progress starts near 0 % and not near half: what
  3.25.0-beta2 had fetched came from another address and is not used. The
  download finishes, the model becomes the selected one, and it
  transcribes the recording.
  Covers: PINS 2 (full).
- [ ] **7.G3 Gate: an earlier speaker model and a saved voice** (6 min;
  before 1.2) Read the line under "Auto-detect speakers (experimental)" in
  Settings → Transcription, and the list under **Speaker models…**. Go
  back, record yourself for 30 seconds and Finish. In **Speaker models…**
  tap "WeSpeaker ResNet34 (English, recommended)", read the question and
  tap **Cancel**; open the list once more, tap the same card, and now
  **Switch model**. When it has downloaded (26 MB), record yourself for 30
  seconds again. Last, tap the bin on "WeSpeaker ResNet34 (English, earlier
  download)" in that list → **Delete**.
  **Expect:** the line reads "Active model: WeSpeaker ResNet34 (English,
  earlier download) — downloaded". In the list the recommended model comes
  first, with "tap to download", and then the earlier download, with
  "Selected · downloaded". The first recording has your name on its lines.
  The question is "Switch speaker model?" and says "1 of 1 saved voices
  made with another model include stored enrollment audio and will convert
  to the new model automatically on the next recording or import."; with
  the second voice of S1.2d's (+) it says "1 of 2", and then "1 saved
  voice(s) have no stored audio and won't be recognized under the new
  model — …". Cancel changes nothing. After **Switch model** the section
  shows the download and "it will be used once the download finishes",
  then the recommended model as the active one, and the second recording
  has your name again. The question at the bin says "You can't download it
  again, only the newer model that replaced it.", and that voices saved with
  it convert to another model only if they have stored audio; after
  **Delete** the card is gone and the active model stays. (What 3.25.0-beta2
  downloads today is already the publisher's newer file under the old name.
  So this shows that the entry, its file and the voices stay together; the
  earlier file itself is only on a phone that downloaded it before 7
  December 2026.)
  Covers: SPEAK 1 (full), SPEAK 2 (full), SPEAK 3 (partial: one that is not
  selected), PINS 3 (partial: a speaker model).
- [ ] **7.G4 Gate: one download of each kind** (4 min, plus about 640 MB;
  on the clean install) Settings → Transcription → **Manage models…** →
  "Parakeet TDT 0.6B v3 (25 languages)". When it has finished, record 20
  seconds. Then select Small Q again; leave Parakeet v3 on the phone for
  7.G5.
  **Expect:** "Parakeet TDT 0.6B v3 (25 languages) model ready"; it becomes
  the selected model and transcribes the recording. By now the other kinds
  have each been downloaded and used once: Small Q and Qwen 2.5 1.5B
  (S2.4, P0-3 and P0-4), the word re-timing model (P1-6c) and a speaker
  model (7.G3). None ended with "Download failed:" and one of the three
  messages in 5.H's introduction.
  Covers: PINS 3 (full, with S2.4, P1-6c and 7.G3).
- [ ] **7.G5 Gate: a recording left over, and deleted** (8 min) Settings →
  Transcription → "Keep meeting audio" and "Transcribe live" off → **Save
  settings**. Record two or three minutes of speech, Finish, and tap
  **Cancel** on the transcript's notification once the first lines are
  there. Open the meeting, tap ⋮ → **Check transcript accuracy…** → **Run
  the check** → Small Q, and when "Transcript check ready" comes, open it
  and tap **Use the new transcript**. At the question press Back. Check the
  meeting again, now with Parakeet v3, and use that transcript too. With
  the question up turn the phone twice, then tap **Delete recording**. Look
  at the meeting and at Storage, run `adb shell am force-stop
  com.recap.mobile`, and look again.
  **Expect:** after the Cancel the recording plays and **Continue
  transcription** is offered. When the first check is accepted, and before
  the meeting opens, Recap asks "Delete the recording?"; the text names the
  meeting and its day, and says that "Keep meeting audio" is off, that the
  check has gone through the whole recording, that anything left out cannot
  be brought back without it, how much is freed and what stops working.
  Back deletes nothing: the meeting opens with its transcript to the end
  and its player. The second accepted check asks again, and after each turn
  the question is there once. Then "Audio removed. The transcript is
  kept.", and the meeting opens with its transcript, without a player or an
  Audio tab; Storage lists no recording for it, also after the restart
  (3.25.0-beta3). If a check ends with "Both models agree", there is nothing
  to accept and nothing is asked: change a word of a line by hand and check
  again.
  Covers: ASKREC 1 (full), ASKREC 3 (full).
- [ ] **7.G6 Gate: a recording left over, and kept** (7 min) Make another
  part-way transcript as in 7.G5, with the same settings, and tap
  **Summarize** on it. Run the check with either model, open it, tap
  **Review differences**, pick the new version of one or more moments, the
  last one among them, and tap **Apply 1 change** (or the number you
  picked). With the question up press Home, run `adb shell am kill
  com.recap.mobile`, and return through the recent apps. Tap **Keep it**,
  turn the phone at the next question, and tap **Leave as is**. Then check
  the meeting with the other model and use its transcript. Last, turn "Keep
  meeting audio" back on and save.
  **Expect:** on return, after the unlock if the app lock is on, the same
  question is there again. **Keep it** leads to "The transcript changed",
  and turning the phone brings back only that one. The meeting opens, its
  recording plays, and **Continue transcription** is gone. The second
  check asks about the summary, and not about the recording again.
  Covers: ASKREC 2 (full), ASKREC 4 (full).
- [ ] **7.G7 A change while the phone is full** (5 min) Open a meeting and
  fill the storage completely, with 7.R's commands. Run the `fill2.bin`
  command again just before you go on, as Android may have cleared app
  caches meanwhile. Tap ⋮ → **Flag for follow-up**, type a note and press
  Home. Free the space, return through the recent apps, close the page and
  open the meeting again. Then fill the storage once more, flag another
  meeting and close its page while the phone is still full; free the space
  and open that meeting again.
  **Expect:** "Flagged for follow-up", then "Not saved. Keep this meeting
  open, free up space, then come back.", and no further message for the
  note. After the space was freed, flag and note are both there. The second
  meeting says "Not saved. …" at the flag too, and "Your last changes were
  not saved. This phone's storage may be full." as its page closes; it has
  no flag when you open it again (3.25.0-beta3).
  Covers: EDITS 1 (full), EDITS 2 (full).
- [ ] **7.G8 (+)** (3 min, plus up to 1.3 GB) Parakeet v3 stopped close to
  its end. Delete it in **Manage models…**, pick it again, tap **Cancel
  download** when the progress reads 99 %, and pick it once more. Only about
  15 MB are left at that point, so this takes a slow connection. A download
  that 3.25.0-beta2 left at 99 % goes on in the same way, if you have a
  phone in that state.
  **Expect:** the progress stays at 0 % for some seconds, while Recap
  compares the files that had arrived, then goes on at about 98 % to the
  end: the 640 MB are not fetched again. Note the seconds; they were not
  measured on a phone.
  Covers: PINS 5 (full).
- [ ] **7.G9 (+)** (3 min) Unpacking without a network. Settings →
  Transcription → "Word re-timing (English)" → **Delete model**, then
  **Download model**, and tap **Cancel download** while it reads "Unpacking
  the word re-timing model…". Turn airplane mode on, tap **Unpack or
  delete…** → **Unpack**, and when that has finished edit a word of a line
  and re-time it, as in P1-6b. Turn airplane mode off.
  **Expect:** it unpacks without a network, and "1 line re-timed."
  Covers: PINS 6 (full).
- [ ] **7.G10 (+)** (6 min) More about the replaced speaker models. (a) On the
  updated phone, in place of 7.G3's switch: delete the earlier download in the
  list while it is the selected and only one. (b) There too, with the
  recommended model selected and the earlier download not yet deleted:
  Settings → Data → **Storage and clean-up** → **Delete unused models**, then
  **Cancel**. (c) On a new install without saved voices, at S2.5: look at the
  list, and tap the first card. (d) On 3.25.0-beta2 start "WeSpeaker ResNet293
  (English, most accurate)" (109 MB) and install this build while it
  downloads.
  **Expect:** (a) the card goes, and the section reads "Active model:
  WeSpeaker ResNet34 (English, recommended) — not downloaded yet". (b) The
  earlier download is listed with its size, and the text says that downloading
  again "isn't possible for any that a newer model has replaced", and that
  voices saved with a replaced speaker model convert to another model only if
  they have stored audio. (c) Six models, none with "earlier download" in its
  name; the download starts without a question about voices. (d) No download
  goes on and the section has no "Switching to … when its download finishes";
  the model used before is still the active one.
  Covers: SPEAK 3 (full, with 7.G3), SPEAK 4 (full), SPEAK 5 (full), SPEAK 7
  (full).
- [ ] **7.G11 (+)** (20 min) More about the question of 7.G5, each with a
  part-way transcript made as there. (a) Turn "Keep meeting audio" on and save
  before you accept the check; then turn it off, save, and accept another one.
  (b) Accept a check of an imported recording, and of one recorded while "Keep
  meeting audio" was on. (c) Do two part-way meetings, one after the other.
  (d) With "Hide content from screenshots" on, take a screenshot of the
  question. (e) With the question up, fill the storage completely (7.R) and
  tap **Delete recording**; then free the space, force-stop Recap and open it.
  (f) Change a word of the first line by hand and run the check; in **Review
  differences** pick only the moment of that line, and tap **Apply 1
  change**; then tap **Continue transcription** in the meeting.
  **Expect:** (a) and (b) nothing is asked about the recording, the second
  time either, and it stays. (c) Each question names its own meeting and its
  day, and the recording of that one goes. (d) Refused or blank. (e) "Couldn't
  delete the recording yet. Free up a little space on the phone.", and the
  recording still plays. After the restart it is gone. If the phone had no
  room at all, not even for the note that it is to go, it can still be there;
  then the next accepted check asks again. (f) Nothing is asked: the meeting
  opens with that one change, its recording plays, and **Continue
  transcription** goes on from where the transcript stopped. When it has
  reached the end, the recording goes without a question.
  Covers: ASKREC 5 (full), ASKREC 6 (full), ASKREC 7 (full), ASKREC 8 (full),
  ASKREC 9 (full).
- [ ] **7.G12 (+)** (6 min) More on a full phone, filled as in 7.G7. (a) Flag
  a meeting and turn the phone. (b) Flag a meeting, free the space with its
  page still open, press Back and open it again. (c) Tap ⋮ → **Remove audio
  (keep transcript)** → **Remove audio**, then close the page. (d) Flag a
  meeting, press Home, free the space, turn the phone, and return through the
  recent apps.
  **Expect:** (a) "Your last changes were not saved. This phone's storage may
  be full.", and the page shows the meeting without the flag. (b) No second
  message, and the flag is there. (c) Only "Couldn't save this meeting, so its
  audio stays. Free up a little space, then try again."; its audio still plays
  (7.R6 has the same while a recording runs). (d) No second message, and the
  flag is there.
  Covers: EDITS 3 (full), EDITS 4 (full, with 7.R6), EDITS 5 (full).

## W. Wrap-up: clean-install restore (8 min; gates of 3.25.0-beta2)

- [ ] **W1** Delete "zoom call" (it goes to Recently deleted). Settings →
  Data → **Export backup** → **Plain zip** → in the picker rename it
  `test-library.zip` → save, then:

  ```bash
  adb pull /sdcard/Download/test-library.zip ~/recap-test/
  unzip -l ~/recap-test/test-library.zip | grep -c 'clear.m4a'      # expect 0
  unzip -p ~/recap-test/test-library.zip 'meetings/*.json' | grep -c 'zoom call'   # expect 0
  unzip -l ~/recap-test/test-library.zip | grep -c 'meetings/.*\.json$'           # the library's count
  unzip -l ~/recap-test/test-library.zip | grep -c -E 'audio/(extract|queued)-'    # expect 0
  ```

  **Expect:** no `*.clear.m4a`, nothing of "zoom call" (entries are named
  by meeting id, so the grep reads the JSON), as many `meetings/*.json`
  entries as the home list shows meetings, and no import work file
  (3.23.0-beta1 leaves those out of backups).
  Covers: CV 8 (partial: backup part), TRASH 9 (full), SEC 14 (partial:
  backups).
- [ ] **W2** `adb uninstall com.recap.mobile && adb install meetily-android.apk`,
  onboarding → **Choose later**, then record for 20 s and open it.
  **Expect:** no "Import failed" or "Transcription failed" notification;
  the Transcript tab reads "No transcript yet. The audio is saved:
  download a transcription model in Settings → Transcription, then choose
  ⋮ → Check transcript accuracy to transcribe it on this phone.";
  Settings → Transcription still has "Transcribe with on-device Whisper"
  on.
  Covers: PRIV 1 (partial: no model download and check afterwards),
  SETUP 6 (partial: Choose later), START 6 (full).
- [ ] **W3 (gate)** Settings → Data → **Restore** → `test-library.zip`. When
  it has finished, open one meeting of each kind: the recording M1, "team
  sync long" (audio), "talk video" (video) and "share test" (captions).
  **Expect:** first "This backup is not encrypted" with "This file is a
  plain zip with no passphrase, so Recap can't tell who made it or
  whether it has been changed. It holds N meeting(s) and M file(s) such as
  recordings, photos and attachments.", N being W1's count, even though
  nothing here will be replaced (3.23.0-beta1); tap **Restore**. No
  "Meetings already on this phone" question (the 20-second meeting is not
  in the backup), then "Restored N meeting(s)" with W1's N, and no "were
  skipped": 3.25.0-beta2 leaves out a meeting it could not show or delete
  again, and a backup Recap wrote has none. Home lists the N meetings and
  the 20-second one, and each kind opens with its transcript. M1 has its
  summary pills, plays its recording, shows its photo and opens its
  attached file (5.D5), and its Clear voice chip offers to make the copy
  again. In "team sync long" re-timed words still seek correctly, and M1's
  line edited in P0-6 still offers "Re-time words". If you saved a voice in
  5.E2 (+), the result is a dialog that adds "1 voice profile from the
  backup was added. It names that speaker in later meetings; you can remove
  it in Settings.", and Settings → Voice profiles lists it.
  Covers: SUMS 10 (full), RETIME 16 (full), CV 8 (full, with W1), SEC 11
  (partial: a plain zip with nothing to replace, and voice profiles),
  RESTORE 3 (full, with W1 and W4).
- [ ] **W3 (+)** (3 min; with the backup from S1.2d's (+)) Restore
  `beta2-voices.recapbak` as well, with **Keep this phone's** if Recap
  asks. Then Settings → Transcription → "Auto-detect speakers
  (experimental)" on → **Speaker models…** → "WeSpeaker ResNet34 (English,
  recommended)", read the question and tap **Cancel**.
  **Expect:** the result says that the backup's voice profiles were added.
  Although no speaker model is on the phone yet, the tap asks "Switch
  speaker model?" as in 7.G3: the voices came with a model that is no
  longer offered (3.25.0-beta3).
  Covers: SPEAK 6 (full).
- [ ] **W4 (gate, where you have a library of your own)** Put the phone
  back: `adb uninstall com.recap.mobile && adb install
  meetily-android.apk`. If you made a backup in S1.1, run `adb push
  ~/recap-test/real-library.recapbak /sdcard/Download/`, restore that file
  (a `recap-backup.recapbak` there may be P0-9's), and compare the result
  and the home list with the number you noted there. Re-enter the settings
  you noted and download your models again. Then run `adb shell rm -r
  /sdcard/Download/RecapTest`, and delete the test backups
  (`old-short.recapbak`, `plain-check.zip` and the others) and any plain
  backup from the phone's Download folder and from `~/recap-test`. Stop
  the server and front of S0.4.
  **Expect:** "Restored N meeting(s)", N being the number from S1.1, with
  no "were skipped", and as many meetings on home. If any is missing, keep
  the backup file and report it (section 9).
  Covers: RESTORE 3 (full, with W1 and W3).
- [ ] **W4 (+)** With a `real-library.recapbak` of several hundred MB,
  before W4's restore: (a) start the restore, run
  `adb shell am force-stop com.recap.mobile` part-way through, and reopen
  Recap. (b) Fill the phone so about 250 MB stay free: `adb shell df -h
  /data` shows the free space; run `adb shell dd if=/dev/zero
  of=/sdcard/Download/fill.bin bs=1048576 count=<free MB minus 250>`;
  restore. Then `adb shell rm /sdcard/Download/fill.bin` and restore again
  with **Keep this phone's**. (c) Fill the phone again so less than
  200 MB stay free, restore once more, and remove the fill. Note how long
  "Reading backup…" took before the first question each time.
  **Expect:** (a) within a few seconds of the new start, Storage's "Voice
  profiles and other data" is back to its size before the restore (the
  restore's work files are swept). (b) "Restore failed: there is not
  enough free space on this phone. Anything restored before it stopped
  is kept. Free up some space, then restore the same file again for the
  rest, and keep this phone's copies if asked."; Recap keeps working,
  about 200 MB stay free, and the meetings restored so far open, some of
  them perhaps without their recordings yet. The second restore, with
  Keep this phone's, brings back the rest, and the missing recordings,
  photos and attachments of the meetings already restored; nothing that
  was already there changes, and the result counts those meetings as
  kept, with no word about the files (3.23.0-beta1). (c) The same
  message, nothing restored, and Recap still working.
  Covers: SEC 11 (partial: low space).

## R. Final-build re-smoke (5 min, on the build you upload)

The placeholders are compiled into the app, so the build that goes to Play
is a later one than the build this plan tested. On that build (after A8,
A9 and the version bump, from the commit you tag):

- [ ] Install over this pass's build (`adb install -r`), open Recap: no
  crash; the library and settings are kept.
- [ ] Settings → Privacy policy: the effective date is filled in, and the
  Contact line names the real support address; Settings → Terms of use
  opens.
- [ ] A summary's **Report AI output** addresses the real support
  address, not `support@example.com`. (Settings → **Report a bug** opens
  the share sheet with a "Recap bug report" subject and no recipient; if
  a crash report is stored, it first asks "Attach the last crash
  report?".)
- [ ] Record 20 s, Finish: its transcript is made. Play it.
- [ ] `adb shell dumpsys package com.recap.mobile | grep -E 'versionName|versionCode'`
  shows the version you are uploading.

## 8. Optional extras

### A. A second, older phone: Android 8 to 12 (60 min)

The APK is arm64 only: a 32-bit-only phone refuses it with
`INSTALL_FAILED_NO_MATCHING_ABIS`.

On Android 10 the app lock can show Android's own page for the PIN, pattern
or password where this plan speaks of Android's prompt (P0-11b, the end of
P1, P2-5, 5.D9, 5.D11 and extra E): at once when no fingerprint or face is
set up, and otherwise after a prompt that ended without an unlock
(3.25.0-beta3).

- [ ] **Gate: Android 10 with a PIN, and no fingerprint or face set up** (5
  min; best a phone that has no such reader at all) "Require unlock to
  open" on, **Save settings**. Leave Recap for 40 s, open it and enter the
  PIN. Leave it for 40 s again and open it: press Back, and Back once more.
  Open it, press Back, and tap **Unlock** twice quickly. With the page up
  turn the phone twice, press Home, wait 40 s and return from the launcher;
  press Home again, wait 40 s and return through the recent apps. Then open
  Recap with the PIN.
  **Expect:** Android's page "Recap is locked" with "Unlock to open your
  meetings", and the PIN opens Recap at once, with no second page. Back
  leaves Recap's own lock screen with **Unlock**, and Back there goes to the
  launcher. The two taps open one page. On each return the page or Recap's
  lock screen is there, never a meeting or the home list (3.25.0-beta3).
  Covers: LOCK10 1 (full), LOCK10 2 (full).
- [ ] **The same phone, a share and the switches** (4 min) Leave Recap for
  40 s and share an audio file to it from another app: press Back twice,
  share it again, enter the PIN and tap **Cancel** at the question. Then
  Settings → Security → "Require unlock to open" off: wait 40 s on the page
  and enter the PIN. Switch it on and off again, and press Back on the page.
  Switch it off once more, turn the phone with the page up, enter the PIN
  and tap **Save settings**; leave Recap for 40 s and open it. Last, switch
  "Hide content from screenshots" on, and off again with the PIN.
  **Expect:** with the share the page comes first: Back leaves Recap's lock
  screen, Back there returns to the other app with nothing added, and "Add 1
  file to Recap?" appears only after the PIN. In Settings the page reads
  "Unlock to turn this off". After the PIN the switch stays off, and no lock
  screen comes over Settings; Back puts it on again; after the turn the PIN
  is asked for once. After the save Recap opens without a lock. "Hide
  content from screenshots" goes off the moment the PIN is given.
  Covers: LOCK10 4 (full), LOCK10 5 (full).
- [ ] **(+) Android 10 with a fingerprint set up** (2 min) Open the locked
  Recap with the finger. Lock it again and choose the PIN in the prompt.
  **Expect:** the finger opens it as before. The PIN opens it too, or, on
  phones whose prompt then ends as cancelled, leaves Recap's lock screen:
  there **Unlock** opens Android's page, which asks for the finger first,
  and the PIN there opens Recap.
  Covers: LOCK10 3 (full).
- [ ] **Gate: Android 9 or older, and Android 11 or later** (2 min on each;
  this plan's main phone is the second kind, with P0-11) Open the locked
  Recap once with the finger and once with the PIN, then switch "Require
  unlock to open" off.
  **Expect:** everything as in 3.25.0-beta2: Android's prompt comes, both
  ways open Recap, and "Unlock to turn this off" comes at the switch.
  Covers: LOCK10 6 (full, with P0-11b).
- [ ] Clean install and first run. On a phone without dot-product cores
  (Cortex-A53/A73 class) the step suggests "Base (English)" with Gemma 3
  1B (4 GB or more) or Qwen 2.5 0.5B (3 GB); logcat `loaded
  libmeetily_native.so` and no SIGILL. Covers: SETUP 1 (partial), NATLIB 1
  (partial).
- [ ] P0-2 to P0-5 quickly (record, transcript, summary, playback). Then
  P1-10 (live transcription). Covers: NATLIB 2 (partial), NATLIB 3
  (partial), NATLIB 4 (partial).
- [ ] Android 8: background playback shows the older media notification
  with four actions, still "Meeting audio" / "Recap". Covers: PLAY 1
  (full, with P0-5b).
- [ ] Android 14 or lower: P2-1's dumpsys shows ImportService,
  ClearVoiceService, PassageService and AlignService as dataSync (`0x1`).
  Import `team_sync_long.m4a` and turn the screen off until it finishes;
  then import it again and Cancel half-way: the partial transcript is
  kept. Covers: MPROC 2 (full), CV 11 (partial: service type only, no
  limit run), PASS 21 (partial: service type only, no limit run), RETIME
  15 (partial).
- [ ] A lock screen that hides contents: Mark moment works without
  unlocking, and the card shows only the generic line, Mark moment and
  "Marked at …"; during a pause it reads "Recording paused", without Mark
  moment (3.25.0-beta2). Covers: MARK 2 (full), LU 10 (full).
- [ ] Edge-to-edge as in P2-5 on API 26 or 27, or 29 or 30, with 3-button
  navigation. Covers: E2E 1 (partial).
- [ ] Android 8 or 9: share a WebM with Opus sound
  (`ffmpeg -ss 900 -t 60 -i "$SRC" -vn -c:a libopus clip.webm`) and tap
  **Add**: the whole file is kept and it transcribes. Covers: IMP 4
  (partial).
- [ ] Android 10 or lower: `adb shell am crash com.recap.mobile`, reopen:
  "Recap crashed last time" (there is no ApplicationExitInfo before 11).
  Covers: EXIT 4 (partial).
- [ ] Settings → Transcription → "Transcribe with on-device Whisper" off
  shows a confirmation, and Cancel turns it back on. Covers: PRIV 5 (full).
- [ ] Open "team sync long" on this slower phone: title and date at once,
  "Opening meeting…" only if the read takes a moment. Covers: OPEN 1
  (partial).
- [ ] Android 9 to 12: P1-14, the malformed shares, if you have not run it
  yet. Android 8 to 10: P1-15 again, if the server of S0.4 is set up.
- [ ] Android 8 to 11, a lock screen showing notification contents: start
  a recording, lock the phone, and tap **Finish** and then **Pause** on
  the lock screen; unlock and tap them in the shade. Nothing happens to
  the recording on the locked phone, and "Unlock your phone to do that"
  appears each time; unlocked, they act at once (PD: notification
  buttons). With a paired watch, phone locked in a pocket and a
  recording running: tap Finish and Pause on the watch. The recording
  carries on and the toast appears on the phone, not the watch; with
  Smart Lock keeping the phone unlocked (a trusted watch), Finish works.
  On an Android 12 or later phone with a watch, note whether the watch's
  Finish acts without any unlock. Covers: SEC 12 (partial: Android 8 to
  11, and watches).
- [ ] Android 8 to 13: lock the phone, pull down Quick Settings on the lock
  screen and tap Recap's tile; cancel the unlock; then tap it again and
  unlock. The phone asks for the unlock first; cancelled, no recording
  starts; unlocked, the recording screen opens. With the phone unlocked,
  the tile opens it at once. Covers: SEC 12 (full, with P0-11b, the end
  of P1, P2-5 and 5.D).
- [ ] A phone with no offline speech model (most phones before Android
  12): under "Prefer on-device transcription" Settings reads "…This phone
  has no offline speech model…". With "Transcribe with on-device Whisper"
  off (confirm), that switch on and the phone online, record 30 s of
  speech; again in airplane mode; again after downloading the offline
  language pack in the system's speech settings. Note each time whether
  words appear or the status reads "Recognition error (code N),
  retrying…" (with the code): Recap asks the speech service to work
  offline, and the service may not. Do the same on an Android 12 or later
  phone without an on-device recognizer, if you have one, and note which
  status appears (the "No offline speech model…" line of 5.E4, or the
  generic one with its code), so the docs can say what those phones
  show. Turn the on-device engine back on.
  Covers: SEC 13 (partial: the offline request).
- [ ] (+) Android 8 to 11, with an app drawing over other apps (a screen
  filter or chat bubbles) active: share a file to Recap and tap **Add**.
  Nothing happens and nothing is said: Add ignores a tap through a window
  drawn over it. Turn the other app off: Add imports.
- [ ] **Clock-forward checks (destructive: only on a phone holding test
  data).**
  - Delete one test meeting; star another; turn on clean-up **Remove old
    audio, keep transcripts**, 30 days. Turn automatic date off and set the
    date 40 days ahead. Open Recap: the deleted meeting has gone from
    Recently deleted and from Storage (TRASH 6, full). Run
    `adb shell cmd jobscheduler run -f com.recap.mobile 7302`: a quiet
    "Storage clean-up" notification, "Removed the audio of N meetings and
    freed …" with "Meetings older than 30 days. Their transcripts are
    kept."; the starred meeting keeps its audio (STOR 4 full, STOR 5 full).
  - Held-back review with notifications off: deny Recap's notifications,
    switch the rule to **Delete old meetings completely**, 30 days, while
    nothing is due. Restore a backup holding more than 10 meetings older
    than 30 days (from a real library), set the date 8 more days ahead (a
    restore counts as a change for a week), and force the run again:
    nothing is deleted, the Storage screen's clean-up card shows "N old
    meetings are waiting for your review…" with **Review**, which opens
    the review, and Settings → Data shows the same line under the rule.
    Switch the rule to Remove old audio: the line and the card go (RF 5,
    full).
  - Crash reports (3.23.0-beta1): `adb shell am crash com.recap.mobile`,
    reopen Recap and tap **Not now**; set the date 31 days ahead and
    restart Recap. No "Recap crashed last time" prompt appears, and
    Settings → **Report a bug** opens the share sheet without asking: the
    report was deleted once 30 days old (SEC 14, partial).
  - A crash report dated ahead: set the date 40 days ahead, run `adb
    shell am crash com.recap.mobile`, open Recap and dismiss the crash
    prompt. Set the date back to automatic, force-stop Recap and open it
    again: no crash prompt, and Report a bug opens the share sheet
    without asking. Repeat with the date 10 days ahead: after the date is
    set back, Report a bug still asks, showing the future date (it stays
    until about 30 days after that date; SEC 14, partial).
  - Set the date back to automatic and delete a meeting: Recently deleted
    shows "erased in 30 days" and it is not erased before 30 days after
    the date the clock had reached (TRASH 7, full). Finish with
    `adb shell pm clear com.recap.mobile`.

### B. Android 17 beta (15 min)

- [ ] Clean install, then P0-2 to P0-5 quickly, P1-10 and P1-7a: Android 17
  may change foreground-service, audio and Live Update rules.
  **Expect:** the same results as on Android 15 or 16.
  Covers: NATLIB 2, 3 and 4 and LU 3 on Android 17 (no separate item).
- [ ] System sounds under Android 17's audio hardening: Settings →
  Transcription → "Transcribe with on-device Whisper" off (confirm) and
  "Mute recognizer chime while recording" on → **Save settings**. Run
  `adb shell cmd audio set-enable-hardening throw` (copied from
  PLAY_RELEASE.md; not verified). Record, leave the app, Finish from the
  notification.
  **Expect:** no crash; media and notification sounds come straight back.
  Covers: A17 5 (full).
- [ ] Before recording, mute one stream yourself (notifications, say) and
  set the ringer to vibrate. Record again on that engine, `adb shell am
  force-stop com.recap.mobile`, reopen Recap.
  **Expect:** the streams Recap muted come back; the one you muted stays
  muted and the ringer stays on vibrate. Turn the on-device engine back
  on. Covers: A17 6 (full).
- [ ] Run `adb logcat | grep "Please set the grant explicitly in the app"`
  while taking a photo with **Camera** on the recording screen and on a
  meeting's Photos.
  **Expect:** no line, and both photos are saved. Covers: A17 7 (full).
- [ ] If you run Ollama: Settings → Summaries → "Use an LLM for summaries"
  on → **Private endpoint** → `http://<computer IP>:11434/v1` (the field
  starts empty) and a model → **Save settings** → **Use on this network**
  (3.23.0-beta1 asks once), then summarise.
  **Expect:** no permission prompt (the app targets 36) and a summary.
  Covers: A17 3 (full), RF 31 (partial: the fresh-install half).
- [ ] `adb shell pidof com.recap.mobile`; while a summary model loads,
  `adb shell am memory-limiter manual <pid> 30` (copied from
  PLAY_RELEASE.md; not verified); reopen.
  **Expect:** "Recap stopped unexpectedly last time"; the question also
  says that the report notes "which on-device work and model were running,
  how much memory Recap was using and how much the phone has"
  (3.25.0-beta2). Covers: EXIT 3 (full).
- Not testable with this build: the Nearby devices (local network) prompt,
  which needs a targetSdk 37 test build (A17 4). The RESTRICT_LOCAL_NETWORK
  checks (A17 1, A17 2) run on Android 16 and need two reboots each.

### C. The Play build: the AAB (20 min; once per release, before its first Play upload)

The upload is an AAB built with `-PuncompressedNativeLibs`, whose native
libraries are loaded straight from the APK and need 16 KB zip alignment;
every APK tested above compresses and extracts them.

- [ ] On the computer, with the release workflow's `meetily-android-release`
  artifact (never `meetily-android-release-debug-signed`, which keeps CI's
  throwaway key and must not be uploaded or installed as an update): run
  `keytool -printcert -jarfile bundle/release/app-release.aab`, and
  `apksigner verify --print-certs` and `python3
  android/scripts/apk_cert.py` on both of its APKs (S0.1).
  **Expect:** exactly one signer, with the upload certificate's SHA-256
  of PLAY_RELEASE.md §1 (`83:97:D1:…:F0:34`); `apksigner` verifies both
  APKs and gives the same digest, and `apk_cert.py` the same fingerprint
  with `[v2]`. From 3.23.0-beta1 a job of its own signs
  them, after the build.
- [ ] From the release workflow's `meetily-android-release` artifact (or
  the internal testing track):
  `bundletool build-apks --bundle=app-release.aab --output=recap.apks --connected-device --ks=<upload keystore> --ks-key-alias=recap-upload`,
  then `adb uninstall com.recap.mobile && bundletool install-apks --apks=recap.apks`.
- [ ] Repeat P0-1, P0-3 (with a model download), P0-4 and one Clear voice
  or Re-time words run, so whisper, llama and sherpa-onnx with onnxruntime
  all load, and P0-7b's photo search (ML Kit).
  **Expect:** the same results as above; logcat shows no
  `UnsatisfiedLinkError` or `did not load`, and on a dot-product phone
  `loaded libmeetily_native_v82.so`.
- [ ] If you have a second phone on Android 8 to 14, install there too and
  repeat P0-1 and P0-3.

### D. Accessibility (30 to 45 min; before promoting past internal testing)

PLAY_RELEASE.md §7 requires an Accessibility Scanner run and a short
TalkBack pass before a build goes past internal testing, so this extra
blocks the closed test and production, not the internal upload. Follow §11
"Accessibility" (A11Y 1 to 4) and the TalkBack sub-items of FIND 7, REPL 7,
CV 10, PASS 18, TRASH 12, EXP 9, LANG 10 and PLAY 16. Do not claim
screen-reader support in the listing until it is done.

### E. More review-fix checks (20 min)

Each checks a fix of 3.22.0-beta1 that the core does not reach; the RF
codes are the "Pre-release review fixes (3.22.0-beta1)" group in §11.

- [ ] Export with audio, then Remove audio on another meeting while it
  runs: the backup completes and restores without that file (RF 2,
  partial: no clean-install restore, and no check that the zip holds no
  `queued-*` import copy).
  Back up to a USB stick and unplug it mid-export: no partial
  `recap-backup` file, or "…The file it started is incomplete — delete it…"
  (RF 3, partial).
- [ ] Cancel a transcription half-way, change the Settings model, then
  Storage → **Delete unused models**: the unfinished transcript's model is
  not offered. Back on that meeting, **Continue transcription** carries it
  on (RF 6, full).
- [ ] With app lock on, set Android's screen lock to None while Recap's
  lock screen is up (cancel the prompt first), return to Recap from the
  launcher: the lock screen closes and the library shows. Set the screen
  lock again and leave Recap for more than 30 s: the lock screen is back
  when you return. Cancel its prompt, set the screen lock to None again
  and return from Recents: it closes again. Set the screen lock again
  (RF 8, full).
- [ ] Share a meeting over 100,000 characters (a long imported meeting
  with its summaries) whose title is in Cyrillic: it goes as a .txt with
  the letters kept in its name (RF 12, full with P0-8b; RF 39, partial).
- [ ] With exact alarms denied, a calendar nudge for a meeting an hour
  away arrives within a few minutes of its start (RF 18, full with P2-4).
- [ ] Share a file from a slow cloud provider (Drive), tap **Add** on
  "Add 1 file to Recap?" and press Home at once: no crash, the "queued"
  toast, and it starts when Recap is next opened (RF 21, full).
- [ ] Queue a two-file batch with model X, delete X while file 1 runs: file
  2 runs with the Settings model. Queue another, then delete every
  transcription model: "N imports are waiting for a transcription model";
  download one, open Recap: they run (RF 23, full).
- [ ] Open a line's Edit text, let a Remove a passage started from another
  line finish behind it, then tap OK: "This line changed while the dialog
  was open, so nothing was changed. Open it again." if that line went;
  start a summary, open an action item's **Remove** while it runs, confirm
  after it ends: the right task or "This task changed while the dialog was
  open, so nothing was changed." (RF 37, full).
- [ ] Tick a notes checkbox while **Enhance notes** runs: "Notes are being
  enhanced — editing unlocks when it finishes." (RF 38, full).
- [ ] On the accuracy-check review of "team sync long", play a clip during
  a call (refused or paused) and while music plays in another app (it
  stops); rotate while the review is being read (RF 40, partial: a
  25-minute meeting, not a multi-hour one, and not tried while a
  recording runs).
- [ ] With a clear-voice copy, run Check transcript accuracy with
  "Transcribe the clear-voice copy instead" ticked: the reviewed lines'
  times match the original's, and the Audio tab's waveform is unchanged
  (RF 41, partial: no `clearvoice-probe.m4a` check, which needs a debug
  build).
- [ ] Two untitled recordings ("Meeting <date, time>"): no series chip on
  home and no brief match. No remembered template: on the first, Summarize
  → **Action items**; on any titled meeting, Summarize → **General
  minutes**; then Summarize on the second untitled one: "Summary style"
  has General minutes selected (the last style used), not Action items
  (no need to wait for the first two summaries to finish).
  Again with the phone's language set to Portuguese or French, where the
  date has words ("Meeting 25 de nov. de 2026 10:30"), then set it back
  (RF 33, full).
- [ ] "Summarise after the meeting" set to When the meeting ends, battery
  under 40 % off the charger: the summary waits for the charger (RF 32,
  full).
- [ ] Ask your library with the on-device model deleted: "Couldn't get a
  written answer (…). Showing the matching moments instead:"; rotate while
  an answer is being written: it arrives (RF 34, partial).

## 9. How to report a failure

- [ ] **Stop at the failing step.** Capture before retrying: a second try
  can change the state you need to show.
- [ ] **Screenshot:** `adb exec-out screencap -p > ~/recap-test/<step>.png`
  (a black image means "Hide content from screenshots" is on). For
  anything that moves: `adb shell screenrecord /sdcard/<step>.mp4` (Ctrl-C
  to stop, at most 3 minutes), then `adb pull /sdcard/<step>.mp4`.
- [ ] **In-app crash report:** after a crash, the next launch offers "Recap
  crashed last time" or "Recap stopped unexpectedly last time" → **Share
  report…** → send it to yourself. At any time, Settings → **Report a
  bug** shares a "Recap bug report" with the app version and build ("App:
  Recap 3.25.0-beta3 (122), build …", the last part being the first seven
  characters of the commit), Android version, phone and ABI, and, when it
  asks "Attach the last crash report?" and you tap **Attach**, the latest
  crash. Nothing leaves the phone unless you share it.
- [ ] **Logcat:** stop terminal 1 and keep its file. Take the lines around
  the failure:
  `grep -n -E 'FATAL EXCEPTION|ANR in com\.recap|DidNotStopInTime|com\.recap\.mobile|meetily_|SherpaEmbedder' ~/recap-test/logcat-*.txt`,
  then 20 lines either side of the hit. For a native crash, a freeze or a
  memory kill also save
  `adb shell dumpsys activity exit-info com.recap.mobile > exitinfo.txt`;
  `adb bugreport bugreport.zip` adds tombstones and ANR traces (large, and
  full of device data: keep it private).
- [ ] **Services and jobs**, while the problem is showing:
  `adb shell dumpsys activity services com.recap.mobile > services.txt` and
  `adb shell dumpsys jobscheduler com.recap.mobile > jobs.txt`.
- [ ] **Write it up** with `adb shell getprop ro.build.fingerprint` and
  `sha256sum meetily-android.apk`:

  ```text
  Step: P1-6c        Check: RETIME 1        Severity: blocker / major / minor
  Build: 3.25.0-beta3 (122), APK sha256 <first 12 characters>
  Phone: <model>, Android <version> (SDK <n>), <build fingerprint>
  Steps: 1. …  2. …  3. …
  Expected (from this plan): …
  Actual: …
  How often: 1 of 1 / 2 of 3
  Attached: screenshot, recording, crash report text, logcat lines, exit-info
  ```

- **Severity:** *blocker* = any P0 failure, a crash, lost or wrong meeting
  data, meeting content shown where the app says it is not (a hidden lock
  screen, media controls), or anything the privacy policy contradicts: do
  not upload. *Major* = a P1 path fails without data loss, or has a
  workaround: fix, or ship knowingly. *Minor* = wording or layout.
- **Privacy:** test with your own or licensed audio. Crash reports and bug
  reports can hold meeting names and fragments of text; read them before
  sending them to anyone else.

## Sign-off

- [ ] Every P0 step passed on the Android 15 or 16 phone, S1.3 and S1.4
  included.
- [ ] The release gates of 3.25.0-beta3 passed: S1.3, S1.4 and S1.6, with
  7.G1 to 7.G3 on the same updated phone; 7.G4; 7.G5 and 7.G6; and the
  unlock, P0-11 on this phone and extra A's gates on every other Android
  version in reach (say here which ones: Android 10 with a PIN and no
  fingerprint matters most).
- [ ] The release gates of 3.25.0-beta2 passed, on this build: the update,
  with S1.2c before S1.3, and S1.4 and S1.6 on that phone; P0-9, P0-10, W3
  and, if you have a library of your own, W4; P0-11c, P0-12b and P1-1b;
  7.F1; P2-3's download; and, with the server of S0.4, 5.F1, 5.F4 and 7.F2
  (or the release has a written decision without them).
- [ ] The release gates of 3.25.0-beta1 passed, on this build: 7.R1 to
  7.R4, 7.S1, 7.S2 on Android 15 or later, 7.A1 to 7.A4 on a phone with 6
  GB of RAM or more, and 7.L1 to 7.L4.
- [ ] The release gates of 3.24.0-beta1 passed, on this build: 6.E2, 6.E4
  and 6.E5 with
  P0-4 on a phone with dot product, after both engine digests were
  recorded and confirmed (RELEASE_BLOCKERS.md D); 6.M1, 6.M3 and 6.M7;
  6.L1, 6.L2, 6.L4, 6.L5 and 6.L9, and 6.L7 if a phone with an app heap
  of 128 MB or less was at hand (otherwise say so here). 6.E9 is noted as
  run or as not run for want of a phone without dot product.
- [ ] The release checks of 3.23.0-beta1 have a result: S1.6 and P1-14
  passed (or P1-14 has a written decision, if no Android 9 to 12 phone
  was at hand), and P1-15's checks 1 to 5 passed, or the approved
  certificate stays described as untested.
- [ ] Every other P1, P2 and section 5 to 7 failure has a
  decision: fix before upload, or ship.
- [ ] The logcat file and notes are kept with the APK's SHA-256.
- [ ] In PLAY_RELEASE.md §11 "Device checks", the items covered in
  **full** are ticked, and the partial ones carry a dated note instead.
- [ ] The demo videos are saved for the Play Console declarations.
- [ ] Section R passed on the build being uploaded.
- [ ] The phone is back to normal (W4).

## Legend: "Covers" codes

Codes name the groups under PLAY_RELEASE.md §11 → "Device checks"; the
number is the position of the checkbox in that group. **PD** = §11 →
"Product decisions".

| Code | Device checks group |
|---|---|
| T36 | Target API 36, large screens and back |
| E2E | Edge-to-edge |
| PRIV | Privacy and the on-device default |
| DEVAUD | Device audio (Android 15 QPR1+ or Android 16) |
| AISAFE | AI safety |
| SETUP | First-run setup and device fit (3.16.0-beta1) |
| MARK | Mark moment (3.16.0-beta1) |
| MPROC | Background transcription as mediaProcessing (Android 15+) |
| HSEARCH | Home search and lighter loads (3.16.0-beta1) |
| EXIT | Exit-record crash reports (Android 11+) |
| JNI | JNI-only native exports (3.16.0-beta1) |
| ENG | Engines, prompts and KleidiAI (3.17.0-beta1) |
| VAD | Speech detection (3.17.0-beta1) |
| CTX | Longer window for small models and the leaner Gemma cache (3.17.0-beta1) |
| OPTIN | New opt-in models (3.17.0-beta1) |
| OPEN | Opening a meeting off the main thread (3.18.0-beta1) |
| STOR | Storage, Remove audio, automatic clean-up and multi-select (3.18.0-beta1) |
| LANG | Meeting language (3.18.0-beta1) |
| FIND | Search that lands on the moment, and Find in meeting (3.18.0-beta1) |
| REPL | Find & replace (3.18.0-beta1) |
| SHERPA | sherpa-onnx v2.0.3 and speaker models (3.19.0-beta1) |
| CONT | Continuing interrupted transcriptions (3.19.0-beta1) |
| EXP | Exports (3.19.0-beta1) |
| NATLIB | One native library per CPU level (3.19.0-beta1) |
| CV | Clear voice (3.19.0-beta1) |
| IMP | Importing video, several files and transcripts (3.19.0-beta1) |
| LU | Live Updates (3.20.0-beta1) |
| PLAY | Background playback (3.20.0-beta1) |
| TRASH | Recently deleted (3.20.0-beta1) |
| SUMS | Several summaries per meeting (3.20.0-beta1) |
| PASS | Remove a passage (3.20.0-beta1) |
| RETIME | Re-time words (3.21.0-beta1) |
| START | Start-up and the Baseline Profile (3.21.0-beta1) |
| A17 | Android 17 and 18 readiness (3.21.0-beta1) |
| RF | Pre-release review fixes (3.22.0-beta1) |
| SEC | Security fixes (3.23.0-beta1) |
| ENGUP | Engine upgrade: llama.cpp v1.1.1 and whisper.cpp 140136ef (3.24.0-beta1) |
| BIGLIB | Large libraries (3.24.0-beta1) |
| MICOFF | Microphone off during a pause (3.24.0-beta1) |
| RECSAFE | Recording that says when it cannot save (3.25.0-beta1) |
| SCREEN | The recording screen may turn off (3.25.0-beta1) |
| LLMFIT | On-device AI: fitted prompts, faster reading, the model kept (3.25.0-beta1) |
| LISTS | Lists and background starts (3.25.0-beta1) |
| RESTORE | Backups, saved voices and the home list (3.25.0-beta2) |
| FILES | Exports, attached files and the lock screen (3.25.0-beta2) |
| AISEND | AI engines, the private endpoint, the weekly digest and model downloads (3.25.0-beta2) |
| AITEXT | Action items, notes and AI answers (3.25.0-beta2) |
| IMPORTS | Imports from other apps (3.25.0-beta2) |
| PINS | Model downloads and their checksums (3.25.0-beta3) |
| SPEAK | Speaker models whose files were replaced (3.25.0-beta3) |
| ASKREC | A recording left over after an accuracy check (3.25.0-beta3) |
| EDITS | Changes on a full phone (3.25.0-beta3) |
| LOCK10 | App lock on Android 10 (3.25.0-beta3) |
| A11Y | Accessibility |

## What this plan leaves out

On purpose, and why; the §11 items stay open for another pass.

1. Debug-build-only checks: native kill -11 and ANR injection (EXIT 1, 2),
   truncated model files (SHERPA 5), a corrupted meeting JSON (OPEN 7),
   leftover `.part` files (CV 2 tail, PASS 11), a planted passage swap
   marker (PASS 17), a speaker model whose file is gone before Recap starts
   (SHERPA 4 tail; 7.G10 deletes one in the list), the share file
   in `cache/shares` and `clearvoice-probe.m4a` (RF 39, RF 41 tails), a
   live model that fails to load (RF 16 tail), and a check that fails
   because its clear-voice copy was removed (RF 25 tail: the app refuses
   to delete a copy a queued check needs), an on-device AI file swapped
   for a model of another kind, which must be refused before it loads
   (SEC 17's negative test), and a device-audio capture made to fail on
   its own (SEC 13's last part). `run-as` does not work on the release
   APK.
2. Hardware matrices: 4/6/12 GB phones, Cortex-A53/A73, i8mm/SVE/SME2, 16
   KB pages, the x86_64 emulator, vendor AAC encoders (SETUP 1, ENG 3, VAD
   10, SHERPA 6, NATLIB, PASS), and the 6 GB on-device AI check (RF 29).
   Extra A covers only one older phone.
3. Model sweeps and measurements (hours of work and GBs of downloads, and
   they measure rather than pass or fail): all 15 LLMs' chat templates and
   prompt injection (ENG 1, 2), the opt-in models (OPTIN 1-6), KleidiAI and
   performance A/B (ENG 3, 4), 8K window quality and memory (CTX 1-3), VAD
   timing (VAD 6), 2-hour timing and battery runs (CV 1, PASS 2, RETIME
   14), cold-start and Baseline Profile timing (START 1-4). P0-4 keeps one
   model's load and prompt log lines as a smoke signal.
4. Languages and other engines: LANG 1-10, how well Parakeet, Nemotron,
   Ultra and the speaker models do (SHERPA 1-3; 7.G3 and 7.G4 only use
   ResNet34 and Parakeet v3 once), Whisper accuracy against 3.16 (ENG 5, 6),
   VAD comparisons (VAD 3-5, 7-9), Re-time words refusing non-English
   (RETIME 4), the start-over language and Parakeet spacing fixes (RF 27,
   RF 28). Each needs about 630 MB of models and non-English audio.
5. Long or wait-heavy checks: the charger queue and unplug/replug (MPROC 3,
   CONT 1 apart from the seam, CONT 12, CV 9 tail), playback paused for 10
   minutes (PLAY 13 first half), the 200-meeting library export, SD card,
   Word/Google Docs and VLC (EXP 1-8 in full), "Don't keep activities"
   (OPEN 5), low storage (PASS 12), 96 kHz and 5.1 imports (PASS 10), MP3
   continue (CONT 13), a long VBR MP3 voice window (RF 26), the Android 15
   dataSync timeouts (RF 30, RF 47), a stalled download (RF 43) and the
   Word re-timing space check with a queue (RF 46).
6. Narrower edge cases: CONT 4-11, REPL 2-4/6/8, SUMS 3/5/9/11, LU 5 and
   LU 6 batch segments, TRASH 2/4/8/11, RETIME 3/7/10/11, the
   RESTRICT_LOCAL_NETWORK reboot checks (A17 1, 2), anything needing a
   targetSdk 37 build (A17 4, and the approved certificate's check 1 again
   under that build's certificate rules), a microphone unplugged
   mid-recording (RF 17), a live recording killed mid-meeting and a new
   recording started from the tile after a kill (RF 15 tails), a load
   still running 60 s after Finish, a Finish during a live-model load with
   "Keep meeting audio" on (RF 16 tail), and the 3 s audio-close fallback,
   quick starring during an import (RF 7), ticks during Enhance notes (RF
   35), Clear voice and Remove a passage under the shortened daily limit
   (CV 11, PASS 21 tails: P2-2 runs it on an import, a check and Re-time
   only) and cancelling the first-run summary download from its
   notification (SETUP 6 tail).
   From 3.23.0-beta1: backups, shares and captions made by hand to get
   past the new checks (a backup whose files belong to other meetings or
   whose entries go over the limits, captions written to slow the reader
   down, and old RECAPBK1 backups), which only the unit tests on a
   computer cover; a phone
   that an older build left with hundreds of reminder alarms; a reminder
   notification an older build posted, then Delete permanently; the
   speech service's choice held for the whole recording when its switch
   changes during one; and a camera photo that arrives after its
   recording ended (a known follow-up in PLAY_RELEASE.md §11). From the
   review fixes: a meeting an older build restored from a hand-made
   backup that names another meeting's recording (which erasing now
   leaves for that meeting), a crash report dated ahead that brings an
   older one back to the launch prompt, a share whose transcript room
   was used up exactly, a document named from the export folder Recap
   holds, the Android 12 and 12L launches Android reads before Recap's
   check (a known follow-up), and a phone left unlocked on waking with an
   attachment's viewer on top.
7. Outside the risk list: calendar nudges and pre-fill beyond 5.G5, the
   pre-meeting brief and the digest beyond 5.G7, Ask your library beyond
   extra E and 5.G7, the widget and shortcuts beyond 5.A1 and 5.D1, and
   home search by tags and attachments (HSEARCH beyond the photo search).
8. The upgrade from 3.23.0-beta1 or older (RF 31's upgrade half, the old
   example address, and the 3.23.0-beta1 update path's reminder alarms
   and shorter backup passphrases): the previous build is now 3.25.0-beta2,
   and 1.1 starts its library on 3.24.0-beta1 and takes it through
   3.25.0-beta2. The update straight from 3.24.0-beta1 or 3.25.0-beta1 is
   not tried. 6.L2 still updates a test phone from 3.23.0-beta1.
9. Work that is not a phone check: moving the signing secrets into the
   `android-signing` environment and the dry-run tag (RELEASE_BLOCKERS.md
   A5 to A7 and B1); extra C reads the signer of the bundle that tag
   builds. Confirming the 15 on-device AI model kinds against the files
   themselves is done, and so is recording the two engine digests of
   3.24.0-beta1 from the first CI build and confirming them with the next
   (both: RELEASE_BLOCKERS.md D).
10. From 3.24.0-beta1, kept to (+) steps or left out: the full sweep of
   15 models (6.E2b), measurements against 3.23.0-beta1 (6.E8, 6.E10),
   a phone without dot product (6.E9: without one, weights staying in the
   file mapping there is unverified), the cache-file checks that read
   `cache/library-cards` (6.L9, 6.L10, 6.L12; they need a debuggable
   build), and the slowest pauses (6.M5). The privacy-sensitive
   microphone was deferred (PD), so nothing tests it; the voice-profile
   capture did not change.
11. From 3.25.0-beta1, kept to (+) steps or left out: an encoder that
   fails or hangs during a recording, which needs a rooted phone
   (RECSAFE 9; the retries and the hang are covered by unit tests with a
   stand-in encoder), a live model that does not load on a phone short
   of space (RECSAFE 10, which needs a debuggable build), live words on
   a full phone (7.R6), the battery the screen saves (calculated, not
   measured), a 4 GB phone, Gemma, 3B and larger models and scripts such
   as Chinese (7.A7 to 7.A10), and the small-heap and TalkBack checks of
   the lists (7.L7, 7.L10).
12. From 3.25.0-beta2, kept to (+) steps or left out: most of the new
   limits, on files, on imports and on AI replies, which the unit tests on
   a computer cover; an import left alone for the ten minutes after which
   it ends by itself (5.A7 cancels one); an AI server at a private IPv6
   address, which not every router gives out (5.F19), and the engine changed
   during a run (5.F20); a deleted voice (5.E5), more than 50 late reminders
   (5.C11), a very long meeting (7.F3) and an attachment that finds no
   space (5.I6); audio that stays because its removal could not be stored
   (7.R6); what Recap says when enhanced notes, topics or re-timed words
   cannot be stored, or when Follow-ups cannot read the items for the
   calendar; a storage app that refuses to let a file be replaced; a photo
   whose file is damaged; and what Recap says when an export, the weekly
   digest or Follow-ups need more memory than there is.
13. From 3.25.0-beta3, kept to (+) steps or left out: a model file that is
   not the one Recap expects, which cannot be produced on a phone with
   this APK and which the unit tests on a computer cover; a model its
   publisher has withdrawn; a speaker model that was downloaded before 7
   December 2026 (7.G3 has today's file under the old name), and voices
   restored from an older backup (W3 (+)); a download of Parakeet v3
   stopped close to its end (7.G8) and a word re-timing model stopped
   while it unpacks (7.G9); the question about a recording with
   screenshots blocked, for two meetings, on a full phone, or when nothing
   of the end was accepted (7.G11);
   turning the phone while a change is not saved (7.G12); a name with a
   comma in it on a meeting's page, which the unit tests cover; and
   Android 10 with a fingerprint set up (extra A).

Also known and minor, from reading the code: the first transcript after a
recording is posted by ImportService as a check, so its notification reads
"Checking <name>" while the home card says "Importing <name>"; and
Follow-ups' .ics export with nothing open says "No open action items." but
leaves the empty file the picker created. From 3.23.0-beta1, while the
app lock holds, the lock screen and the shade still show Play and the
15-second skips: Play does nothing and says nothing, and the skips do the
same while the audio is paused; and with a screen-filter or chat-bubble
app drawing over the screen, the share question's Add does nothing and
says nothing (pause that app first). And on Android 9 and later, when the
transcript is drawn again while a note is being typed on a meeting's page
(when a speaker run ends, for example), the cursor moves to Attendees:
the note keeps its text, but what is typed next lands there.
