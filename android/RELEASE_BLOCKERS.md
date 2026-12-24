# Release blockers: Recap 3.25.0-beta1

Dated 2026-12-24. This file sorts the owner checklist in
[PLAY_RELEASE.md](PLAY_RELEASE.md) section 11 by what blocks the first
Google Play submission. It reflects **3.25.0-beta1** (versionCode 120):
four bug fixes and the improvements the owner approved from an efficiency
review, made in three lanes (recording, on-device AI, and lists and
background starts), each reviewed and fixed, plus two build changes
(library texts in English only, and the APK published only as a release
asset). The version bump is its own commit (`5ef4759`), and the lanes are
merged on this branch (`97e357a`; the commits are in D). It fixes the
silent loss of a recording in code: a recording whose audio could not be
saved used to go on showing "Recording" and could end as an empty
meeting; now it says so and stops, or goes on with its live words. Its
phone gates are open (A18). CI has built and published it (D, the
3.25.0-beta1 table). 3.24.0-beta1 (versionCode 119: llama.cpp v1.1.1 with
whisper.cpp `140136ef`, library loading in bounded memory, and the
microphone off during a pause) is the previous release; CI built and
published it, and nothing in it has run on a phone either. This file is a
snapshot: PLAY_RELEASE.md remains the source of truth.

**Where the items come from.** Sections 1 to 10 of PLAY_RELEASE.md have no
checkboxes, so every open item is in section 11. Some prose steps in
sections 1 to 10 also block the first upload; they are added here and
marked *prose*. Items are named by their PLAY_RELEASE.md section and first
words, not by line number: line numbers move with every edit.

**How each item was checked.** Against:
- the merged app code of 3.25.0-beta1 (`97e357a`: the three lanes, the
  build changes and the bump) and its JVM tests, compiled and run locally
  as described for 3.24.0-beta1 below: 2,318 tests passed with the
  last fix (`7a39311`), up from 2,172. The new `llama_jni.c` lines were
  run on an x86 desktop only;
- the first two CI builds of 3.25.0-beta1 (D, its table): runs
  51528336923 on `97e357a` and 51533786924 on `7a39311` passed their
  build, sign and publish jobs on 2026-12-24;
- for 3.24.0-beta1, the app code at `cf4c981` (3.23.0-beta1 plus the three
  merges and the bump), and its JVM tests, compiled and run locally against
  Android's implementation jar and hand-written AndroidX stubs (2,172 tests
  passed, up from 2,087 at 3.23.0-beta1). That run compiles no
  resources and no native code; the two CI builds below do;
- the first two CI builds of 3.24.0-beta1 (D, the 3.24.0-beta1 table). Run
  49710727963 (Build Android APK, started by hand on `6bc915d` on
  2026-12-16) passed its build, sign and publish jobs: 2,172 unit tests,
  the first native build of llama.cpp v1.1.1 and whisper.cpp `140136ef`
  with NDK r27, the ggml pair step and the export check. It printed both
  engine archive digests and published the signed APK as `bcc1c51`.
  Run 49713024495, on `6f31aef`, which records those digests exactly as
  printed, passed every job, matched both digests and built the same APK
  byte for byte;
- the published 3.24.0-beta1 APK (`bcc1c51`, the release asset): its
  signer, and a manifest whose permissions and services are identical
  to 3.23.0-beta1's (D, the 3.24.0-beta1 table);
- the 3.23.0-beta1 release build: the branch build of its merge
  (`901b335`) passed every job, and its publish job committed the signed
  APK as `a12c5d7` on 2026-12-05;
- the build pipeline as it was for 3.23.0-beta1, plus the new "Check
  both engines carry the same ggml" step in both workflows, checked by
  `EnginePairTest`, by running the configure-time check in CMake script
  mode (3.22.1 and 3.28.3) on the two engines' fetched sources, and in
  Build Android APK by the two CI builds above; the release workflow's
  copy has not run yet (B1). 3.25.0-beta1 changes one part of it, Build
  Android APK's publish job (no checkout, no commit to the branch); it
  passed in both of that release's builds.

GitHub Actions was turned off for the repository from 2026-12-11 (the
push of `cf4c981` started no build) until the owner turned it back on
on 2026-12-16. Since then the two CI builds above have built
3.24.0-beta1 and published its APK, and both engine digests are
recorded and confirmed. 3.25.0-beta1 keeps the same engines and digests,
and both of its CI builds matched them. No AAB has ever been built by CI
(B1, the dry run, waits for the owner's go-ahead), and nothing in
3.24.0-beta1 or 3.25.0-beta1 has run on a phone.

**What the classes mean**

- **A. Blocks the first submission, and only the owner can do it.**
- **B. Blocks the first submission, and Claude (the maintainer) can do it
  in the repository.**
- **C. Can wait.** It has two parts:
  - **C1:** do it before the production (paid) rollout. It does not have
    to be done before the internal or closed test upload. If you go
    straight to production (an organization account skips the closed
    test), treat C1 as A. With a personal account, the health scope (A1)
    can make one C1 item blocking.
  - **C2:** after the first upload, or later.
- **D. Stale or already done**, with the evidence. What 3.25.0-beta1
  fixes in code is at the top of D, then the items resolved for
  3.24.0-beta1, with their commit, then those
  resolved for 3.23.0-beta1, then those the 3.22.0-beta1 review fixes
  resolved.

## Counts

| Class | Open checklist items | Prose steps (sections 1–10) | Not in the checklist |
|---|---|---|---|
| A. Blocks, owner only | 13 | 7 | 1, plus the device pass and its gates and release checks (A18) |
| B. Blocks, Claude can do | 2 | 0 | 0 |
| C. Can wait | 92 (C1: 35, C2: 57) | 0 | 5 known leftovers, plus the Accessibility checks in C1 |
| D. Stale or done | 12 | 4 | 0 |
| **Total** | **119** | **11** | |

3.25.0-beta1 adds 7 items (1 in A, 3 in C1, 1 in C2, and 2 now ticked,
so 5 of them are open): in A, its release gates on phones (A18); in C1,
the decisions on audio that cannot be saved and on the screen during a
recording, and the review of its strings; in C2, the on-device AI
decision. The ticked ones are the version bump (`5ef4759`) and the CI run
of its release commit (D). The dry-run item (B1) now names the
3.25.0-beta1 commit.

3.24.0-beta1 added 9 items (1 in A, 3 in C1, 2 in C2, and 3 now ticked,
so 6 of them are open): in A, the release gates on phones (A18); in C1,
the decisions on the microphone during a pause and on large libraries,
and the review of its two new strings; in C2, the deferred
privacy-sensitive microphone and the engines decision. The 3 ticked are
the version bump (`cf4c981`) and, in D's 3.24.0-beta1 table, the CI run of the
release commit and recording the two engine digests (B1 until CI built
3.24.0-beta1 on 2026-12-16). It also ticks 3 that were open in
3.23.0-beta1's count (D, the 3.24.0-beta1 table): the CI run of
3.23.0-beta1 (was
B1 there), the llama.cpp bump (was C1, done in code and still blocking
through A18), and the library listings follow-up (was C2). D also lists
two parts of items that stay open (the nlohmann/json half of a licence
item, the backup-name half of a product decision); the 3.23.0-beta1
model-files decision stays open in C2, with its llama.cpp half marked
superseded.

Not triaged here:
- The 418 open **Device checks** under section 11, 42 of them new for
  3.25.0-beta1 (four groups: a recording that says when it cannot save,
  the recording screen, on-device AI, and lists and background starts;
  their gates are A18), 43 for 3.24.0-beta1 (three groups: the engine
  upgrade, large libraries, and
  the microphone off during a pause; their gates are A18) and 17 for
  3.23.0-beta1 (its "Security fixes" group, which the review fixes
  extended in place: three gates and three more release checks, see
  A18). Run [DEVICE_TEST_PLAN.md](DEVICE_TEST_PLAN.md) instead (A18): it
  condenses them into one pass, and says which ones a step covers in
  full.
- The 24 items already ticked in section 11 (the version bumps from
  3.22.0-beta1 to 3.25.0-beta1 among them, the one that D lists as
  resolved for 3.25.0-beta1 and the five for 3.24.0-beta1).

## A. Owner only, in the order to do them

1. **Developer account type and Play Console state** (not in the
   checklist; PLAY_RELEASE.md leaves it open)
   - Do: check whether the Play developer account is personal or an
     organization, and that `com.recap.mobile` does not exist in Play
     Console yet (or, if it does, that it is Paid).
   - Why: a personal account created after November 2023 needs the
     12-tester, 14-day closed test before production (A19). Play Console
     Help, "Choose a developer account type" (answer 13634885), requires an
     organization account for "Health apps, such as medical apps and human
     subjects research apps", so on a personal account the Medical answer
     in A12 can bring an "Organization account required" rejection. Either
     get an organization account (it needs a D-U-N-S number, which takes
     time) or settle the health scope first, which makes the C1 item on
     distributing Gemma 3, MedGemma and Llama (and HAI-DEF terms 3.1.3 and
     3.2) blocking: whether MedGemma and the clinical templates stay in
     the paid app.
2. **Payments profile** (§9 step 1, *prose*)
   - Do: Play Console → Settings → Payments profile. Enter your business
     or individual details, tax forms and payout bank account.
   - Why: verification can take days, and nothing paid can ship until it
     clears, so start it early.
3. **Create the app as Paid** (§3, *prose*)
   - Do: Play Console → Create app. Name it Recap, choose App, and choose
     **Paid**. Keep Play App Signing, which is the default.
   - Why: a free app can never become paid, and every App content page
     below (A11 to A15) exists only once the app does.
4. **Upload key backup** (§1, *prose*)
   - Do: confirm that a private, offline copy of `recap-upload.keystore`
     and its password exists (a password manager, say).
   - Why: CI and the APK prove the secrets work (D), but not that a backup
     exists. Losing the key breaks in-place sideload updates, and resetting
     the Play upload key needs Play support. A5 also needs the values
     from it.
5. **Signing secrets in the `android-signing` environment** (§11
   Version and build, "Move the four signing secrets"; §1 step 1)
   - Do, now that the pipeline is green on 3.24.0-beta1 (D): in
     GitHub → Settings → Environments → `android-signing`, add
     `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`,
     `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` as environment
     secrets, with the values from the backup (A4). Run a branch build:
     its Sign job must print "Keystore present" and Publish APK must
     pass. Then delete the four repository secrets and run a branch
     build again, with the same two checks.
   - Why: the new workflows keep the key out of every job that builds,
     but while the secrets are repository secrets, an older workflow
     file, started by an `android-v*` tag or a manual run on a commit
     from before 3.23.0-beta1, still decodes the key in a job that runs
     Gradle and fetched engine code. Deleting the repository copies is
     what closes that. On a private repository on GitHub Free,
     environment secrets are not offered (as far as was known when this
     was written; not checked against GitHub's current plans), so this
     step cannot be done there; this repository is a public fork, where
     they are.
6. **Deployment branches and tags for `android-signing`** (§11 Version
   and build, "In the same environment, allow only"; §1 step 2)
   - Do: in the environment, under Deployment branches and tags, choose
     Selected branches and tags and add the Android branch
     `claude/meeting-summarizer-android-apk-41ewdo` and the tag pattern
     `android-v*`. A required reviewer is optional (§1 step 4: every
     sign job then waits for you, an approval later than 3 days fails,
     and a waiting run holds back newer pushes).
   - Why: runs from any other branch then cannot reach the secrets. If
     the Android branch is left out, every branch build fails in its
     sign job.
7. **Tag ruleset for `android-v*`** (§11 Version and build, "Add a tag
   ruleset"; §1 step 3)
   - Do: Settings → Rules → Rulesets → New tag ruleset, targeting
     `android-v*`, restricting creation, updates and deletion to you
     (and any maintainer you trust).
   - Why: a release tag is what A6 lets through to the key.
8. **Support email** (§11 Placeholders, "Replace `support@example.com`")
   - Do: create the address you will put on the Play listing. Send it to
     Claude, or replace it yourself in two places:
     - `support_email` in `android/app/src/main/res/values/strings_support.xml`
       (still `support@example.com`);
     - the Contact placeholder at the end of `docs/privacy-policy.md`.
   - Why: the in-app privacy policy, the Report AI output emails and the
     listing's required contact email all use it. It is compiled into the
     app, so it has to be in the build that is uploaded (A19).
9. **Effective date** (§11 Placeholders, "Set the effective date")
   - Do: choose the date. It goes in `privacy_policy_effective_date` in
     `strings_privacy.xml` (still `[effective date]`) and at the top of
     `docs/privacy-policy.md`. Claude can make both edits once you send the
     date.
   - Why: otherwise the published policy and Settings → Privacy policy
     both show a placeholder. 3.23.0-beta1 changed the policy text in
     many places (the same in both copies), its review fixes changed it
     again, 3.24.0-beta1 adds the home list's card cache and the
     microphone during a pause, and 3.25.0-beta1 says which other screens
     use that list, so pick the date after this release's final text.
10. **Host the privacy policy and Terms of Use** (§11 Placeholders, "Host
    the privacy policy"; after A8 and A9)
    - Do: follow §3: GitHub Pages from the Android branch,
      `claude/meeting-summarizer-android-apk-41ewdo`, folder `/docs`. Check
      `…/privacy-policy` and `…/terms-of-use` in a private window, then
      enter the policy URL under Policy → App content → Privacy policy and
      link the terms from the listing's website or description.
    - Why: Play Console requires a privacy policy URL. The repository side
      is done (D: `docs/terms-of-use.md` and the corrected §3); only the
      Pages setting, which needs the repository owner, is left.
11. **App content basics** (§3, *prose*). Play needs these answers before
    it reviews a release.
    - Do, in Play Console → Policy → App content:
      - App access: "All functionality is available without special access".
      - Ads: No.
      - Content rating questionnaire: Utility/Productivity. Answer each
        question on its merits (including any about AI-generated content);
        expect an "Everyone" rating, as §3 says.
      - Target audience: 18+ (or 13+), not children.
      - News: No. COVID-19: No. Government: No.
      - Financial features: no financial features. This form is required
        for every app, test tracks included, and §3 does not list it.
      - Advertising ID: No. The manifest declares no
        `com.google.android.gms.permission.AD_ID`, and the 818d523 APK's
        merged manifest has none either; no release since adds a
        permission.
12. **Health apps declaration** (§11 Play Console declarations; see also §3)
    - Do: App content → Health apps → Medical → Healthcare Services and
      Management. Do not choose Clinical Decision Support or Medical Device.
      Describe the fixed, non-AI disclaimers. Settle A1 first.
    - Why: every app must complete this form, test tracks included. With
      the clinical templates and MedGemma in the app, "no health features"
      is hard to defend.
13. **Data safety** (§11 Play Console declarations; the answers are in §4)
    - Do, in App content → Data safety:
      - Does the app collect or share user data: Yes.
      - Declare App info and performance → Diagnostics, and Device or other
        IDs: collected, not ephemeral, required, purpose Analytics.
      - Decide "shared". §4 suggests the cautious Yes, for Analytics.
      - Encrypted in transit: Yes.
      - Deletion request: most likely No.
    - Why: ML Kit text recognition sends Google diagnostics, so "No data
      collected" would be false.
    - Checked: the 818d523 APK's permission list matches §5, with no
      `ACCESS_LOCAL_NETWORK`. §4 was re-checked for 3.22.0-beta1, for
      3.23.0-beta1, for 3.24.0-beta1 and for 3.25.0-beta1: no permission,
      data type or
      network path was added, and nothing new leaves the phone (the
      network fingerprints and an approved certificate stay in the
      phone's settings; 3.24.0-beta1's card cache stays in its cache
      storage and in no backup).
14. **AI-generated content: the reporting flow** (§11 Play Console
    declarations)
    - Do: decide whether Report AI output meets Play's requirement that
      users can report "without needing to exit the app". The reason and
      comment are collected in an in-app dialog, but the report is sent
      from the user's own email app: `AiReport.kt` opens a `mailto:` draft,
      or copies the report to the clipboard if there is no email app.
    - Why: if Play decides this counts as leaving the app, review fails,
      and an in-app reporting channel has to be built first.
15. **Foreground service declarations and demo videos** (§11 Play Console
    declarations; the wording is in §5)
    - Do, in App content → Foreground service permissions. Nothing exists
      in Play Console yet, so every declaration is a first one:
      - mediaProcessing (ImportService, ClearVoiceService, PassageService
        and AlignService) and mediaPlayback (PlaybackService): §5 has ready
        wording and a video plan for each.
      - microphone, mediaProjection and dataSync: §5 has one-line
        justifications only, so write full declarations. dataSync covers
        model downloads, summaries, enhanced notes and speaker suggestions
        (ModelDownloadService and SummaryService are dataSync only), plus
        import, transcription, Clear voice, Remove a passage and Re-time
        words on Android 14 and lower (the four mediaProcessing services
        are declared `dataSync|mediaProcessing`).
      - The microphone declaration should also cover the end of a
        recording (3.22.0-beta1): after Finish or a swipe from Recents
        (now a Finish), RecordingService stays in the foreground,
        capturing nothing, with a "Finishing transcription…"
        notification. It stays while the last live words are
        transcribed: 15 s at most, as in 3.21.0-beta1, or up to 60 s
        when Finish came while the live model was still loading. It
        then stays for the moment it takes to save the meeting, close
        its audio file (3 s at most) and start or queue its transcript,
        check or summary. In device-audio mode the media projection
        (and Android's capture indicator) also stays until then;
        capture itself stops at Finish. Say so in the mediaProjection
        declaration too, and, from 3.23.0-beta1, that a device-audio
        capture that ends by itself releases the projection at once.
      - 3.23.0-beta1 adds no type. Pause, Finish, Cancel and Stop on
        Recap's notifications now ask for the unlock on a locked phone
        (Android 12+), which a video recorded on a lock screen will show.
      - 3.24.0-beta1 adds no type either. While a recording on the
        on-device engine is paused, the service stays in the foreground
        with the microphone off (§5 says so under RECORD_AUDIO).
      - 3.25.0-beta1 adds no type either. The same holds for a recording
        that stopped because its audio could not be saved, until Finish;
        and the recording screen may now turn off by itself, so set a
        longer screen timeout before recording a video.
    - Then record the videos (unlisted YouTube is fine). Only the
      mediaProcessing videos need an Android 15+ phone; plan the
      mediaProjection and dataSync ones too. DEVICE_TEST_PLAN.md walks
      every one of these paths and says where to capture them with
      `adb shell screenrecord`.
    - Why: Play requires a declaration for every foreground service type an
      app targeting Android 14+ uses.
16. **Store listing** (§6, *prose*). Required before a release can be
    reviewed.
    - Do, in Main store listing:
      - name and short description (§6);
      - full description from `PLAY_LISTING.txt` (3,993 characters, under
        the 4,000 limit; unchanged since 3.21.0-beta1);
      - 512×512 icon and 1024×500 feature graphic: §6 says they are
        "delivered separately", and neither `play-icon-512.png` nor
        `play-feature-1024x500.png` is in the repository, so supply or
        locate them;
      - at least 2 phone screenshots from this build;
      - category Productivity;
      - contact email from A8.
    - Also decide what backs the listing's last line, "Recap is open
      source.": the repository is a public fork of Zackriya-Solutions/meetily,
      whose root `LICENSE.md` is "MIT License, Copyright (c) 2024 Zackriya
      Solutions", and `android/` has no licence or copyright statement of
      its own. For a paid app, decide (with the lawyer of the C1 terms
      review) which licence the Android code is under, or drop the line.
17. **The 15 on-device AI model architectures** (§11 Version and build,
    "Confirm, once, the architecture recorded")
    - Do, once: read `general.architecture` from the exact file each of
      the 15 `LocalLlmModels` entries downloads (any GGUF reader, for
      example the `gguf` Python package's `gguf-dump`) and check it
      against the value recorded there: `qwen2`, `llama` (Mistral 7B
      v0.3 included), `gemma3`, `gemma4` or `qwen35`, as §11 lists. Send
      Claude any difference.
    - Why: from 3.23.0-beta1 a model file whose declared architecture
      differs from its entry's is deleted after download and refused
      before loading. The values were taken from Hugging Face's
      repository-level GGUF summary, which reports one representative
      file per repository, not necessarily the catalogue's file, and not
      from the files themselves (a direct read was refused from the build
      environment), so a wrong one would make that model impossible to
      download.
18. **Device pass, the release gates and the release checks** (§11
    Version and build, "Run the release gates of 3.25.0-beta1 on phones"
    and "Run the release gates of 3.24.0-beta1 on phones"; §11 Device
    checks, through DEVICE_TEST_PLAN.md)
    - Do: run DEVICE_TEST_PLAN.md on the 3.25.0-beta1 build (the
      release asset, from `7a39311`), on one arm64
      Android 15 or 16 phone with dot-product instructions and 6 GB of
      RAM or more, plus the
      extra phones its sections 6 and 7 name where you have them, and
      decide on every failure. The gates of 3.25.0-beta1 (§11 Device
      checks, its four groups; DEVICE_TEST_PLAN.md section 7) block any
      Play upload:
      - **A recording's audio** (7.R): an ordinary 10-minute recording
        plays from start to end, a nearly full phone warns, a phone that
        fills up stops the recording, says so and keeps what was
        recorded, and a start with no room is refused with a message.
      - **The recording screen** (7.S): it turns off by itself in a
        default recording, which goes on, and stays on for device audio
        on Android 15 or later, where a locked screen would end the
        capture.
      - **On-device AI** (7.A), with Qwen 2.5 1.5B on 6 GB or more: a
        meeting of 25 to 30 minutes read whole with the uncompressed
        cache and no memory kill, the same amount of prompt read in less
        time than on 3.24.0-beta1, three questions in a row on one load,
        and the model freed when a recording starts. A slower or killed
        run here means going back to the q8_0 cache for these models too:
        tell Claude, it is a small change (`LlmPlan.f16Cache`).
      - **Lists and background starts** (7.L): meeting nudges still come
        after the update and with the setting turned off and on again,
        Storage never offers the model an unfinished transcript needs,
        and Follow-ups shows, scrolls and ticks the right rows.
    - The gates of 3.24.0-beta1 (§11 Device checks, its three groups;
      DEVICE_TEST_PLAN.md section 6), on the same 3.25.0-beta1 build,
      which carries all of them; they block any Play upload just as much:
      - **Engines** (6.E), on the phone with dot product (both engine
        digests are recorded and confirmed, D): P0-4, every
        catalogue architecture loading and answering (one model each),
        stopping a summary during its prompt and cancelling a
        transcription, and the same recording transcribed by each of the
        9 Whisper models. A
        failure here keeps llama.cpp v1.1.1 out of Play: tell Claude,
        who can move to a fallback pair (PLAY_RELEASE.md, Notes and
        gotchas, Native engines). On a phone without dot product, if
        you have one, check that weights stay in the file mapping (its
        log line, and no `CPU_REPACK` buffer); without one that stays
        unverified.
      - **The microphone during a pause** (6.M): the indicator goes off
        while paused (M-1), Resume from the notification with Recap in
        the background records again (M-3), and Finish while paused
        saves as quickly as from a running recording (M-7).
      - **Large libraries** (6.L), on a test phone or test profile with
        the generated library, never one with real meetings: first and
        later loads, the same list across the update, search, search
        after a rotation, and restore, plus a phone with an app heap of
        128 MB or less if one is available.
    - The gates of 3.23.0-beta1, unless they have already passed on a
      phone: three checks of §11's "Security fixes (3.23.0-beta1)" group:
      - **The share question** (its first item): a file shared to Recap
        from Files must ask "Add 1 file to Recap?" before anything is
        added. If no question appears, stop the release: the new share
        alias is not recognised, and Claude has a fallback to apply.
      - **The import screen closed to other apps** (its second item):
        starting the import screen itself from adb must fail with a
        permission denial, and the share alias with nothing to share must
        refuse with "Recap could not read what was shared. Nothing was
        added." A failure here also stops the release.
      - **The approved-certificate checks 1 to 5** (its fifth item: approve
        and use, another server at the same address refused, replacing an
        approval, a certificate without the address refused, nothing sent
        on refusal), on the newest phone available and, if possible, on
        one with Android 8 to 10. They gate the feature's description:
        until they pass, nothing may say that approving a server's
        certificate works. If any fails, tell Claude: the feature's three
        commits can be reverted, with the conflicts that the review fixes
        left in SettingsActivity, LlmClient and EndpointApprovalTest
        resolved by hand.
    - The release checks, which DEVICE_TEST_PLAN.md runs first with the
      gates (its header lists them):
      - **Installing over the previous build**, 3.24.0-beta1 (S1.3 and
        S1.4, counted as P0; §11's update-path item): on the phone that has
        the previous
        branch build, install the new APK over it without uninstalling
        (it must update in place, with meetings, models and settings),
        then play a meeting, record, let on-device transcription finish
        and make an on-device summary; reminders set on the old build
        arrive.
      - **The leftover-file sweep on that updated phone** (S1.6, counted
        as P1; part of §11's leftover-file item): every real recording,
        photo, attachment and clear-voice copy is still there afterwards.
        A real file gone is lost meeting data and blocks the release.
      - **Malformed shares on Android 9 to 12** (P1-14, §11's fourth
        item), on a second phone running Android 9 (8.1 too if
        available), each during a recording: the recording must survive
        every case, including the launches that carry one of Android's
        autofill extras or extras that cannot be read at all. A failure
        blocks the release. Without such a phone, write the decision to
        ship without it beside that item in PLAY_RELEASE.md §11 (dated,
        with who decided) before the upload; DEVICE_TEST_PLAN.md's
        sign-off asks for it.
    - Then, on the build with A8 and A9 filled in, the plan's short
      final-build re-smoke.
    - Why: nothing in 3.25.0-beta1 or 3.24.0-beta1 has run on a device
      (nor, as far as these files record, has 3.23.0-beta1); every
      expectation comes from the code and its JVM tests.
19. **First upload** (§2 and §7, *prose*; after A8, A9, A18 and B1)
    - Do:
      1. Push the `android-v<versionName>` tag on the commit that carries
         A8, A9 and the version bump, once CI is green on it (§2). B1's
         dry run used its own tag, so this name is still free; if a tag
         of this name exists anyway, delete it first (§2).
      2. Upload `app-release.aab` to Internal testing, downloaded from
         the `meetily-android-release` artifact of the run of that tag
         whose commit is the A8/A9 commit (the run page shows it), never
         from B1's dry run, whose bundle still has the placeholders
         compiled in, and never from `meetily-android-release-debug-signed`.
         This upload is also the first proof that Play accepts a bundle
         signed by the sign job.
      3. Install from the internal track (or with bundletool from the AAB)
         on an Android 8 to 14 phone and an Android 15 or 16 phone, and
         smoke-test the build Play delivers: the engines load (including
         the `libmeetily_native_v82` fallback), sherpa-onnx with
         onnxruntime, ML Kit OCR, one model download and one recording.
         The AAB stores native libraries uncompressed, while every APK
         tested so far compressed and extracted them.
      4. Read the pre-launch report, including tablets and its
         accessibility findings, and that it shows no warning about an
         unsafe trust manager or host name verifier.
      5. Add your testers under Settings → License testing.
      6. Before promoting past internal testing, run Accessibility Scanner
         and a short TalkBack pass (§7, §8 step 6).
      7. With a personal account, run a closed test with at least 12
         testers for 14 days.
      8. Archive the release artifact's `native-debug-symbols.zip`.
    - Why: this is the submission itself. Personal accounts get production
      access only after the closed test.
20. **Pricing** (§9 steps 2–3, *prose*)
    - Do: Monetization setup → join the 15% service-fee tier. Then
      Monetization → App pricing → $7.99. Leave the $4.99 sale until
      production.
    - Why: a Paid app needs a price, and the price can only be set once the
      payments profile clears.

## B. Claude can do (the maintainer, in the repository)

1. **Dry-run the release workflow and inspect the first AAB** (§11 Version
   and build, "Dry-run the release workflow", and the 16 KB item)
   - Do: push a dry-run tag, `android-v3.25.0-beta1-dryrun`, on the
     3.25.0-beta1 commit `7a39311`, whose branch build is green, once the
     owner agrees to a signed build with the stored key, and preferably
     after A5 to A7, so that the run also shows that the environment lets
     a release tag through. It was never pushed for 3.24.0-beta1;
     3.25.0-beta1 is now the better commit for it, since it is the build
     the phone checks run on. Not
     `android-v3.25.0-beta1`: that is A19's tag, on the later A8/A9
     commit, and both runs upload an artifact of the same name. The run
     warns that the tag does not match versionName, which is expected
     here; both engine digests are recorded in that commit (from
     `6f31aef`), so it gets past its first check. Its
     bundle still has the placeholder support address and effective date compiled in
     and must never be uploaded to Play; delete the tag when done (`git push --delete origin
     android-v3.25.0-beta1-dryrun` and `git tag -d
     android-v3.25.0-beta1-dryrun`). Read the whole log, then check:
     both ABIs pass `check_16kb_alignment.py`; the uncompressed `.so`
     entries of the APKs generated from the AAB (bundletool
     `build-apks`) pass `zipalign -c -P 16 -v 4`; the native debug
     symbols in BUNDLE-METADATA include `libmeetily_native_v82.so`; keep
     the `check_jni_exports.py` output for the `.aab` and record the AAB
     size under Notes and gotchas. In the sign job: "1 App Bundle(s)
     signed" with one "…app-release.aab: one signer, certificate SHA-256
     83:97:…" line. In the downloaded `meetily-android-release`,
     `keytool -printcert -jarfile bundle/release/app-release.aab` shows
     exactly one signer with the upload certificate, and `apk_cert.py`
     shows the same on both APKs.
   - Why: `bundleRelease -PuncompressedNativeLibs`, the `.aab` checks and
     the sign job's bundle signing have never run, and the 16 KB evidence
     so far covers only the arm64 sideload APK, whose libraries are
     compressed (so zip alignment did not apply to it).
2. **Fill the placeholders once the owner sends them** (A8, A9)
   - Do: put the support address and the effective date into
     `strings_support.xml`, `strings_privacy.xml` and
     `docs/privacy-policy.md` (both places for each), run the local checks
     and CI. That commit, not an earlier one, is the one to tag for A19.
   - Why: both values are compiled into the app.

## C. Can wait

### C1. Before the production (paid) rollout (35, plus the Accessibility checks)

| Item | Section | Why it can wait until production |
|---|---|---|
| Triage process for Report AI output emails | Placeholders | Reports arrive only once people use the app; have it working before paying users do. |
| Lawyer review of the Terms of Use and licence-acceptance wording | Legal | The item itself says "before the paid launch"; the terms name no legal entity. Include the licence of Recap's own code (A16). |
| Qualified review of the clinical and legal disclaimers | Legal | Needed per market before sale; the disclaimers already ship and are quoted in the Health form (A12). |
| Advice on "distributing" Gemma 3, MedGemma and Llama, and HAI-DEF terms 3.1.3 and 3.2 | Legal | Decides whether MedGemma and the clinical templates stay in the paid app. Blocking on a personal account (A1). |
| Confirm the "see model page" licences (Nemotron 3.5, Nemotron EN, TitaNet, Mistral 7B) | Legal | The labels are honest placeholders, not wrong; Claude can read the publisher pages and update `ModelLicences.kt` and `build_notices.py`. |
| Re-check the Batch 3 licence labels (Gemma 4, Qwen 3.5, Parakeet Ultra, Silero, KleidiAI) | Legal | Checks labels already in the code; Claude can check the publisher pages. |
| Approve the terms' Silero wording | Legal | Part of the terms review. |
| Check the Batch 5 licence and notices changes | Legal | Publisher pages, plus the Open-source licences screen on a phone. |
| Approve the terms' GTCRN wording | Legal | Part of the terms review; set "Last updated" in both copies of the terms (`terms_of_use.txt` and `docs/terms-of-use.md`) when it is approved. |
| Batch 7 licences: the MFA CC BY 4.0 credit, and a decision on the eSpeak NG phrase readings | Legal | The lexicon reaches the phone from sherpa-onnx's GitHub release, not from Recap; decide before paying users get Re-time words. |
| *Decision*: keep ML Kit or replace it | Product decisions | The build and the §4 answers assume it stays; decide before production if the public listing should say "No data collected". |
| *Decision*: "Meetily app" in the Markdown export | Product decisions | An old product name visible to users. The backup file names, the other place it showed, are fixed (D). Claude can change it together with ExportTextTest. |
| *Decision*: "Keep meeting audio" off now removes an audio-only recording's audio after its first complete transcript | Product decisions | Deletes user data automatically; the privacy policy now says so. Confirm before paying users rely on it. |
| *Decision*: app lock and the Recents preview | Product decisions | With Hide content off, the Recents card shows meeting text until the lock covers it, and with it off or on, the screen being reopened can show for a moment first (3.23.0-beta1 left that by decision). An attachment's viewer, closed when left with app lock on, may still show its page on Recap's Recents card (not checked on a phone). Privacy-relevant, not a Play requirement. |
| *Decision*: on-device AI beside transcription | Product decisions | Needs the 6 GB device check first; an ANR or low-memory kill there would need a gate before production. |
| *Decision*: restore asks first, "Keep this phone's" by default | Product decisions | The safe default ships; confirm the wording. |
| *Decision*: plain-http AI addresses stay allowed, behind a confirmation of the address and, on the LAN, a network check (3.23.0-beta1) | Product decisions | Already safer than 3.22.0-beta1, which used a plain-http private address without asking; confirm before production that plain http should stay at all, since it is neither encrypted nor authenticated. |
| *Decision*: approved certificates for an https server at an IP address or `localhost` (3.23.0-beta1) | Product decisions | The feature ships in the beta untested; its gate is A18's checks 1 to 5, and its three commits can be reverted if they fail. |
| *Decision*: notification buttons that end or pause work need the phone unlocked (3.23.0-beta1) | Product decisions | The safer behaviour ships; confirm the extra unlock is acceptable for recording Pause and Finish. |
| *Decision*: with app lock on, Play from outside the app does nothing while the lock holds, and seek and skip work only while the audio plays (3.23.0-beta1, as ruled in the review) | Product decisions | The safer behaviour ships; Pause and Stop always work. |
| *Decision*: accept the AI reply limit, or schedule a bounded HTTP client (3.23.0-beta1, from the review) | Product decisions | A header line that never ends can still run the app out of memory, and another part of it (a recording) can be the one to fail. Only an endpoint the user set up, or whoever answers at a plain-http address, can send one; decide before paying users rely on the build, and never describe replies as unable to close the app. |
| *Decision*: every share or Open with from another app asks "Add N files to Recap?" (3.23.0-beta1) | Product decisions | The safer behaviour ships; one tap more per share. |
| *Decision*: calendar prefill keeps invitations the user has not answered, cleaned and capped (3.23.0-beta1) | Product decisions | Matches how people use invitations; the cost is that a short line from an invitation's author can reach an AI prompt as a name. |
| *Decision*: 10-character minimum for new encrypted backups, key derivation unchanged (3.23.0-beta1) | Product decisions | Old backups still restore; a stronger key derivation would need a new file format. |
| *Decision*: branch builds keep being signed with the upload key (3.23.0-beta1) | Product decisions | Lets each beta install over the previous one; who can push to the Android branch decides what gets signed, so keep that list short. |
| *Decision*: the microphone during a pause: off on the on-device engine, device audio excepted, three restart tries then paused with a message (3.24.0-beta1) | Product decisions | The behaviour ships behind its gates (A18: M-1, M-3, M-7); confirm its costs before paying users rely on it: a small clock drift per pause that can move a mark by a line, a failed Resume explained only on the recording screen, and the changes on Android 8 and 9 (a Resume while another app records fails) and 10 and later (a resumed Recap takes the sound from a background recorder). |
| *Decision*: the limits of large-library loading (3.24.0-beta1) | Product decisions | Each is documented in the README (Large libraries); the owner should know them before paying users with large libraries or small phones rely on the build: caption imports left out of the home list on 80 MB heaps, Ask quoting three instead of four on small heaps, seconds-long searches on libraries over the budget, a background re-read on most returns on Android 14 and later, the full re-read after every update, and a discard reading the card cache on the main thread. |
| *Decision*: a recording whose audio cannot be saved stops and says why, or goes on with live words only; without live words no start below about 15 MB free, and warnings below about 60 and 30 MB (3.25.0-beta1) | Product decisions | The safer behaviour ships behind its gates (A18). Confirm the three figures and the known limits before paying users rely on it: a hung encoder is noticed only after some tens of seconds, and a Finish before that does not say that the audio from the hang on is missing; an encoder slow to start can leave the transcript to be started by hand, and one that never starts, with a Finish before Recap has noticed, leaves the meeting without audio and without a word; sound can still be dropped without a word when the encoder or the storage is slower than it; a meeting that cannot be saved on a phone still full at Finish is not reported; and a transcript run by hand on the shorter audio could replace complete live words. |
| *Decision*: the recording screen may turn off by itself, except for live words and device audio (3.25.0-beta1) | Product decisions | Saves battery (calculated, not measured) at the cost of more unlocks: the star, notes, photos and Finish need the phone unlocked once the screen is off. Confirm, or ask for a switch that keeps it on. |
| Review the 3.25.0-beta1 strings on a phone | Product decisions | Wording only: storage and audio messages, the "Not recording" dialog, the home caption after a stop ("Recording stopped — tap to return"), and the two notes under the clock, for the microphone and for device audio. |
| Review the 3.24.0-beta1 strings on a phone | Product decisions | Wording only: "Searching…" and the failed-Resume status. |
| Review the 3.23.0-beta1 strings on a phone | Product decisions | Wording only; many are new questions at Save and on sharing. |
| Review the Batch 7 strings on a phone | Product decisions | Wording only. |
| Review the Batch 6 strings on a phone | Product decisions | Wording only; LiveUpdatesTest already enforces the 6-character chip limit. |
| Review the Batch 5 strings on a phone | Product decisions | Wording only. |
| Accessibility Scanner and TalkBack pass (Device checks, Accessibility) | Device checks | Blocks promotion past internal testing (§7), so before the closed test and production; also before claiming screen-reader support. |

### C2. After the first upload, or later (57)

| Item | Section | Why it can wait |
|---|---|---|
| Move the workflow actions to their newer major versions | Version and build | Every action is pinned to a commit id and works today; setup-java v4 is deprecated upstream, so plan a tested move. |
| Regenerate the Gradle wrapper; consider dependency verification | Version and build | Needs a machine that can run Gradle. The 8.14.8 distribution is already checked against its SHA-256; the jar, the scripts and `verification-metadata.xml` are what remains. |
| Guard against republishing an old build by re-running its run | Version and build | Accepted for now: only someone with access to the Actions page can re-run, and the release notes then name the old build's commit, digest and certificate. |
| Watch sherpa-onnx v2.0.3 for regressions | Version and build | Ongoing; the fallback steps are written down. |
| Measure what KleidiAI costs in size | Version and build | Only feeds `ACCELERATION_FINDINGS.md`. `gh` cannot authenticate in the review environment, but the public REST API (`api.github.com/repos/<owner>/<repo>/actions/jobs/<job_id>/logs`) returns job logs without it. Compare APK sizes only: no AAB has been built. |
| Keep each release's native debug symbols | Version and build | A habit for every upload, starting with the first AAB (the artifact is kept 30 days); A19 step 8 covers the first. |
| Target API 36: pre-launch report on tablets | Play Console declarations | targetSdk is already 36 (`app/build.gradle.kts`); what remains is reading the report after the first upload (A19). |
| Target API 37 | Play Console declarations | Only when moving to targetSdk 37, which needs AGP 9.1.1+. From 3.23.0-beta1 it also covers Certificate Transparency and the order of the certificate check and the local network permission. |
| POST_PROMOTED_NOTIFICATIONS | Play Console declarations | A normal permission; check the first upload's permission list; no declaration expected. |
| Android developer verification and upload-key registration | Developer verification | Not a Play submission step. It keeps sideloaded GitHub APKs installable (select regions now, everywhere in 2027). |
| Pin `mit_ort` to the v1.28.2 tag | Legal | Optional; matters only at the next notices regeneration. |
| cpp-httplib notice (the rest of the "Pre-existing licence gap" item) | Legal | nlohmann/json is done (D). No cpp-httplib strings were found in the shipped libraries; confirm, and add it only if any survives. |
| Fix the ONNX Runtime licence URL (404) in `build_notices.py` | Legal | The committed `notices.txt` already has the text; needed before the next regeneration; Claude can do it. |
| *Decision*: ask again for licence acceptance on downloads made before the gate | Legal | Only sideloaded installs can have such downloads; every Play install downloads through the gate. |
| *Decision*: larger first-run summary model on phones with a lot of RAM | Product decisions | The current default works; this is tuning. |
| *Decision*: Parakeet Ultra's pre-#4179 int8 files | Product decisions | An opt-in model that is never suggested; wait for the upstream re-export. |
| *Decision*: keep KleidiAI on, restrict it, or turn it off | Product decisions | Needs the KleidiAI device checks first. |
| *Decision*: suggest the opt-in models on first run | Product decisions | None is suggested today; needs quality and speed checks first. |
| *Decision*: long press starts multi-select | Product decisions | Changes habits only for existing sideload users; Play users start fresh. |
| *Decision*: clean-up safety stop at 10 meetings | Product decisions | A conservative default against data loss; the held-back batch is now also shown on the Storage screen. |
| *Decision*: Manage space replaces Clear storage | Product decisions | The privacy policy already says uninstalling removes everything. |
| *Decision*: vocabulary term goes first after Find & replace | Product decisions | Ordering and wording nicety. |
| *Decision*: German summaries drifting into English in the condense prompt | Product decisions | Depends on a device check. |
| *Decision*: nudge CAM++ users towards the re-keyed entry | Product decisions | Affects only existing installs. |
| *Decision*: offer the clear-voice copy from Re-transcribe as… | Product decisions | A feature extension. |
| *Decision*: library export runs as plain background work | Product decisions | Confirm after the 200-meeting device check. |
| *Decision*: Clear voice is never queued for a charger | Product decisions | Confirm after the 2-hour battery check. |
| *Decision*: Live Updates versus the lock-screen Mark button | Product decisions | A trade-off; users can turn Live Updates off. |
| *Decision*: make the automatic transcription a Live Update | Product decisions | The current choice follows Android's user-initiated rule. |
| Optional: Settings entry for the Live Updates toggle | Product decisions | Optional. |
| *Decision*: model downloads promoted as Live Updates | Product decisions | Android's guide questions it. Undoing it is a small change: `LiveUpdates.kt`, `LiveUpdatesTest` (MODEL_DOWNLOAD is in its `promotable` list), the README bullets and the device check. |
| *Decision*: Media3 not adopted | Product decisions | No stable Media3 1.12 yet; the current design works. |
| *Decision*: clean-up moves meetings to Recently deleted | Product decisions | A safe default: the meetings can be restored. |
| *Decision*: several summaries share one action-item list | Product decisions | Matches how regenerating has always behaved; a summary without its list now keeps the items. |
| *Decision*: Remove a passage side effects | Product decisions | Behaviour to confirm; nothing leaves the phone. |
| *Decision*: Re-time words never moves a line's start | Product decisions | Protects chapters, highlights and resume points. |
| *Decision*: Re-time offered on lines whose timings' origin is unknown | Product decisions | UX scope. |
| *Decision*: Re-time has no auto-start, no Live Update and no fit badge | Product decisions | UX scope. |
| *Decision*: recovered recordings (home screen only; live lines kept, nothing queued for their end) | Product decisions | 3.21.0-beta1 behaviour, documented; the audio-only transcript is F19's fix. Finish still replaces live lines that fell behind, as 3.21.0-beta1 did. |
| *Decision*: the end of a live recording (Finish waits up to 60 s for a loading model) | Product decisions | The wait keeps the meeting's words or audio; lines added after a Finish during the load and the 3 s close fallback are new, the rest is 3.21.0-beta1 behaviour, documented. |
| *Decision*: a measured Baseline Profile (Macrobenchmark) | Product decisions | The hand-written profile ships and passes CI's check. |
| Optional: defer `MlKitInitProvider` | Product decisions | Needs a device, and it changes when ML Kit sends diagnostics. |
| Amber find colours | Product decisions | A visual tweak. |
| Optional: Safer Intents | Product decisions | Android 16 does not require it. |
| *Decision*: the import changes (Cancel all deletes staged copies, a deleted model falls back to Settings, start-over keeps the stored language, the Import button always opens the picker) | Product decisions | Each is the safer of the two behaviours; confirm. |
| *Decision*: line edits refused while a meeting is recorded or transcribed | Product decisions | Avoids edits a transcription's next save would undo; confirm. |
| *Decision*: automatic summary waits for the charger on low battery | Product decisions | Avoids a meeting never getting its summary; confirm the Settings wording. |
| *Decision*: model files: download pins stay empty and llama.cpp stays at v1.0.0, with an architecture check and a size ceiling instead (3.23.0-beta1) | Product decisions | Confirms the earlier decision on pins. Its llama.cpp half is superseded: 3.24.0-beta1 moves to llama.cpp v1.1.1, which fixes the CVE (D); the architecture check stays. |
| *Decision*: only the nearest 50 reminders hold an alarm, and restored reminders already due are not posted (3.23.0-beta1) | Product decisions | Matters only past 50 pending reminders, or for a restore of overdue ones. |
| *Decision*: the leftover-file sweep's limits, and the audio-removal retry only after a clean first transcript (3.23.0-beta1) | Product decisions | Conservative on purpose: it never deletes a file anything still refers to; what it leaves costs only space. |
| *Decision*: hardening left as it is in 3.23.0-beta1 (listed below) | Product decisions | Each part needs a phone, a native change or a larger redesign. |
| Follow-up: a camera photo that arrives after its recording session ended | Product decisions | Rare; the photo is kept, not lost, until its meeting is erased. |
| *Decision*: review notes left as they are (3.23.0-beta1) | Product decisions | Each is documented in the README and §11; changing any would change what an ordinary user sees, or be a larger change than the risk warrants. |
| Follow-up: on Android 12 and 12L, Android reads some launches from another app before Recap's check runs (older than these fixes) | Product decisions | Found in the review; Android 13 and later block such launches. Needs a finding and a fix of its own. |
| *Decision*: the privacy-sensitive microphone, deferred (3.24.0-beta1) | Product decisions | Not shipped: a marked capture takes the microphone from other apps, and Android's own code shows that on Android 12 to 16 it would silence a VoIP call that Android's telecom service manages (the other person stops hearing you) whenever Recap is on screen or was resumed during the call, and voice-control accessibility services that are not on screen, for the whole recording. A future version needs a call-aware design (switch to an unmarked capture when the audio mode leaves normal, `AudioManager.addOnModeChangedListener`, API 31, as a new step in `CapturePause`), an opt-out for voice-control users, and its own phone gate with a telecom-managed VoIP app (mode owner uid 1000 in `adb shell dumpsys audio`) on Android 12 to 14 and on Android 16. The same design would fix the older far-field known issue (far-field is Recap's default tuning; its informational phone check is in §11). |
| *Decision*: on-device AI: the uncompressed cache for the small Qwen models, prompts counted and sent as full as they fit, and the model kept up to 5 minutes while its answer is read (3.25.0-beta1) | Product decisions | Ships behind its gates (A18), which decide whether the cache pays on a phone. The rest is tuning: fuller prompts take longer to read on 3B and larger models; Qwen 3.5 reads the whole prompt again for every question; with a 4,096-token window each section's notes get shorter from about ten sections on, and beyond about eight hours of meeting (sooner beside very long notes of the user's own or, in Ask, long earlier answers) their middle is still left out without a word; and prompts made before a model is loaded still use an estimate that is too generous for scripts such as Chinese. |
| *Decision*: engines: weights stay in the file mapping on phones without dot product; the deprecated calls stay (3.24.0-beta1) | Product decisions | Keeps 3.23.0-beta1's memory layout on the phones with the least memory; revisit only if such a phone shows the new kernels' speed is worth the memory. Moving off the deprecated calls is separate work with its own device check. |

**Known leftovers from the pre-release review** (not in the checklist,
none blocking; C2):

- ImportService's own `startForeground` is still unguarded: the review
  guarded SummaryService (ce39d39) and the import screen's start (39bcffb),
  not this one. The drain starts it from the foreground, so the risk is
  low.
- Not done, as more than a trivial change: N8 (the manifest's
  PowerConnectedReceiver gets no broadcast at targetSdk 26+; harmless),
  N10 ("On-device summary failed" wording, a literal to move into a string
  resource), N12 (talk-time stats not refreshed after a local line edit),
  N14 (photo text read from a down-scaled decode), N16 (three counts
  without singular forms), N20 (one restore message's wording) and N22 (an
  empty-library backup reads like a non-zip file).
- Settings does not warn when a model a queued import names is deleted
  (the import then falls back, so nothing is lost).
- Follow-ups' .ics export with nothing open says so and writes nothing,
  but leaves the empty file the picker created.
- Clear voice's timeline fix is covered by JVM tests of the trimming only;
  the project has no on-device test, so the device check is the proof.

**Not done by decision in 3.23.0-beta1** (the C2 item "hardening left as
it is"; one line each on why):

- The brief sight of a screen before the app lock covers it: an existing
  product decision (C1, app lock and the Recents preview).
- Touch filtering on dialogs against apps drawing over them: it makes
  dialogs unusable with screen-filter apps on Android 8 to 11, so only
  the share question's Add button has it.
- A plain-http request to a host name is looked up a second time by
  Android after Recap's own check: closing it means connecting to the
  checked address itself, a larger change to the request path.
- The API key stays an app-private setting that Settings can show:
  keeping it in the Android keystore was left for later.
- Branch protection, pointer authentication and memory tagging for the
  native libraries: a native build change that needs phones to test.
- C++ errors from a few engine calls can still end the app instead of
  failing the one request: a native change that needs phones to test.
- Prompts reach native code in Java's modified UTF-8, so some emoji
  reach the model as stray bytes: a fidelity issue, and a native change.
- The microphone capture is not marked privacy-sensitive, and the
  microphone stays open during Pause on the on-device engine: both
  change the capture path, which needs a phone to test. In
  3.24.0-beta1 the microphone is released during Pause (its phone checks
  are gates, A18), and the privacy-sensitive mark is deferred, with the
  reason, as a C2 row of its own.
- In Ask your library, the brief and the digest, meetings still travel in
  the same message as the instructions; only their labels were made
  unforgeable, as decided.
- Gradle dependency verification: needs a machine that can run Gradle
  (the C2 wrapper item).
- On Android 8 to 10 another installed app can put its own screen in
  Recap's place in the app switcher (fixed by Android 11): documented,
  since changing minSdk or the task setup would affect the notification,
  tile and widget launches.
- Model download pins (`sha256`, `revision`): the owner's earlier
  decision stands (C2, model files).
- The limits the review of these fixes left as notes: the C2 item
  "review notes left as they are" and the C1 item on the AI reply
  limit, each listed in PLAY_RELEASE.md §11 Product decisions.

## D. Stale or already done

### Fixed in code for 3.25.0-beta1 (phone gates open)

None of these was an item of section 11 before; they come from the
efficiency review. The code is done and covered by unit tests, and the
gates in A18 decide whether each works on a phone.

| Item | Evidence |
|---|---|
| A recording could be lost without a word when its audio could not be written (storage full, or the encoder or the file failing): the clock and "Recording" went on, and the meeting could end empty or cut off | `99a2649`, `3dc8746`, `4271b11` and the fixes of their review (`88c52f1` to `52eae3f`): a failed encoder is replaced up to three times, then the recording says why and stops, or goes on with its live words; no start without room, and warnings when space runs low. The review fixes also keep the last block of audio, and a title or notes typed, on a full phone until there is room again, and notice a hung encoder at Finish, so that what was encoded is still transcribed. Tested on the JVM with a stand-in encoder that fails, stalls and hangs; the real encoder's part was only moved. What is still lost without a word is in the README's known limits (C1). Gates: 7.R1 to 7.R4. |
| On-device AI cut the middle out of meetings that would have fitted, and long meetings in scripts such as Chinese could lose about half their text | `c2b3236` and the fixes of its review (`9c09c55`): prompts are counted with the model's tokeniser, sent whole when they fit, and condensed in sections that fit when they do not, each with an even share of the last pass. Checked on a desktop with the real Qwen 2.5 tokeniser: of a three-hour English meeting in a 4,096-token window 3.24.0-beta1 read 59 % and then lost the notes of some sections; now all of it is read and every section's notes are kept. Gates: 7.A1 and 7.A3; 7.A9 for the long meeting. |
| A question that got no answer was sent to the model as if it had been one | `8e18b25`: marked in the meeting's file and left out of what is sent, on the phone and to an endpoint. Check: 7.A6. |

The 3.25.0-beta1 commits, for reference. On the Android branch they come in
this order: the two build changes, the library lane's merge, the bump, the
on-device AI lane's merge and the recording lane's merge; then the merge of this
documentation and the Storage fix.

| Commit | Area |
|---|---|
| a3d05bc | Build: library texts in English only |
| d83d73f | CI: the APK published only as a release asset |
| ab2fc6d, bcbba6c, 857e0b2, a412a20, ebdff0e | Lists and background starts: Storage, digest and brief from the cards; Follow-ups recycled; the calendar receiver off unless nudges are on; the voice offer without copying the transcript; tests |
| 5a5dcb7 | Merge of the library lane (lists and background starts) |
| 5ef4759 | Version 3.25.0-beta1 (versionCode 120) |
| 7fe08b8, 4511c8c | On-device AI: the uncompressed cache for small models; the last answer reused |
| c2b3236 | On-device AI: prompts fitted by counted tokens |
| 31a970a, fc249c4 | On-device AI: the model kept while its answer is read |
| 8e18b25 | On-device AI: a failed question is not an answer |
| 9c09c55 | On-device AI, review fix: as many sections as the count needs, and an even share of the last pass for each one's notes |
| fb1eb8f, 2b18317, 2eb94a0, 58ffa5d, 016d350 | On-device AI, review fixes: tests, and comments only |
| 6862f7e | Merge of the on-device AI lane |
| 99a2649, 3dc8746, 4271b11 | Recording: audio that cannot be saved, and free space |
| c0d1a22 | Recording: the screen may turn off |
| 88c52f1 | Recording, review fix: a title, notes or attendees typed on a full phone stay owed until they are saved |
| 7955f1c | Recording, review fix: an encoder that takes audio and gives none back is replaced |
| bc4fc7a | Recording, review fix: a full phone's last block of audio is saved at Finish |
| d818886, b072bf8, 52eae3f | Recording, review fixes: a hung encoder noticed at Finish, one that is slow to start waited for |
| 35a27e4 | Recording, review fix: Discard leaves no audio, whatever the encoder is doing |
| 1c8392f, ccd7134, 4b036b4 | Recording, review fixes: the messages about space beside a live model that did not load, on the home screen, and under the clock |
| dfd108f, e22387c | Recording, review fixes: tests |
| 97e357a | Merge of the recording lane; the first CI build |
| 7a39311 | Storage can delete unused models once a recording has stopped and waits for Finish; the published build |

### Resolved for 3.25.0-beta1 (ticked in section 11)

| Item | Evidence |
|---|---|
| *Was B3*: Run CI on the 3.25.0-beta1 release commit (§11 Version and build) | Run 51528336923 on `97e357a` and run 51533786924 on `7a39311` (both 2026-12-24) passed their build, sign and publish jobs: the unit tests, `lintVital`, R8, the NDK build of the changed `llama_jni.c` for all three native builds with the expected 12 deprecation warnings, both engine archives matching their recorded digests, three `ggml pair (…): 121 files identical, set SHA-256 b2bc66c3…` lines, the export check (18 names per library) and the baseline profile check. The publish job, now without a checkout, created the prerelease v3.25.0-beta1 and in the second run replaced its asset; the branch got no commit. The APK is 26,679,516 bytes (1,093,632 fewer than 3.24.0-beta1's), SHA-256 `462879b2…` (in full in PLAY_RELEASE.md), signed with the upload key; permissions and services are those of 3.24.0-beta1, and the calendar receiver is off by default. No AAB has been built (B1) and nothing has run on a phone (A18). |

### Resolved for 3.24.0-beta1 (ticked in section 11)

The first row's two items were B1 of this file until CI built
3.24.0-beta1 on 2026-12-16. The other three were open in 3.23.0-beta1's
count, under the labels they had there. All are now ticked, so the
Counts table takes them out of the open items.

| Item | Evidence |
|---|---|
| *Was B1*: Run CI on the 3.24.0-beta1 release commit, and record both engine digests from the first CI build (§11 Version and build) | GitHub Actions was off for the repository from 2026-12-11 (the push of `cf4c981` started no build) until the owner turned it back on on 2026-12-16. Run 49710727963 (Build Android APK, started by hand on `6bc915d`, 2026-12-16) passed its build, sign and publish jobs: 2,172 unit tests; the native build of llama.cpp v1.1.1 and whisper.cpp `140136ef` with NDK r27 for the app's arm64-v8a and x86_64 and native-v82's arm64-v8a, with 12 deprecation warnings in all (the expected four from `llama_jni.c` in each of the three); "Check engine source archives" printed `engine-source llama.cpp commit=1579b025… sha256=4dbb399c… bytes=40280228` and `engine-source whisper.cpp commit=140136ef… sha256=2ea93d88… bytes=10643506`, each with the "No SHA-256 is recorded" warning; "Check how the engine sources were fetched" printed six "certificate check on:" lines; "Check both engines carry the same ggml" printed its self-test OK and three `ggml pair (…): 121 files identical, set SHA-256 b2bc66c3…` lines; `check_jni_exports` was OK, 18 exports, all `Java_`, per library. Its publish job committed the APK as `bcc1c51` and created the prerelease v3.24.0-beta1 on `6bc915d`. `6f31aef` recorded both digests exactly as printed (full values in PLAY_RELEASE.md §2, Engine sources). Run 49713024495, on the push of `6f31aef`, passed every job and printed "llama.cpp: matches the recorded SHA-256" and "whisper.cpp: matches the recorded SHA-256", with no CMake warning about a missing digest, the same three ggml pair lines and the export check OK; its APK was byte for byte the first run's (SHA-256 `784ac9f7…`), so its publish job made no new commit; it updated the release notes to "Built from 6f31aef…". The `v3.24.0-beta1` tag stays on `6bc915d`; the APK is the same bytes either way. That APK (`android/dist/meetily-android.apk` at `bcc1c51`, the release asset, 27,773,148 bytes) is signed with the upload key (`83:97:D1:…:0C:9B:F0:34`, v2), and its manifest is com.recap.mobile, versionCode 119, versionName 3.24.0-beta1, minSdk 26, targetSdk 36, with every permission and service identical to 3.23.0-beta1's. No AAB has been built (B1) and nothing has run on a phone (A18). |
| *Was B1*: Run CI on the release commit of the security fixes (§11 Version and build) | The branch build of the 3.23.0-beta1 merge (`901b335`) passed: its publish job, which runs only after the build and sign jobs pass, committed the signed APK as `a12c5d7` on 2026-12-05. |
| *Was C1*: Bump llama.cpp to v1.1.0 or later, with a whisper.cpp on the same ggml, for CVE-2026-133710 (§11 Version and build) | Done in code: `0216ace` (llama.cpp v1.1.1, whisper.cpp `140136ef`), `a5110a5` (weights stay in the file mapping on phones without dot product), `a192467`, `ad055ac` and `55d30d9` (the ggml pair check and its CI step), merged at `b1b6570`. Both archive digests are recorded and confirmed and the pair built with NDK r27 (the first row). It still blocks the release through A18 (the engine gates on a phone). Never go back to v1.0.0, which carries the CVE. |
| *Was C2*: Follow-up: load transcripts lazily in the library listings (§11 Product decisions) | `5e5d1a5`, `68b03df`, `9fc7e09`, `9925fa6`, `62c5278` and their fixes, merged at `fe34a19`: whole-library scans read one meeting at a time, Ask keeps only scores, the home list holds cards read only when their file changed (kept between runs in the cache), and the home search keeps text within a quarter of the heap. Measured on a desktop JVM only; its phone checks are gates (A18) and its limits a C1 decision. |

The 3.24.0-beta1 commits, for reference. Each lane was designed,
critiqued, implemented, reviewed by two reviewers and a verifier, fixed
and rechecked; nothing ran on a phone, and nothing was built with the
NDK until CI built 3.24.0-beta1 (the first row above). The commit bodies
of `9fb70ff`, `62c5278`, `a192467` and `ad055ac` overstate points that
later commits correct: `ec569a7` (marks do not stay on the audio's
timeline however often a meeting is paused, and a Pause during a failing
Resume's retries charges the clock for them), `94f3721` (the sweep could
still skip a pass when a meeting file it had listed was moved before it
was read), `ad055ac` (the pair check's comparison could be weakened in
part without CI noticing until `EnginePairTest` pinned its statements)
and `55d30d9` (that test missed an `if:` written as the pair step's
first key, and `project()` itself can fail before the old record is
removed).

| Commit | Area |
|---|---|
| 0216ace | Engines: llama.cpp v1.1.1 and whisper.cpp `140136ef` on ggml 1.2.0; notices |
| a5110a5 | Engines: weights stay in the file mapping on phones without dot product |
| a192467, ad055ac, 55d30d9 | Engines: the configure-time ggml pair check, the CI step, and tests that pin both |
| 5e5d1a5, 68b03df | Library: whole-library scans one meeting at a time; Ask keeps only scores |
| 9fc7e09, 9925fa6 | Library: home list cards read only when their file changed, kept between runs; home search within a quarter of the heap |
| 62c5278, 94f3721 | Library: Recently deleted reads without holding its lock, and reads again after an overlap |
| 4bc5bb5 | Library: a discarded recording's or failed import's card leaves the cache file |
| cdc7d98, f06a755 | Library: home search text refilled after Android takes it back; the background read leaves large files to searches |
| b80cfeb | Library: tests for write counts, card flags and scan orders |
| 6d047e0 | Library: `make_test_backup.py`, a large synthetic test backup (test phone only) |
| b4c8159, 9fb70ff | Microphone: the pause state machine, and the microphone stopped during a pause |
| f174004, ec569a7, 0343573 | Microphone: tests of the paused read loop; comments on what the clock keeps after a Resume |
| cf4c981 | Version 3.24.0-beta1 (versionCode 119) |
| 6f31aef | Engines: both archive digests recorded, exactly as the first CI build printed them |

### Resolved for 3.23.0-beta1 (ticked in section 11)

These three were open in 3.22.0-beta1's count and were ticked then.

| Item | Evidence |
|---|---|
| *Was B1*: Run CI on the release commit of the pre-release review fixes (§11 Version and build) | The run on the 3.22.0-beta1 bump (`87e9593`) passed every step and published `cb0f186` on 2026-11-25. |
| *Was C1*: Pin the engine sources (§11 Version and build) | `4feeeb4` and `55ec8f5` on the Android branch: both engines are fetched by full commit id with certificate checking on, and held against recorded SHA-256 digests. Build Android APK run 47442402247 printed both digests, showed the certificate check on for all six downloads and built native libraries of the same size as the previous build's (so the llama.cpp commit is the code the v1.0.0 tag named); run 47444367777 matched both recorded digests. The keystore is no longer in the job that runs this CMake (`4ce57fa`, `81456bd`), so the "only fix" this item was called is no longer what stands between the key and fetched code. |
| *Was C2*: give the summary notification a public version (§11 Product decisions) | `dba813b`: on a lock screen that hides contents, the summary, notes and speaker progress shows its un-named title with the progress, and the "charger unplugged" notice its title only. |

The 3.23.0-beta1 commits, for reference. Build pipeline, on the Android
branch: `02fa599` (the key script refuses a checkout; Gradle wrapper
8.14.8), `4feeeb4` (engine sources by commit id over checked TLS),
`4ce57fa` (signing in a job of its own; publish only what it verified),
`81456bd` (the sign job refuses App Bundles outside the release
workflow), `55ec8f5` (the engine digests recorded). App, merged at
`26ed3dc`:

| Commit | Area |
|---|---|
| f021d2c | Reminders: only the nearest 50 hold an alarm, no alarm call throws, a deleted meeting's reminders go with it |
| dce5496 | Meeting files: nesting depth limit; one bad file costs only itself |
| 29242ad | Backups: 10-character passphrase for new ones, bounded legacy reader |
| cfc0686 | Restore: writes only what a restored meeting names, within limits |
| 9586066 | App lock: returns to the front with the screen, outside playback, its own switch |
| dba813b | Notifications: ending or pausing work needs the phone unlocked; lock-screen versions |
| b6d9066 | Speech service, voiceprints, playback: audio stays where the app says |
| 9b71929 | Exports: meeting text written into Markdown as text |
| 2831be7 | Calendar and AI text: names and titles kept to one plain line |
| f4e2798 | Model archives: total size and entry count capped |
| 3c3a211 | Models: GGUF files of another architecture refused; downloads bounded |
| 54f7904, f947820, 9dce5a6, 999cef3 | Sharing and import: rules for what a share may bring, bounded caption files, descriptors and a space budget, the share question |
| 6a0d95b | Crash reports expire, Report a bug asks, series styles keep no titles |
| e6c021a | Leftover files closed at their source |
| db24953 | Audio removal noted first, finished after a process death |
| 9706746 | Orphan sweep |
| 80a24c3, b9ebe5d, e8c422e | AI endpoint: bounded replies and fixed failure text; key and automatic sending follow the address; plain http confirmed, a LAN address tied to its networks |
| f51e799, ba6f027, 963dba7 | Approved certificates for your own https server (revertible as a group) |

The fixes from the independent review of those, merged at `ccfe6fd`
(each unit was checked again after its fix; what they left as limits is
in the README and in §11's Product decisions):

| Commit | Area |
|---|---|
| 9972c55 | The apostrophe that stopped the release build escaped; StringApostropheTest |
| 6774fb2 | AI endpoint: a connection per request, no compressed replies, 20 minutes in all for every endpoint |
| e0bea14 | Settings: automatic-send questions only for the saved address; fields held while Save checks; reminders re-armed at every Save |
| 1b2eeab | One cleaning rule for names and titles from outside |
| 3df1c2d | Share entry: autofill extras dropped, Add held half a second, exact caption size limits |
| c1ec955 | Markdown export and model check: comments state what they do not cover |
| 84ed853 | Reminders: a task digest in alarms, restore marks appended, a nearer reminder takes the latest one's alarm |
| 4101997, fdb0339 | Restore: names read alike either way and bounded, kept meetings' missing files filled; erasing keeps files another meeting names |
| 2fd786d, a0b8b5f | App lock: the attachment viewer kept out of history, seek and skip while playing, plain lock-screen summary notices; the voiceprint keeps the screen on; the status names a missing offline model |
| 3d22f90, 5a1f7e6, 97953dc | Every selection Copy of a summary marked sensitive; a photo or file named like the copy folder refused; a crash report dated ahead of the clock expires |
| 860bdfd | The reminder restore log read line by line; a recording named like an audio folder refused |

### Resolved by the pre-release review fixes (3.22.0-beta1)

| Item | Evidence |
|---|---|
| *Was B1*: make the signed-AAB workflow runnable (§2 and §8 step 4, *prose*) | 3e9c9c8: `release-android.yml` runs on `push: tags: ["android-v*"]` (a tag push uses the tagged commit's workflow, so it works from the Android branch), warns when the tag does not match `versionName`, decodes the keystore only around the signing step, and gained the 16 KB check (`check_16kb_alignment.py`) and the baseline profile check that only `build-android.yml` had. §2 and §8 step 4 now say how to start it (the docs commit). Its first run is B1. |
| *Was B2*: make the privacy policy and terms hostable (§3, *prose*) | The docs commit that adds this file: `docs/terms-of-use.md`, word for word the in-app `terms_of_use.txt`, beside `docs/privacy-policy.md`, and §3's hosting steps rewritten for GitHub Pages from the Android branch's `/docs` (`main` has no policy). The Pages setting is A10. |
| *Was B3*: credit nlohmann/json in the open-source notices (§11 Legal, "Pre-existing licence gap") | 3e9c9c8: nlohmann/json 3.12.0 (MIT) has its entry and licence text in `notices.txt` and `build_notices.py`, produced by the script with the committed ONNX Runtime text substituted. cpp-httplib stays in C2. |
| The Markdown "Meetily" item's backup-name half (§11 Product decisions) | 83c44b0 (N24): the default backup names are `recap-backup.zip` and `recap-backup.recapbak`. The Markdown export line stays in C1. |
| The AAB size in Notes and gotchas (*prose*) | The docs commit: the untraceable "~26 MB at 3.16.0-beta1" is gone, replaced by recording the size from the first release run (B1). |

The fix commits, for reference, all on `r1/integration`: the five merged
fix chains (merge tip `d3ddc47`), then, after the docs commit `6891a73`,
the post-fix review rounds and the settle rounds (`8397802`, between
`d4d1816` and `fe3bcc5`, only synced the docs). Then `3ae6dd0` simplified
the end-of-recording and recovery work of those earlier rounds: it took
out most of what they had added there and went back to 3.21.0-beta1's
shape, keeping every originally confirmed fix. Three review rounds of
that simplification follow, each changing code and docs together, up to
`db0c8c8`, and a docs-only sync of this file and PLAY_RELEASE.md
(`df7aaeb`) after them. The closing commit of the review series, which
changes code and docs together, is the last commit of this series, and
the version bump comes after it.

| Commit | Area |
|---|---|
| 83c44b0 | Backup, restore, clean-up and storage |
| 54b98ea | App lock and home screen |
| 42c9ef9 | Recording, reminders and nudges |
| 39bcffb | Import |
| 858a22a | Engines (LLM stops, detected language, Parakeet spacing) |
| ce39d39 | AI (summaries, endpoint, Ask, brief, Follow-ups) |
| 758a5d1 | Meeting screen and accuracy check |
| d2bf812 | Clear voice timeline and daily-limit outcomes |
| 3e9c9c8 | Model downloads, CI and release workflow, notices |
| d3ddc47 | Share-file names in any script (cross-chain fix) |
| 2d1f101 | Post-fix review round 1: the recording service stays in the foreground until the work after Finish is started; audio held while the live model loads; share-file clean-up |
| 6da959f | Post-fix review round 2: untitled recordings recognised in any language; swiping away mid-recording is a Finish; "Keep meeting audio" read when the transcript is made |
| 5e46c6b | A recording's delayed stop no longer cancels a start on its way (kept by 3ae6dd0 in a simpler form: such a stop uses its own start id); the app-lock checks match the Product decision |
| c539b08 | Leftover review items: late chunks keep their session's audio and names; a star tapped during the live model load; Ask your library and the brief without waiter threads; the series list off the main thread |
| 94c5801 | Review round 1: Finish during a live model load keeps the meeting's audio (since 3ae6dd0 by waiting for the load, up to 60 s); "Finishing transcription…" notification; sticky restarts and discard stop cleanly |
| 07266d7 | Review round 2: the recording notification's tap never starts a new recording; stars and Mark during the live backlog |
| d4d1816 | Review round 3: batch work waits until a finished recording's live model is freed; recovery transcribes live transcripts that stopped short (the hold and live-short recovery removed by 3ae6dd0) |
| fe3bcc5 | Settle-2 round 1: finished work queued at audio close, recovered live lines kept (superseded by 3ae6dd0) |
| 8e9aecf | Settle-2 round 2: recovered check keeps its marks, recovery from the tile, late lines before the drain (superseded by 3ae6dd0) |
| 3ae6dd0 | Simplified the end-of-recording and recovery work of the rounds above: the audio file is closed before Finish's work, in the same step; Finish waits up to 60 s for a loading live model; the hand-off, the live-model gate and live-short recovery removed; recovery from the home screen only |
| efe8127 | Simplification review round 1, mostly docs: how a Finish during a live-model load behaves, and that the media projection stays until the meeting is saved; the audio-close wait's guard against an endless join moved into its unit-tested helper |
| 31f014f | Simplification review round 2: a failed live load's audio file is saved to the meeting at once, so recovery after a process death finds and transcribes it; the final save keeps a language learnt during Finish |
| db0c8c8 | Simplification review round 3: the screen keeps naming a live model that failed to load; the recording screen disables Finish, Pause and the star during a Finish from the notification or a swipe |
| 2a19ff4 | The closing commit of the review series: the recording screen also disables the camera during a Finish (a photo taken then never reached the meeting, and its file was left behind); docs for a live load that fails during a pause and for the RF 16 test steps; comments that still described mechanisms `3ae6dd0` removed |

### Done or stale before 3.22.0-beta1 (12 checklist items, 1 prose step)

| Item | Evidence |
|---|---|
| §1 upload key and GitHub secrets (*prose*) | The 818d523 APK is signed with `83:97:D1:…:0C:9B:F0:34` (`scripts/apk_cert.py`), and the CI log says "Signed with the stored keystore: updates install in place." That proves the secrets work. From 3.23.0-beta1 the sign job signs instead: in run 47442402247 it printed "Keystore present", verified the APK against the upload certificate, and the publish gate matched its SHA-256. The offline backup is A4; moving the secrets into the environment is A5. |
| Run CI on the merged Batch 7 branch | Run 45216817663 passed every step: `testReleaseUnitTest`, `assembleRelease` with `lintVitalRelease` and R8, "Check native library exports" and "Check baseline profile". It then published 818d523. |
| Read the "Check baseline profile" log | Both APKs report "ok": 606 classes (225 of them the app's) and 2,123 hot methods (688 the app's). |
| Per-app language list on the built APK | The APK manifest has `localeConfig`, and the compiled config (`res/YN.xml` after AGP's resource path shortening, `isShrinkResources = true`) lists only `en-US`, with no `defaultLocale`. `generateLocaleConfig` is not used, and LocaleConfigTest passed. The Settings → Language step is in the device test plan. |
| Run CI on `b6/integration` | Superseded: the Batch 6 merges (3dcdad8, 7bd5515, 9f74c6d, 8be70f2, aa04669) are in 818d523, which built green, as did 3.20.0-beta1 (run 45155279474). |
| Run CI on `b4/integration` | Superseded: every build from 3.18.0-beta1 to 3.21.0-beta1 contains Batch 4 and built green. |
| Watch Batch 3's first KleidiAI CI run | Run 45216817663 restored KleidiAI v1.32.0 from the cache, its MD5 check printed "OK", and neither configure downloaded it. |
| The 5 new JNI exports pass NativeExportsTest and `check_jni_exports.py` | All five are in `cpp/jni_exports.txt`; the check printed "OK" with 18 `Java_` exports per library. |
| Run CI on the branch you merge | Done for 818d523, for 3.22.0-beta1 (`cb0f186`), for 3.23.0-beta1 (`a12c5d7`) and for 3.24.0-beta1 (`bcc1c51`, and again on `6f31aef`; D, its table). For 3.25.0-beta1: `97e357a` and `7a39311` (D, its table). |
| Record the export after-figures | Superseded, not recorded: Batch 5 merged those libraries, and `ACCELERATION_FINDINGS.md` records the merged library's file sizes only, not the `.dynsym`, `.dynstr` or relocation figures. Run 45216817663 has them if wanted (arm64: 18 exports; `.dynsym` 4,824; `.dynstr` 2,807 or 2,811; `.gnu.hash` 136). |
| Network state permission | Nothing to do: the network-state line is in both copies of the policy (`docs/privacy-policy.md` and `privacy_policy_body`), and from 3.23.0-beta1 both also say it is read to recognise the networks confirmed for a plain-http AI address, with a fingerprint of each kept on the phone. Still no declaration and no Data safety change. |
| Republish the privacy policy with a new date | Does not apply yet: the policy has never been published (the GitHub API reports `has_pages=false`, and the placeholders are still there). Both copies carried every change from 3.16 to 3.22.0-beta1, checked word by word (PrivacyPolicyDriftTest compares only the section headings and the two placeholders); 3.23.0-beta1's docs commit changed both together, under the same headings, and so did the refresh for the review fixes, 3.24.0-beta1's docs commit (the home list's card cache, and the microphone during a pause) and 3.25.0-beta1's (which screens use that list). |
| Fill the model pins (B55) | Stale by the owner's decision: model downloads stay unpinned, confirmed again for 3.23.0-beta1 (C2, model files), which adds an architecture check and a size ceiling instead. Not a Play requirement; the item can be closed in PLAY_RELEASE.md. |

**Moved out of D since the triage draft:** "Check 16 KB alignment of every
`.so`". The arm64 ELF result stands (every library in the 818d523 APK has
LOAD `p_align` 0x4000), but it covers neither the x86_64 libraries the ABI
splits and the AAB ship nor the zip alignment of the uncompressed
libraries in APKs generated from the AAB. It is now part of B1.
