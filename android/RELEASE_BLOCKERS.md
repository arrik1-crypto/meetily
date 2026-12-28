# Release blockers: Recap 3.25.0-beta3

Dated 2026-12-28. This file sorts the owner checklist in
[PLAY_RELEASE.md](PLAY_RELEASE.md) section 11 by what blocks the first
Google Play submission. It reflects **3.25.0-beta3** (versionCode 122): six
changes after 3.25.0-beta2, made in four lanes (the checksums of the model
files; new entries for three replaced speaker models; the question about a
recording left over after an accuracy check; and changes on a full phone,
the app lock on Android 10 and the product's name in a Markdown export),
each checked by somebody other than its author. The lanes are merged on this
branch (`024ba9e`), four corrections of the merged code follow, and the
version bump is its own commit (`401aa6d`). After it come the corrections
that a review of the merged code led to. The commits are in D. The release
changes no engine, library or permission, and no native code. In the
workflows, the comparison of the model files now also starts when a model
catalogue changes (`14f8072`). The release's phone gates are open (A18). CI
has built and published it (D, the items resolved for 3.25.0-beta3).
3.25.0-beta2 (versionCode 121: the fixes of a security and privacy review of
3.25.0-beta1) is the previous release; CI built and published it, and
nothing in it, in 3.25.0-beta1 (versionCode 120: a recording that says when
it cannot save, a recording screen that may turn off, faster on-device AI,
and lighter lists and background starts) or in 3.24.0-beta1 (versionCode
119: llama.cpp v1.1.1 with whisper.cpp `140136ef`, library loading in
bounded memory, and the microphone off during a pause) has run on a phone
either. This file is a snapshot: PLAY_RELEASE.md remains the source of
truth.

**Where the items come from.** Sections 1 to 10 of PLAY_RELEASE.md have no
checkboxes, so every open item is in section 11. Some prose steps in
sections 1 to 10 also block the first upload; they are added here and
marked *prose*. Items are named by their PLAY_RELEASE.md section and first
words, not by line number: line numbers move with every edit.

**How each item was checked.** Against:
- the merged app code of 3.25.0-beta3 and its JVM tests, run on a computer
  with the app's own Gradle build (`testReleaseUnitTest`, which compiles
  the resources too): 2,824 tests passed, up from 2,715. That run compiles
  no native code and builds no APK;
- the first CI build of 3.25.0-beta3 (D, the items resolved for it): run
  52262219513 on `660f681` passed its build, sign and publish jobs on
  2026-12-28;
- the model files that the five catalogues of 3.25.0-beta3 name, compared
  with the checksums recorded there by `android/scripts/model_hashes.py` on
  2026-12-28: each of the 55 rows read `ok`;
- the merged app code of 3.25.0-beta2 and its JVM tests, run in the same
  way: 2,715 tests passed, up from 2,318. The new lines of
  `chat_render.cpp` were run on an x86 desktop only;
- the first CI build of 3.25.0-beta2 (D, the items resolved for it): run
  52090104518 on `62e618e` passed its build, sign and publish jobs on
  2026-12-27;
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
and both of its CI builds matched them; 3.25.0-beta2 keeps them as well,
and its CI build matched them; so did that of 3.25.0-beta3. No AAB has ever
been built by CI (B1, the dry run, waits for the owner's go-ahead), and
nothing in 3.24.0-beta1, 3.25.0-beta1, 3.25.0-beta2 or 3.25.0-beta3 has run
on a phone.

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
- **D. Stale or already done**, with the evidence. What 3.25.0-beta3
  changes in code is at the top of D, with its commits, then the items
  resolved for it, then the same two parts for 3.25.0-beta2 and for
  3.25.0-beta1, then the items resolved for 3.24.0-beta1, for 3.23.0-beta1
  and by the review fixes of 3.22.0-beta1, and last what was done or stale
  before those.

## Counts

| Class | Open checklist items | Prose steps (sections 1–10) | Not in the checklist |
|---|---|---|---|
| A. Blocks, owner only | 15 | 7 | 1, plus the device pass and its gates and release checks (A18) |
| B. Blocks, the maintainer can do | 2 | 0 | 0 |
| C. Can wait | 106 (C1: 42, C2: 64) | 0 | 5 known leftovers, plus the Accessibility checks in C1 |
| D. Stale or done | 11 | 4 | 0 |
| **Total** | **134** | **11** | |

3.25.0-beta3 adds 6 items (1 in A, 1 in C1, 2 in C2, and 2 now ticked, so 4
of them are open): in A, its release gates on phones (A18); in C1, the
review of its strings; in C2, its known limits, and the newer library for
the app lock on Android 10. The ticked ones are the version bump (`401aa6d`)
and the CI run of its release commit (D). It also ticks 6 that were open in
3.25.0-beta2's count (D, the items resolved for 3.25.0-beta3): the
architectures of the on-device AI models (was A17), the replaced speaker
files, the old product name in the Markdown export and the open question on
recordings that stay (were C1), the decision on the model files (was C2),
and the model pins (counted in D as stale before). The dry-run item (B1) now
names the 3.25.0-beta3 commit.

3.25.0-beta2 added 21 items (2 in A, 9 in C1, 6 in C2, and 4 ticked then):
in A, its release gates on phones (A18) and the ruleset for the branches
(A7); in C1, the key of the Play version with the move of the beta users,
the older releases marked as superseded, the replaced speaker files, four
decisions about what is sent and what is kept, the open question on
recordings that stay, and the review of its strings; in C2, the build
attestation, four decisions on imports, lists and restores, and its known
limits. The ticked ones are the version bump (`585e8ac`), the CI run of its
release commit (D), the look at the published security advisories and the
owner's decision on the weekly digest. 3.25.0-beta3 ticks two more of them,
the replaced speaker files and the open question.

3.25.0-beta1 added 7 items (1 in A, 3 in C1, 1 in C2, and 2 now ticked,
so 5 of them are open): in A, its release gates on phones (A18); in C1,
the decisions on audio that cannot be saved and on the screen during a
recording, and the review of its strings; in C2, the on-device AI
decision. The ticked ones are the version bump (`5ef4759`) and the CI run
of its release commit (D).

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
one part of an item that stays open (the nlohmann/json half of a licence
item).

Not triaged here:
- The 476 open **Device checks** under section 11, 33 of them new for
  3.25.0-beta3 (five groups: model downloads and their checksums; speaker
  models whose files were replaced; a recording left over after an accuracy
  check; changes on a full phone; and the app lock on Android 10; their gates
  are A18), 25 for 3.25.0-beta2 (five groups: backups, saved voices and the
  home list; exports, attached files and the lock screen; AI engines, the
  private endpoint, the weekly digest and model downloads; action items, notes
  and AI answers; and imports from other apps; their gates are A18), 42 for
  3.25.0-beta1 (four groups: a recording that says when it cannot save, the
  recording screen, on-device AI, and lists and background starts; their gates
  are A18), 43 for 3.24.0-beta1 (three groups: the engine upgrade, large
  libraries, and the microphone off during a pause; their gates are A18) and
  17 for 3.23.0-beta1 (its "Security fixes" group, which the review fixes
  extended in place: three gates and three more release checks, see A18). Run
  [DEVICE_TEST_PLAN.md](DEVICE_TEST_PLAN.md) instead (A18): it condenses them
  into one pass, and says which ones a step covers in full.
- The 36 items already ticked in section 11 (the version bumps from
  3.22.0-beta1 to 3.25.0-beta3 among them, the seven others that D lists as
  resolved for 3.25.0-beta3, the CI run of 3.25.0-beta2, the look at the
  published security advisories, the owner's decision on the weekly digest,
  the one that D lists as resolved for 3.25.0-beta1 and the five for
  3.24.0-beta1).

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
     **Paid**. Keep Play App Signing, which is the default. Which key then
     signs the Play version (Google's own, or this app's) can still be
     changed until the first open testing or production release: see
     PLAY_RELEASE.md §8, "Moving the beta users to the Play version", and
     its C1 row.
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
   - Do, now that the pipeline is green (D): in GitHub → Settings →
     Environments → `android-signing`, add `ANDROID_KEYSTORE_BASE64`,
     `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and
     `ANDROID_KEY_PASSWORD` as environment
     secrets, with the values from the backup (A4). Run a branch build:
     its Sign job must print "Keystore present" and Publish APK must
     pass. Then delete the four repository secrets and run a branch
     build again, with the same two checks.
   - Why: the new workflows keep the key out of every job that builds,
     but while the secrets are repository secrets, an older workflow
     file, started by an `android-v*` tag or a manual run on a commit
     from before 3.23.0-beta1, still decodes the key in a job that runs
     Gradle and fetched engine code. The branch `ccr-61d3830e-u4ro75`, left
     over from 3.22.0-beta1, still holds such workflow files. Deleting the
     repository copies is what closes that, for this branch and for every
     older commit; whether you also delete the branch is your choice. On a
     private repository on GitHub Free, environment secrets are not offered
     (as far as was known when this was written; not checked against
     GitHub's current plans), so this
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
7. **Rulesets: the release tags and the branches** (§11 Version and build,
   "Add a tag ruleset" and "Switch on the branch ruleset"; §1 step 3)
   - Do: Settings → Rules → Rulesets → New tag ruleset, targeting
     `android-v*`, restricting creation, updates and deletion to you
     (and any maintainer you trust). Then open the branch ruleset that is
     in the same list, "Branch Protect": set its Enforcement status to
     Active, add `main` and the Android branch as target branches, and tick
     "Restrict deletions" and "Block force pushes".
   - Why: a release tag is what A6 lets through to the key. The branch
     ruleset keeps both branches from being deleted or their history from
     being rewritten by mistake; ordinary pushes go on as before.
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
     microphone during a pause, 3.25.0-beta1 says which other screens
     use that list, 3.25.0-beta2 names what each AI feature sends and what
     is kept and deleted, and 3.25.0-beta3 says when the recording of an
     incomplete transcript can go, so pick the date after this release's
     final text.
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
      3.23.0-beta1, for 3.24.0-beta1, for 3.25.0-beta1, for 3.25.0-beta2 and
      for 3.25.0-beta3: no permission, data type or network path was added,
      and nothing new leaves the phone (the network fingerprints and an
      approved certificate stay in the phone's settings; 3.24.0-beta1's card
      cache stays in its cache storage and in no backup). §4 now lists in full
      what goes to an AI endpoint the user sets up; that changes no answer of
      this form.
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
      - 3.25.0-beta2 adds no type either. A paused recording now says
        "Recording paused" on a lock screen that hides notification
        contents. 3.25.0-beta3 adds none and changes nothing here.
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
    "Confirm, once, the architecture recorded"): done, nothing is left to
    do (D, the items resolved for 3.25.0-beta3). The number stays, so that
    those after it keep theirs.
18. **Device pass, the release gates and the release checks** (§11
    Version and build, "Run the release gates of 3.25.0-beta3 on phones",
    and the same for 3.25.0-beta2, 3.25.0-beta1 and 3.24.0-beta1; §11 Device
    checks, through DEVICE_TEST_PLAN.md)
    - Do: run DEVICE_TEST_PLAN.md on the 3.25.0-beta3 build (the release
      asset, from `660f681`), on one arm64 Android 15 or 16 phone with
      dot-product instructions and 6 GB of RAM or more, plus the extra
      phones its sections 6 and 7 name where you have them, and decide on
      every failure. The gates of 3.25.0-beta3 (§11 Device checks, its five
      groups) hold what ordinary users would lose if one of its changes were
      wrong; they block any Play upload:
      - **The update** over 3.25.0-beta2 (S1.3, S1.4, S1.6, 7.G1 to 7.G3):
        every meeting is there and opens, every model still works and
        nothing is downloaded again, a download that was under way starts
        afresh and finishes, and a speaker model whose file was replaced
        goes on naming the person whose voice was saved with it.
      - **One download of each kind of model**, Parakeet v3 among them
        (7.G4): it arrives and is accepted.
      - **The question about a recording left over** after an accuracy
        check: only Delete recording deletes it (7.G5), and Keep it keeps
        it (7.G6).
      - **The unlock** on that phone (P0-11) and on every other Android
        version in reach, first of all Android 10 with a PIN and no
        fingerprint (extra A).
    - The gates of 3.25.0-beta2 (§11 Device checks, its five groups), on the
      same 3.25.0-beta3 build, which carries all of its fixes, block any
      Play upload just as much. They are ordinary use that a mistake in its
      fixes would break:
      - **The update** to it over an older build, followed by this one (S1.2c,
        S1.4, S1.6): every meeting is there and opens with all that belongs to
        it.
      - **Backups**: an encrypted one made and restored, once keeping and
        once replacing what is on the phone (P0-9, P0-10), a file saved
        over an older one (7.F1), and a whole library restored on a clean
        install with nothing skipped (W3, and W4 for a library of your
        own).
      - **Imports** by a share, with Import a recording and from the icon's
        shortcut, each also with the app lock engaged (P0-12b, P1-1b,
        P0-11c).
      - **An export** over a file that is there already (7.F1).
      - **A model download** that is stopped and goes on (P2-3).
      - **The AI server**, for whoever has one: used only after Save, still
        trusted at home afterwards (if possible on a network with IPv6
        addresses too), and given the weekly digest only at a tap (5.F1,
        5.F4, 7.F2). Without a server, write the decision to release
        without these three beside them in PLAY_RELEASE.md §11.
    - The gates of 3.25.0-beta1 (§11 Device checks, its four groups;
      DEVICE_TEST_PLAN.md section 7), on the same 3.25.0-beta3 build, which
      carries all of its changes, block any Play upload just as much:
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
      DEVICE_TEST_PLAN.md section 6), on the same 3.25.0-beta3 build,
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
      - **Installing over the previous build**, 3.25.0-beta2 (S1.3 and
        S1.4, counted as P0; §11's update-path item, and now a gate of
        3.25.0-beta3 too): on the phone that has the previous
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
    - Why: nothing in 3.25.0-beta3, 3.25.0-beta2, 3.25.0-beta1 or 3.24.0-beta1
      has run on a device (nor, as far as these files record, has
      3.23.0-beta1); every expectation comes from the code and its JVM tests.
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
         and a short TalkBack pass (§7, §8 step 7).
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
   - Do: push a dry-run tag, `android-v3.25.0-beta3-dryrun`, on the
     3.25.0-beta3 release commit `660f681`, whose branch build is green,
     once the owner agrees to a signed build with the stored key, and
     preferably after A5 to A7, so that the run also shows that the
     environment lets a release tag through. It was never pushed for an
     earlier release; 3.25.0-beta3 is now the better commit for it, since it
     is the build the phone checks run on. Not `android-v3.25.0-beta3`: that
     is A19's tag, on the later A8/A9 commit, and both runs upload an
     artifact of the same name. The run warns that the tag does not match
     versionName, which is expected here; both engine digests are recorded
     in that commit (from `6f31aef`), so it gets past its first check. Its
     bundle still has the placeholder support address and effective date
     compiled in and must never be uploaded to Play; delete the tag when
     done (`git push --delete origin android-v3.25.0-beta3-dryrun` and `git
     tag -d android-v3.25.0-beta3-dryrun`). Read the whole log, then check:
     both ABIs pass `check_16kb_alignment.py`; the uncompressed `.so`
     entries of the APKs generated from the AAB (bundletool `build-apks`)
     pass `zipalign -c -P 16 -v 4`; the native debug symbols in
     BUNDLE-METADATA include `libmeetily_native_v82.so`; keep the
     `check_jni_exports.py` output for the `.aab` and record the AAB size
     under Notes and gotchas. In the sign job: "1 App Bundle(s) signed" with
     one "…app-release.aab: one signer, certificate SHA-256 83:97:…" line.
     In the downloaded `meetily-android-release`, `keytool -printcert
     -jarfile bundle/release/app-release.aab` shows exactly one signer with
     the upload certificate, and `apksigner verify --print-certs` (§1) shows
     the same certificate on both APKs.
   - Why: `bundleRelease -PuncompressedNativeLibs`, the `.aab` checks and the
     sign job's bundle signing have never run in CI. On a computer they ran on
     2026-12-27 with the code of 3.25.0-beta2, the signing with a throwaway
     key: that first try found that no bundle could be built (cured by
     `0b10202`), and since then every check passes, the 16 KB alignment of the
     APKs that bundletool makes for Android 8.0 and 14 (arm64) and 16 (x86_64)
     among them. The bundle of 3.25.0-beta3, built the same way on 2026-12-28
     and not signed, passes the export check and the 16 KB check.
2. **Fill the placeholders once the owner sends them** (A8, A9)
   - Do: put the support address and the effective date into
     `strings_support.xml`, `strings_privacy.xml` and
     `docs/privacy-policy.md` (both places for each), run the local checks
     and CI. That commit, not an earlier one, is the one to tag for A19.
   - Why: both values are compiled into the app.

## C. Can wait

### C1. Before the production (paid) rollout (42, plus the Accessibility checks)

| Item | Section | Why it can wait until production |
|---|---|---|
| Signing key and beta users: which key signs the Play version, and how the beta users move to it | Play Console declarations | Internal and closed tests work with either choice; Google allows the change only before the first open testing or production release. With Google's key, the default, every beta user has to export a backup, uninstall, install from Play and restore (§8, Moving the beta users to the Play version). |
| Mark the GitHub releases of 3.25.0-beta2 and before as superseded | Version and build | Not a Play step, and a matter of minutes: do it as soon as 3.25.0-beta3 has passed the update steps on a phone (S1.3, S1.4, S1.6), so that nobody installs an older build without the fixes made since. Tell the testers too: Recap does not look for new versions. |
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
| *Decision*: "Keep meeting audio" off now removes an audio-only recording's audio after its first complete transcript | Product decisions | Deletes user data automatically; the privacy policy now says so. Confirm before paying users rely on it. From 3.25.0-beta3 the recording of an incomplete transcript can go too, but only when the user chooses it at the question after an accepted accuracy check (D). |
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
| *Decision*: Private endpoint is used only after Save, and what it is writing sends nothing more once the engine or the address changes (3.25.0-beta2) | Product decisions | The safer behaviour ships behind its gate (A18, the AI server). The cost: whoever leaves Settings without Save keeps the on-device engine, and stopped work has to be started again. |
| *Decision*: one answer per address for sending automatically, for summaries and names together (3.25.0-beta2) | Product decisions | It decides what leaves the phone without a tap; confirm before paying users rely on it, or ask for each of the two. |
| *Decision*: deleting a saved voice deletes all speech kept with it, and saving one says that speech is kept (3.25.0-beta2) | Product decisions | Voice recordings of other people: confirm the texts and that the deletion cannot be undone. |
| *Decision*: a guest known only by e-mail address gets a name made from it (3.25.0-beta2) | Product decisions | Keeps addresses out of meetings and AI requests; the cost is a guessed name, which the user can correct. |
| Review the 3.25.0-beta3 strings on a phone | Product decisions | Wording only: a model file that is not the expected one or is no longer offered, the questions before a model is deleted or a speaker model is picked, "Keep meeting audio" and the question about the recording, a change that could not be saved, and the photo line of a Markdown export. Look at the pop-up messages with larger text too: from Android 12 they are cut after two lines. |
| Review the 3.25.0-beta2 strings on a phone | Product decisions | Wording only: the texts in Settings about the AI endpoint, kept recordings and saved voices, the questions about sending automatically, the digest's button, the questions after a crash, and a few messages. |
| Review the 3.25.0-beta1 strings on a phone | Product decisions | Wording only: storage and audio messages, the "Not recording" dialog, the home caption after a stop ("Recording stopped — tap to return"), and the two notes under the clock, for the microphone and for device audio. |
| Review the 3.24.0-beta1 strings on a phone | Product decisions | Wording only: "Searching…" and the failed-Resume status. |
| Review the 3.23.0-beta1 strings on a phone | Product decisions | Wording only; many are new questions at Save and on sharing. |
| Review the Batch 7 strings on a phone | Product decisions | Wording only. |
| Review the Batch 6 strings on a phone | Product decisions | Wording only; LiveUpdatesTest already enforces the 6-character chip limit. |
| Review the Batch 5 strings on a phone | Product decisions | Wording only. |
| Accessibility Scanner and TalkBack pass (Device checks, Accessibility) | Device checks | Blocks promotion past internal testing (§7), so before the closed test and production; also before claiming screen-reader support. |

### C2. After the first upload, or later (64)

| Item | Section | Why it can wait |
|---|---|---|
| Move the other five workflow actions to their newer major versions | Version and build | Every action is pinned to a commit id and works today; setup-java v4 is deprecated upstream, so plan a tested move. The one with a known defect that reached this build, download-artifact, is moved (D). |
| Update Gradle to 8.14.9 and regenerate its wrapper; consider dependency verification | Version and build | Needs a machine that can run Gradle. The 8.14.8 distribution is already checked against its SHA-256, and what 8.14.9 fixes concerns nothing this build uses; the jar, the scripts and `verification-metadata.xml` remain as well. |
| Guard against republishing an old build by re-running its run | Version and build | Accepted for now: only someone with access to the Actions page can re-run, and the release notes then name the old build's commit, digest and certificate. |
| Optional: let CI attest the APK it publishes | Version and build | An extra proof of which workflow and commit a download came from; the check of the upload certificate (§1) already tells a genuine file from another. |
| Watch sherpa-onnx v2.0.3 for regressions | Version and build | Ongoing; the fallback steps are written down. |
| Measure what KleidiAI costs in size | Version and build | Only feeds `ACCELERATION_FINDINGS.md`. `gh` cannot authenticate in the review environment, but the public REST API (`api.github.com/repos/<owner>/<repo>/actions/jobs/<job_id>/logs`) returns job logs without it. Compare APK sizes only: CI has built no AAB. |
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
| *Decision*: whether to recommend Parakeet Ultra | Product decisions | An opt-in model that is never suggested. The re-export this item waited for is there since 2026-12-24, and 3.25.0-beta3 pins the model at it; what is left is a look on a phone before anybody recommends the model. |
| *Decision*: keep KleidiAI on, restrict it, or turn it off | Product decisions | Needs the KleidiAI device checks first. |
| *Decision*: suggest the opt-in models on first run | Product decisions | None is suggested today; needs quality and speed checks first. |
| *Decision*: long press starts multi-select | Product decisions | Changes habits only for existing sideload users; Play users start fresh. |
| *Decision*: clean-up safety stop at 10 meetings | Product decisions | A conservative default against data loss; the held-back batch is now also shown on the Storage screen. |
| *Decision*: Manage space replaces Clear storage | Product decisions | The privacy policy already says uninstalling removes everything. |
| *Decision*: vocabulary term goes first after Find & replace | Product decisions | Ordering and wording nicety. |
| *Decision*: German summaries drifting into English in the condense prompt | Product decisions | Depends on a device check. |
| *Decision*: nudge the users of a replaced speaker model towards its new entry (CAM++ from 3.19.0-beta1, the three WeSpeaker models from 3.25.0-beta3) | Product decisions | Affects only existing installs, which go on using the file they have. |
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
| *Decision*: only the nearest 50 reminders hold an alarm, and restored reminders already due are not posted (3.23.0-beta1) | Product decisions | Matters only past 50 pending reminders, or for a restore of overdue ones. |
| *Decision*: the leftover-file sweep's limits, and the audio-removal retry only after a clean first transcript (3.23.0-beta1) or, from 3.25.0-beta3, once the user chose to delete the recording after an accuracy check | Product decisions | Conservative on purpose: it never deletes a file anything still refers to; what it leaves costs only space. |
| *Decision*: hardening left as it is in 3.23.0-beta1 (listed below) | Product decisions | Each part needs a phone, a native change or a larger redesign. |
| Follow-up: a camera photo that arrives after its recording session ended | Product decisions | Rare; the photo is kept, not lost, until its meeting is erased. |
| *Decision*: review notes left as they are (3.23.0-beta1) | Product decisions | Each is documented in the README and §11; changing any would change what an ordinary user sees, or be a larger change than the risk warrants. |
| Follow-up: on Android 12 and 12L, Android reads some launches from another app before Recap's check runs (older than these fixes) | Product decisions | Found in the review; Android 13 and later block such launches. Needs a finding and a fix of its own. |
| *Decision*: the privacy-sensitive microphone, deferred (3.24.0-beta1) | Product decisions | Not shipped: a marked capture takes the microphone from other apps, and Android's own code shows that on Android 12 to 16 it would silence a VoIP call that Android's telecom service manages (the other person stops hearing you) whenever Recap is on screen or was resumed during the call, and voice-control accessibility services that are not on screen, for the whole recording. A future version needs a call-aware design (switch to an unmarked capture when the audio mode leaves normal, `AudioManager.addOnModeChangedListener`, API 31, as a new step in `CapturePause`), an opt-out for voice-control users, and its own phone gate with a telecom-managed VoIP app (mode owner uid 1000 in `adb shell dumpsys audio`) on Android 12 to 14 and on Android 16. The same design would fix the older far-field known issue (far-field is Recap's default tuning; its informational phone check is in §11). |
| *Decision*: on-device AI: the uncompressed cache for the small Qwen models, prompts counted and sent as full as they fit, and the model kept up to 5 minutes while its answer is read (3.25.0-beta1) | Product decisions | Ships behind its gates (A18), which decide whether the cache pays on a phone. The rest is tuning: fuller prompts take longer to read on 3B and larger models; Qwen 3.5 reads the whole prompt again for every question; with a 4,096-token window each section's notes get shorter from about ten sections on, and beyond about eight hours of meeting (sooner beside very long notes of the user's own or, in Ask, long earlier answers) their middle is still left out without a word; and prompts made before a model is loaded still use an estimate that is too generous for scripts such as Chinese. |
| *Decision*: an import from another app ends after ten minutes in which nothing of the file arrives (3.25.0-beta2) | Product decisions | Cancel works at once either way; the cost falls on cloud files that take longer to start, which have to be downloaded to the phone first. |
| *Decision*: files picked in Recap while the app lock engaged are imported after the unlock without a second question (3.25.0-beta2) | Product decisions | The user picked them in Recap; a share from another app still asks. |
| *Decision*: at most 100 action items a run, 300 rows on a page, and 50 tag and 50 series chips on home (3.25.0-beta2) | Product decisions | Matters only for very long meetings and lists. What is only not shown is kept and exported; what a run leaves out is not kept. |
| *Decision*: a restore leaves out a meeting that Recap could not list, open and delete, and meetings beyond what the home list can hold (3.25.0-beta2) | Product decisions | Backups that Recap wrote have none of the first kind, and the second matters only from about 15,000 meetings on where an app may use 128 MB; the message counts what was left out. |
| Known limits of 3.25.0-beta2, the same in 3.25.0-beta3: one more question about the network for some AI servers, a photo added while the phone is turned, a voice dialog that does not scroll, names in older meetings, and changes to a meeting of about a day of speech on a phone with little memory | Product decisions | Each is small or rare, and none loses a recording whose audio is kept; §11 has them in full. The two others, a change made while the phone is full and the app lock on an Android 10 phone without fingerprint or face hardware, are cured in 3.25.0-beta3 (D). |
| Known limits of 3.25.0-beta3: a model file that its publisher replaces on GitHub, or takes away, cannot be downloaded until Recap is updated; two cases in which nothing tells that a saved voice is not recognised; a recording left over is asked about only after an accepted accuracy check; and a change that a full phone could not store is held only by the open page | Product decisions | Each is rare, or can be put right by hand: models on the phone go on working, a voice can be saved again, and Remove audio takes a recording away. §11 has them in full. |
| Follow-up: androidx.biometric 1.4.0 for the app lock on Android 10 (3.25.0-beta3) | Product decisions | Recap opens Android's own page for the PIN there itself (its gate is in A18). The newer library does this on its own, so Recap's part could go; but it does so for every unlock there, which on some phones asks for the PIN although a fingerprint is set up. |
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
- Model download pins (`sha256`, `revision`): left empty then by the
  owner's decision, and filled in 3.25.0-beta3 (D).
- The limits the review of these fixes left as notes: the C2 item
  "review notes left as they are" and the C1 item on the AI reply
  limit, each listed in PLAY_RELEASE.md §11 Product decisions.

## D. Stale or already done

### Changed in code for 3.25.0-beta3 (phone gates open)

The model pins and the replaced speaker files were items of section 11
before, and the recording left over and the Markdown export were questions
to the owner (all four are among the resolved items below). The change on a
full phone and the app lock on Android 10 were known limits of
3.25.0-beta2. The first column says what the app does now. The code is done
and covered by unit tests, and the gates in A18 decide whether each works on
a phone.

| Item | Evidence |
|---|---|
| A model download is accepted only when it is the file that this version of Recap names. Every entry of the five model catalogues has the SHA-256 of its file, and a file on Hugging Face also the revision it is taken from. Another file is deleted, and the download ends with "Not the file Recap expects. Update Recap, then try again". An unfinished Parakeet or Nemotron model is completed only with files of the same upload, and a word re-timing archive that waits on the phone is compared before it is unpacked. A model that is complete on the phone is not compared again | `27fcd4b`, `718baa4`, `d5684d8`; the notification of a failed download shows its whole text (`14f8072`). `model_hashes.py` compares every file with its entry and fails on a difference (`64ce861`), and the Model hashes workflow runs it whenever a catalogue changes (`14f8072`). The code does not compile when an entry has no checksum, or a download is started without one (`a7385af`). Gates: 7.G1, 7.G2 and 7.G4. Checks: 7.G8 and 7.G9. That another file is refused has unit tests only: such a file cannot be produced on a phone. |
| The three WeSpeaker speaker models whose files were replaced on 2026-12-07 have new entries. A phone with an earlier download goes on using it, with the voices saved with it, until the user picks another model. The question before a pick is about the saved voices made with another model, and only those. A selected earlier entry whose file is gone gives way to the new one, and the question before an earlier download is deleted, alone or with others, says that it cannot be downloaded again and what becomes of the voices saved with it | `c843fa1`, `54ca68e`, `f2cb647`, `2f7a6b6`, `2a1c470`, `bd69892`. Gate: 7.G3. Checks: 7.G10, and W3 (+) for voices that a backup brings back. |
| With "Keep meeting audio" off, the recording of an incomplete transcript stays on the phone. When the user accepts an accuracy check of it, Recap asks whether to delete the recording, and names the meeting and its day. Only Delete recording deletes it. Keep it makes it an ordinary recording, and after Back the next accepted check asks again. When some of what the check heard past the point where the transcription had stopped, and past the transcript's last line, was left out, and none of the differences about that part alone was accepted, the transcript can still be continued, and nothing is asked | `7364083`, `8dbc1f8`, `bce8ebe`, `8b4dfcb`; tests in `f3b8c8c` and `8ae092e`. Gates: 7.G5 and 7.G6. Check: 7.G11. |
| A change on a meeting's page that cannot be stored, on a full phone for example, is said and kept on the open page, and Recap tries again when the page is left, turned or ended. When that fails too, it says that the last changes were not saved. The last try of a page that ends out of sight leaves what was stored meanwhile, such as the transcript of an accepted check. An answer that waits on the page and one stored after it are both kept. A participant's name with a comma in it, as a caption file can bring one, stays one name when the page is left, and names typed but not stored yet are kept when suggested speakers are applied | `9e7739f`, `85a3eed`, `fe737cb`, `8274bf5`, `b539c6d`, `ad58c28`. Checks: 7.G7, 7.G12 and 7.R6 (Remove audio). The names, the answers, and what was stored meanwhile, have tests on a computer only. |
| On Android 10 the app lock also takes the phone's PIN, pattern or password when no fingerprint or face is ready, or when the prompt ends without an unlock: Recap then opens Android's own page for it, and so does Settings before it switches the lock off. Up to 3.25.0-beta2, on an Android 10 phone without fingerprint or face hardware, the lock could be switched on, and Recap could then not be opened. Other Android versions are as before | `1670719`; more tests in `85a3eed`. Gates: P0-11 and extra A. |
| A Markdown export says "Recap app" in its line about photos, as the Word export does | `7743844`. Check: P0-8a. |

The 3.25.0-beta3 commits, for reference. On the Android branch they come in
this order: the four lanes, each with its merge (checksums; speaker models;
the recording left over; the full phone, the app lock and the Markdown
line), four corrections of the merged code, the bump, and what a review of
the merged code led to. The merges and the commits of this documentation
and of the privacy policy are not in the table.

| Commit | Area |
|---|---|
| 27fcd4b | Model downloads: accepted only when the file is the one its entry names |
| 718baa4 | Parakeet and Nemotron: an unfinished download completed only with files of one upload |
| d5684d8 | Word re-timing: a kept download compared before it is unpacked |
| 64ce861 | `model_hashes.py`: every model compared with its entry; a difference is a failure |
| 59be0fa | Tests |
| c843fa1 | Speaker models: new entries, each with a file of its own, for the three that were replaced |
| 54ca68e | Speaker models: a selected one whose file is gone gives way before Settings names it |
| f2cb647 | Speaker models: the question before a pick is about the voices of another model only |
| 2f7a6b6 | Speaker models: what cannot be downloaded again is said before it is deleted |
| 64c890e, ead94e7 | Speaker models: comments |
| 87470d4, 0989ae9 | Tests |
| f3b8c8c | Recordings that are to go: tests, and a comment |
| 7364083 | Recordings that are to go: the question after an accepted accuracy check |
| 8ae092e | Tests |
| 9e7739f | Meeting page: a change that could not be saved is said, and tried again on leaving |
| 1670719 | App lock: the PIN on Android 10 phones whose prompt cannot ask for it |
| 7743844 | Markdown export: "Recap app" |
| 14f8072 | Model files compared whenever a catalogue changes; the whole text of a failed download |
| 2a1c470 | Texts: what deleting a replaced model takes along |
| 8dbc1f8 | The question about a recording names the meeting |
| 85a3eed | Meeting page: only names that were changed are taken over; shorter messages |
| 401aa6d | Version 3.25.0-beta3 (versionCode 122) |
| bce8ebe | The question about a recording: not while the transcript's missing end was not accepted; it names the day and what goes |
| fe737cb | Meeting page: one more try when the page is turned or ended out of sight; names being typed are kept |
| bd69892 | Speaker models: what becomes of saved voices when several models are deleted |
| 1b144d4 | Tests |
| 8274bf5 | Meeting page: its last save leaves what was stored since a save failed |
| 8b4dfcb | The question about a recording, and Continue: where a transcript still stops after part of a check is accepted |
| a7385af | Model files: an entry or a download without a checksum does not compile |
| b539c6d | Meeting page: a change that waits gives way only as the page ends |
| ad58c28 | Meeting page: an answer that waits and one stored after it are both kept |
| 6d6128a, 86c7740, d0c9dec | Comments |

### Resolved for 3.25.0-beta3 (ticked in section 11)

Except for the bump, all were open in 3.25.0-beta2's count, under the labels
they had there.

| Item | Evidence |
|---|---|
| Bump `versionCode` to 122 and `versionName` to `3.25.0-beta3` (§11 Version and build) | `401aa6d`, a commit of its own on the merged code. |
| *Was B3*: Run CI on the 3.25.0-beta3 release commit (§11 Version and build) | Run 52262219513 on `660f681` (2026-12-28) passed its build, sign and publish jobs: the unit tests, `lintVital`, R8, all three native builds, both engine archives matching their recorded digests, the three `ggml pair` lines, the export check (18 names per library) and the baseline profile check. The publish job created the prerelease v3.25.0-beta3; the branch got no commit. The Model hashes workflow, started by the same push (run 52262219496), read `ok` for all 55 rows. The APK is 26,728,724 bytes, SHA-256 `d6ccc473…` (in full in PLAY_RELEASE.md), signed with the upload key; permissions, services and receivers are those of 3.25.0-beta2. CI has built no AAB (B1), and nothing has run on a phone (A18). |
| *Was A17*: Confirm, once, the architecture recorded for each of the 15 on-device AI models (§11 Version and build) | Read on 2026-12-27, and on 2026-12-28 with another reader, from the start of each of the 15 files at its pinned revision: every recorded value is right. A new entry, or one that is moved to a newer file, needs the same (§8, step 3). |
| *Was C1*: Give the replaced speaker files keys of their own (§11 Version and build) | Done as for CAM++: `c843fa1` and the commits beside it in the table above. Its gate is 7.G3; what is left is among the known limits of 3.25.0-beta3 (C2). |
| *Was C1*: *Decision*: "Meetily app" in the Markdown export (§11 Product decisions) | The owner decided on 2026-12-27 that the line names Recap, as in the Word export: `7743844`. |
| *Was C1*: the open question on a recording that stayed because its transcript was incomplete (§11 Product decisions) | The owner decided on 2026-12-27 that Recap asks: `7364083`, `8dbc1f8`, `bce8ebe`. Its gates are 7.G5 and 7.G6. |
| *Was C2*: *Decision*: model files (3.23.0-beta1; §11 Product decisions) | Superseded. llama.cpp moved to v1.1.1 in 3.24.0-beta1, and on 2026-12-27 the owner decided to fill the pins. The architecture check and the size ceilings stay, and from 3.25.0-beta2 an interrupted download goes on only while the server still offers the same file. |
| *Was in D, as stale*: Fill the model pins (B55; §11 Version and build) | `27fcd4b`, and `c843fa1` for the new speaker entries. How an entry is moved to a newer file, and the comparison before every release: §8, step 3. |

### Fixed in code for 3.25.0-beta2 (phone gates open)

None of these was an item of section 11 before; they come from the security
and privacy review of 3.25.0-beta1 and from the review of its fixes. The
first column says what the app does now. The code is done and covered by
unit tests, and the gates in A18 decide whether each works on a phone.

| Item | Evidence |
|---|---|
| An AI run keeps the engine it began with, and one on the private endpoint sends nothing more once the engine or the address is changed. The endpoint is used only after Save settings. The weekly digest goes to it only at a tap on Write with AI, and when it writes none, the reason stays beside that button until the next tap | `03d7783`, `1bba50e`, `e75682e`, `8f70847`, `ddf3392`, `cca7dee`, `af7d724`, `9a58a7d`. Gates: 5.F1 and 7.F2. Check: 5.F20. |
| A plain-http endpoint gets something only on the networks confirmed for it, also where addresses are IPv6 or lie behind a router | `bab9785`. Whoever uses such an address is asked once more at Save. Gate: 5.F4. Check: 5.F19. |
| An interrupted model download goes on only while the server still offers the same file, and starts again otherwise | `9932aed`; tried with the app's own downloader against both model hosts (2026-12-25, not on a phone). Gate: P2-3. |
| A meeting file is read as the same meeting by every part of the app, and a restore takes only meetings that Recap can list, open and delete again | `62e30b0`, `41f3214`, `292b0ce`. Gates: P0-9, P0-10, W3 and W4. |
| The home list, its search, a restore and the reminders keep within fixed limits of memory, also with a very large library. The weekly digest made on the phone lists at most 300 meetings and 300 open items, and it and Follow-ups say so when there is too little memory. A star, a tick or a summary of a meeting too large for the memory fails, where it used to close Recap; the clean-up goes on past such a meeting, and a recording past a save that does not fit | `97ffd88`, `9c0d89b`, `d0fb3dd`, `e0f801f`, `1a9735a`, `e0fa15e`, `c84bd1b`, `bb9ea63`, `aa004b8`, `ceea2c0`, `3a457d4`, `4e094d6`, `a0a5421`, `8fa232c`. Gates: S1.4 and W3. Checks: 7.F3, 5.C11 and 6.L7. The clean-up past a meeting that is too large and the recording past a save that does not fit have unit tests only: on a phone they need about a day of speech or more. |
| More of what cannot be stored is now told. Audio that was to be removed stays, also in the meeting's open page, and a second try that Android cuts off is finished at the next start; enhanced notes, topics and re-timed words are not reported as done; and the calendar export of Follow-ups says when it could not read the items | `bf703c1`, `876d56c`, `814b8a5`, `a7715a3`, `c25b8f4`, `b3e8c9c`, `ceea2c0`, `8fffb78`. Check: 7.R6 (Remove audio). |
| A transcript longer than any meeting's is planned for the on-device AI by an estimate. Counting its words with the model could take minutes | `a6aa9ef`. No phone check: it needs more than 20,000 lines. |
| The Play bundle can be built, and holds only the two processor types Recap has engines for. Before, Gradle stopped; and with ML Kit's 32-bit libraries Play would have offered Recap to phones on which it transcribes nothing | `0b10202`. Found by building the bundle on a computer for the 16 KB item, and checked there on 2026-12-27. B1 is its first run in CI. |
| A weekly digest or a list of action items too long for Android to hand over is refused with a message; Android could drop it without a word. A meeting's title is handed over in the length a list shows, at most 300 characters; the brief, which finds a series by it, gets up to 1,000 | `8e7e6d7`, `9ae8d2d`, `bda6f49`, `4258bbb`. Check: 7.F3 (the list of action items). |
| Deleting a saved voice deletes all speech kept with it. Erasing a meeting also deletes what an unfinished save of its accuracy check or proposed names left, and its title in the home list's cache | `c5e7774`, `30d410f`, `9ce2a65`, `aefc073`. Check: 5.E5. |
| An export or a backup replaces the file it is saved over, and Cancel at a backup's passphrase leaves that file as it was. An export or a share that takes more memory than there is says so, and an export of the whole library goes on with the other meetings | `b41c80a`, `5662a43`, `dfa4d6e`, `e2c1ff0`, `d857129`, `82ab397`, `74237e5`. Gate: 7.F1. |
| A picked photo, attachment or backup is opened only as a file that another app offers, as imports always were. Photos and attachments are copied without holding up the screen, and only as long as some space stays free. Photos of unusual shape or with damaged details are shown too | `6567955`, `3a3d704`, `f1a2fed`, `5a95ca7`, `8e87f58`, `fc1a746`, `114bc48`, `f259ea5`, `7adb636`. Check: 5.I6. |
| "Hide content from screenshots" also covers the dialogs for passphrases, voices and summary styles, those that name the AI server, and the open lists of the dialog "Remove a passage". A lock screen that hides contents says "Recording paused" during a pause | `8b41b94`, `e6a57f3`, `7c62c6c`, `40bf718`. Checks: P1-7a and P2-5. |
| An import does not wait for an app that does not answer: Cancel works at once, and after ten minutes without anything of the file the import ends and says why, in a dialog while its screen is open. Files picked in Recap wait for the unlock, as shared ones did. A stated length of more than a day no longer dates the meeting | `fe36923`, `3b459fc`, `d49b8de`, `b309600`, `f57b8eb`, `e32c16c`, `a20b5f1`, `5296b09`, `49b5d1a`. Gates: P0-11c, P0-12b and P1-1b. Check: 5.A7. |
| Names, chapter titles and action items that an AI writes are plain text on one line each, and a task of several people keeps their names. Long notes, summaries and lists open quickly and are exported whole. A question that failed is told from an answer by its mark in the meeting's file | `d11b002`, `bb926e6`, `4da64dc`, `941524b`, `6d7642e`, `091e143`, `6fa9f9a`, `09986ed`, `515d00a`, `80ddc6c`, `604d8f3`, `3290183`, `3470df5`, `97d8e5e`, `a407d65`. Checks: P0-4a, 7.F3, 5.F2 and 5.F14. The changed native lines (`80ddc6c`) ran on an x86 desktop, with the vocabularies and templates of every model family offered. |
| No e-mail address of a calendar guest is kept as a name | `f35530f`. Check: 5.G5. |
| Settings names what an AI endpoint gets, the recordings that stay with "Keep meeting audio" off, and the speech kept with a saved voice. The questions about a crash report say what it holds, Report AI output names what its email holds, and the reports of a CI build name its commit | `fdf714a`, `4dfb471`, `4438db1`, `37b0720`, `8cea734`, `c039479`, `a7b4591`, `dee3bd2`, `efd6d56`, `14b8948`, `013642d`, `729f9c0`. Checks: P1-9b, P1-12b, and the review of the strings (C1). |
| The two scripts around signing: `apk_cert.py` refuses a file whose certificate can be read in more than one way, and `make_upload_key.sh` names the signing environment and the places where a new key's certificate has to be written | `8a500e5`, `0ee6f74`, `1a80df5`, `fbac21e`, `ff5e325`. Nothing of it runs on a phone. |
| The jobs that sign and publish unpack the build's files with a newer version of GitHub's own step, which keeps every file in its folder and refuses an archive whose digest is not the one recorded at the upload | `4e68a34` (GHSA-6jrj-vc65-c983 is about the library that unpacked for the version before); a test (`631dcbe`) fails when a step of another project is no longer named by its commit, or this one goes back to an older version. Both versions were run on a computer against a stand-in for GitHub's artifact service, with a good archive, a crafted one and a wrong digest. The CI build was the first real run of the new one. |

The 3.25.0-beta2 commits, for reference. On the Android branch they come in
this order: the change to the tests, the merges of the six lanes, six
commits made on the merged code, and the bump; then what the review of the
whole led to, in single commits and in merges. The commits of this
documentation and of the privacy policy are not in the table, except the
last change to the policy (`d19d7b0`).

| Commit | Area |
|---|---|
| 4386a78 | Tests: the unit tests run on Android's own JSON code |
| 62e30b0, 292b0ce, 41f3214 | Meeting files: read as the same meeting everywhere; a restore takes only what can be listed, opened and deleted again |
| 97ffd88, 9c0d89b, d0fb3dd, e0f801f, 1a9735a | Home list and search: limits on chips, tags and the memory they take |
| c5e7774 | Saved voices: a voice deleted with all that is kept of it; restored voices scaled |
| 9ce2a65, aefc073 | Nothing left of a second transcript, of proposed names, or of an erased meeting's title |
| c84bd1b, bb9ea63 | Reminders: the library read one meeting at a time; at most 50 late reminders in one pass |
| b694d05 | Merge of the lane for meeting files, backups, voices and reminders |
| b41c80a, 5662a43 | Exports and backups saved over a file |
| 6567955, 3a3d704, f1a2fed, 5a95ca7 | Picked photos, attachments and backups |
| 8e87f58, fc1a746, 114bc48, f259ea5, 7adb636 | Photos: unusual shapes and damaged details; comments |
| 8b41b94 | Dialogs that follow "Hide content from screenshots" |
| 40bf718 | "Recording paused" on the lock screen |
| 77b9a07 | Tests |
| 77321ee | Merge of the lane for exports, picked files, dialogs and the lock screen |
| 03d7783, 1bba50e | AI engine: one run, one engine; Settings shows the engine in use |
| e75682e | AI engine: the private endpoint waits for Save |
| cca7dee | Weekly digest: sent only at a tap |
| 9932aed | Model downloads: resumed only with the rest of the same file |
| bab9785 | Networks confirmed for plain http: IPv6 and routed addresses |
| d11b002, bb926e6, 4da64dc | Suggested speaker names and chapter titles from a model |
| 80ddc6c | On-device AI: earlier answers handed over as plain text (`chat_render.cpp`) |
| 455c377, 81c0584 | Tests |
| d1dc6c2 | Merge of the lane for the AI engine, the network and downloads |
| fdf714a, 4dfb471, 4438db1, 37b0720, 8cea734, dee3bd2 | Texts in Settings and after a crash |
| 8a500e5, 0ee6f74, 1a80df5 | `apk_cert.py` and its self-test |
| fbac21e, ff5e325 | `make_upload_key.sh` |
| 729f9c0 | The build's commit in crash, bug and AI reports |
| ad1f064 | Tests |
| 6d49d51 | Merge of the lane for texts, signing scripts and the build stamp |
| 941524b, 6fa9f9a, 09986ed | Action items, and long meetings on the meeting page |
| 515d00a | A failed question told by its mark |
| f35530f, 6697a4c | Names of calendar guests; a test |
| 604d8f3, 3290183, 3470df5, 97d8e5e | Long texts: the check for a summary's notice, the layout, Word and subtitle exports |
| 662c6fb | Tests |
| d404528 | Merge of the lane for AI replies, calendar names and the Word export |
| fe36923, 3b459fc, d49b8de, b309600 | Imports that do not wait for an app that does not answer |
| 49b5d1a | The date of an imported recording |
| 5296b09 | Files picked in Recap wait for the unlock |
| 98b8c94, dcafbc9, 6ace583 | A comment and tests |
| 587e219 | Merge of the lane for imports |
| 30d410f | Saved voices: a message when some of a deleted voice is left |
| e6a57f3 | The AI server's address kept out of screenshots of its dialogs |
| c039479, 8f70847 | Texts in Settings: what automatic sending sends; the endpoint waits for Save |
| af7d724 | Weekly digest: why the server wrote none |
| 35ba267 | A comment on what a backup leaves out |
| 585e8ac | Version 3.25.0-beta2 (versionCode 121) |
| 6d7642e, 091e143 | Action items: a task of several people; no task from an empty entry |
| 4b6401f, 68014b4, 85eee8d | Tests |
| ed62411 | Leftover files and Recently deleted: the names of all meetings gathered in one go |
| ddf3392 | AI engine: the line under the two choices goes once the endpoint is in use |
| a407d65 | Subtitles: a very long speaker name shortened on each cue |
| dfa4d6e | Exports: a message when there is not enough memory |
| a7b4591 | Texts in Settings: the user's own name among what is sent |
| 7267d68 | Tests |
| e0fa15e, 375dccd | Home list: caption files of the size limit listed where an app gets 96 to 128 MB; comments on two limits |
| 3ceb044 | Tests |
| 9a58a7d | Weekly digest: why there is none stays beside the button until the next tap |
| aa004b8 | Weekly digest and Follow-ups: short enough to show; messages when there is not enough memory |
| f57b8eb | Imports: a message when the other app did not answer in time |
| 7c62c6c | Lists of the passage dialog that follow "Hide content from screenshots" |
| cbf7411 | Merge of the repairs of the review |
| d0f1da2 | Tests |
| e2c1ff0, d857129 | Exports: a library export goes on past a meeting that takes too much memory; messages when there is no memory to begin |
| efd6d56, 14b8948 | Texts: what Report AI output's email holds, what a crash report holds, what clean-up can remove |
| 2afa500 | A comment in the manifest |
| e32c16c | Imports: why one failed, in a dialog while its screen is open |
| 8e7e6d7 | Sharing: one limit of length for texts handed to other apps |
| 4e68a34 | Workflows: the build's files unpacked by a step that keeps them in their folder |
| 16c6bec, 609d676 | Tests |
| a20b5f1 | Imports: what helps when no file of another app can be imported any more |
| ceea2c0 | Meetings too large for the memory: a star, a tick or a summary fails, Recap goes on |
| 9ae8d2d | Follow-ups: Report AI output reads no more items than its email holds |
| 013642d | Texts: the memory and the on-device work that a report of a recorded close names |
| 82ab397 | Sharing: a message when there is no memory for it |
| 631dcbe, ffabeee | Tests |
| d19d7b0 | Privacy policy: the sentence on the network state names the network that was refused |
| 8fffb78 | Follow-ups: a message when its calendar export could not read the items |
| 0b10202 | The Play bundle: can be built, and only for the processor types Recap has engines for |
| a66d73c | Tests |
| a6aa9ef | On-device AI: a text longer than any meeting is planned by the estimate instead of counted |
| bf703c1 | Remove audio: a message when the audio stays because the meeting could not be saved |
| 74237e5 | Sharing: advice that helps when there is not enough memory |
| 3a457d4 | Clean-up: goes on past a meeting too large for the memory |
| 4e094d6 | Recording: goes on past a save there is no memory for |
| b3e8c9c | Enhanced notes and re-timing: what a failed save left |
| a16bf40 | Tests |
| 876d56c | Remove audio: audio that stays also stays in the meeting's open page |
| 1545c1e | A test: both copies of the privacy policy say the same |
| 814b8a5 | Remove audio: waits for a running save before it notes what to give back |
| a89068b | Tests |
| a0a5421 | Library: what takes much memory is read one file at a time |
| 8fa232c, 03f7e32 | Home search: the text it keeps gives way before the memory runs out |
| 588db80 | Tests |
| a5c4cdb | Merge of the change to how the library is read |
| 3e94c2b | Tests |
| a7715a3 | Remove audio: an edit made while it fails keeps the recording too |
| bda6f49 | Sharing and Ask: a meeting's title goes to Android in the length a list shows |
| 7530b94 | The text about live transcription: one percent sign |
| e37b12c | Tests |
| 4258bbb | Pre-meeting brief: it gets all of a title that tells its series |
| 5af7200, 85dc664 | Tests |
| c25b8f4 | Remove audio: the note for the next start is written at every try |

### Resolved for 3.25.0-beta2 (ticked in section 11)

| Item | Evidence |
|---|---|
| Bump `versionCode` to 121 and `versionName` to `3.25.0-beta2` (§11 Version and build) | `585e8ac`, a commit of its own on the merged code. |
| Check the published security advisories of every library in the app (§11 Version and build) | Done 2026-12-27, with a second reader. No engine and no library has to be updated for this release; the one defect that reached the build, in the step that fetches the build's files, is replaced (`4e68a34`). What stays open concerns ML Kit's closed part, or needs a changed model file, which from 3.25.0-beta3 no longer arrives by a download: §11 has it. |
| *Was B3*: Run CI on the 3.25.0-beta2 release commit (§11 Version and build) | Run 52090104518 on `62e618e` (2026-12-27) passed its build, sign and publish jobs: the unit tests, `lintVital`, R8, the NDK build of the changed `chat_render.cpp` for all three native builds, both engine archives matching their recorded digests, the three `ggml pair` lines, the export check (18 names per library) and the baseline profile check. The two steps that fetch the build's files ran with their new version for the first time. The publish job created the prerelease v3.25.0-beta2; the branch got no commit. The APK is 26,716,436 bytes, SHA-256 `9999df4b…` (in full in PLAY_RELEASE.md), signed with the upload key; permissions, services and receivers are those of 3.25.0-beta1. CI has built no AAB (B1), and nothing has run on a phone (A18). |
| *Decision*: the weekly digest and the private endpoint (§11 Product decisions) | Made by the owner before the code was written: the digest goes to the endpoint only at a tap (`cca7dee`, `af7d724`). Its gate is 7.F2. |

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
| *Was B1*: make the signed-AAB workflow runnable (§2 and §8 step 4, now step 5, *prose*) | 3e9c9c8: `release-android.yml` runs on `push: tags: ["android-v*"]` (a tag push uses the tagged commit's workflow, so it works from the Android branch), warns when the tag does not match `versionName`, decodes the keystore only around the signing step, and gained the 16 KB check (`check_16kb_alignment.py`) and the baseline profile check that only `build-android.yml` had. §2 and §8 step 5 now say how to start it (the docs commit). Its first run is B1. |
| *Was B2*: make the privacy policy and terms hostable (§3, *prose*) | The docs commit that adds this file: `docs/terms-of-use.md`, word for word the in-app `terms_of_use.txt`, beside `docs/privacy-policy.md`, and §3's hosting steps rewritten for GitHub Pages from the Android branch's `/docs` (`main` has no policy). The Pages setting is A10. |
| *Was B3*: credit nlohmann/json in the open-source notices (§11 Legal, "Pre-existing licence gap") | 3e9c9c8: nlohmann/json 3.12.0 (MIT) has its entry and licence text in `notices.txt` and `build_notices.py`, produced by the script with the committed ONNX Runtime text substituted. cpp-httplib stays in C2. |
| The Markdown "Meetily" item's backup-name half (§11 Product decisions) | 83c44b0 (N24): the default backup names are `recap-backup.zip` and `recap-backup.recapbak`. The Markdown export's line followed in 3.25.0-beta3 (`7743844`). |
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

### Done or stale before 3.22.0-beta1 (11 checklist items, 1 prose step)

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
| Run CI on the branch you merge | Done for 818d523, for 3.22.0-beta1 (`cb0f186`), for 3.23.0-beta1 (`a12c5d7`) and for 3.24.0-beta1 (`bcc1c51`, and again on `6f31aef`; D, its table). For 3.25.0-beta1: `97e357a` and `7a39311` (D, its table). For 3.25.0-beta2: `62e618e` (D). For 3.25.0-beta3: `660f681` (D). |
| Record the export after-figures | Superseded, not recorded: Batch 5 merged those libraries, and `ACCELERATION_FINDINGS.md` records the merged library's file sizes only, not the `.dynsym`, `.dynstr` or relocation figures. Run 45216817663 has them if wanted (arm64: 18 exports; `.dynsym` 4,824; `.dynstr` 2,807 or 2,811; `.gnu.hash` 136). |
| Network state permission | Nothing to do: the network-state line is in both copies of the policy (`docs/privacy-policy.md` and `privacy_policy_body`), and from 3.23.0-beta1 both also say it is read to recognise the networks confirmed for a plain-http AI address, with a fingerprint of each kept on the phone. Still no declaration and no Data safety change. |
| Republish the privacy policy with a new date | Does not apply yet: the policy has never been published (the GitHub API reports `has_pages=false`, and the placeholders are still there). Both copies carried every change from 3.16 to 3.22.0-beta1, checked word by word (by hand: until 3.25.0-beta2 PrivacyPolicyDriftTest compared only the section headings and the two placeholders; now it compares every word); 3.23.0-beta1's docs commit changed both together, under the same headings, and so did the refresh for the review fixes, 3.24.0-beta1's docs commit (the home list's card cache, and the microphone during a pause), 3.25.0-beta1's (which screens use that list), 3.25.0-beta2's (what each AI feature sends, and what is kept and deleted) and 3.25.0-beta3's (when the recording of an incomplete transcript can go). |

**Moved out of D since the triage draft:** "Check 16 KB alignment of every
`.so`". The arm64 ELF result stands (every library in the 818d523 APK has
LOAD `p_align` 0x4000), but it covers neither the x86_64 libraries the ABI
splits and the AAB ship nor the zip alignment of the uncompressed
libraries in APKs generated from the AAB. It is now part of B1.
