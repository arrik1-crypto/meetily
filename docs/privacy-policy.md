# Recap — Privacy Policy

_Effective date: [effective date — set before publishing, and match
`privacy_policy_effective_date` in the app]_

<!-- This page and the in-app policy (privacy_policy_body in
     android/app/src/main/res/values/strings.xml) must say the same thing.
     Change both together. The app's copy may have at most 32,767 bytes
     (31,760 at 3.25.0-beta3): Android's build tool puts the words
     STRING_TOO_LARGE in place of a longer one, and the build still
     succeeds. -->

Recap records, transcribes and summarises meetings on your phone. This
policy explains what the app stores, what can leave your phone and when, and
how to delete it.

## In short

- No account, no ads, and no analytics or tracking of Recap's own. The
  developer runs no servers, and the app itself sends the developer nothing.
- Your meetings stay on your phone unless you send them somewhere: by sharing
  or exporting, by switching to Android's speech service, or by connecting an
  AI endpoint.
- Unless you connect an AI endpoint, Recap itself uses the network for two
  things only, without your meeting content: model downloads you ask for,
  and diagnostics that Google's ML Kit (which reads text in photos) sends to
  Google.

## What is stored on your phone

All of this is kept in Recap's private storage, which other apps cannot read:

- Meetings: title, date, transcript with timings and speaker names, the
  language it was spoken in (when known), where an unfinished transcription
  stopped, your notes (and, once Enhance has rewritten them, your own
  version too), summaries (one for each summary style you use), action items
  and reminders, highlights, topics, tags, attendee names, and the questions
  you asked about the meeting with their answers, or the reason there was
  none.
- Meetings you delete, kept in Recently deleted with their audio, photos
  and files for 30 days (longer if the phone's clock was once set ahead)
  unless you erase them sooner (see Deleting your data).
- Meeting audio, when kept. On-device transcription keeps it by default. If
  you turn off Keep meeting audio, a recording made to be transcribed after
  the meeting is kept only until its transcript is made, unless you turn the
  setting on again before then; if Recap is closed before it can remove the
  recording, it does so the next time it starts or runs its daily job. Some
  recordings stay even so, and are in backups, until you delete them: one in
  which no words were recognised, unless a later transcription finds some;
  one whose transcript is incomplete, unless you continue it to its end, or
  accept an accuracy check of it and choose to delete the recording when
  Recap asks; every recording you import; and every recording made while
  Keep meeting audio was on. Automatic clean-up, if you turn it on, can
  remove them too (see Deleting your data).
- Files you import: a recording, the sound of a video (only the sound is
  kept when it can be taken out on the phone; otherwise the whole file),
  or a WebVTT or SRT transcript of up to 4 MB, which becomes a meeting
  without audio.
- A clear-voice copy of a meeting's audio, if you make one: the audio with
  background noise removed on the phone. Nothing is sent anywhere.
- Photos you attach, the text read from them, and files you attach.
- Voice profiles you save: a voiceprint (numbers describing how a person
  sounds, used to recognise them in later meetings) and up to a minute of
  that person's speech, kept so that the voiceprint can be made again for
  another speaker model. Both are in backups. A voice saved while recording
  has only the voiceprint; speech is added if you save the voice again from
  a meeting's recording. Ask people before saving their voice.
- Details from your calendar saved with a meeting: the event title, attendee
  names and, for an earlier event you link it to, its name, its time and the
  calendar's number for it. While Suggest recording at meeting start is on,
  Recap also keeps the titles and start times of up to eight events of the
  next 24 hours; turning it off removes them.
- Results that wait for your review: the new transcript of an accuracy
  check, until you use or discard it, and speaker names an AI model
  suggested, until you apply or decline them.
- The last audio clips you shared, up to four and at most five minutes each.
  A clip is deleted when newer ones replace it, when the recording it came
  from is removed, or when the meeting is erased.
- A list of work that waits or was interrupted, such as an import or a
  summary, with the names of the files you picked for import.
- Downloaded transcription and AI models, and the optional word re-timing
  model.
- Settings, including, if you enter them, your name, the words under Custom
  vocabulary, your own summary templates, an AI endpoint address and an API
  key; also the address that the key and your agreement to send meetings
  automatically belong to. For a plain http AI address on your network, also
  a fingerprint of each network you confirmed for it (up to eight) and of
  the last network a request to it was refused on. This is a code worked out
  from the network's address ranges and gateways, IPv4 or IPv6, and its
  connection type (for a VPN, from the phone's own address on it). It does
  not contain the addresses themselves. For your own https AI server, the
  certificate you approved for it (public information the server shows to
  anyone who connects). The summary style remembered for a recurring meeting
  is stored against a fingerprint of its title, not the title itself.
- Reminder records: which reminders are set, with their times, and which
  were already shown, kept against a fingerprint of the task, not its text;
  for which calendar events a recording was already suggested, by the
  calendar's number for the event and its start time; and, while a backup is
  being restored, a list of the restored meetings that have reminders (each
  meeting's id and a time, no task). That list is folded into the records
  and deleted when the restore ends, or at the next start if Recap was
  closed during it. The alarms Recap sets with Android for reminders also
  carry a fingerprint of the task, not its text.
- Reports of the last three crashes or unexpected closes, with Android's
  record of a native crash where there was one. Each is deleted the first
  time Recap starts after 30 days by the phone's clock (up to about 60 days
  if the clock was set ahead when it was saved).
- A list of your meetings, so that the home screen, the Storage screen, the
  weekly digest and the pre-meeting brief open quickly: for each meeting its
  title (at most 300 characters of it), date, star, tags (at most 100), the
  name of its audio file, where an unfinished transcription stopped, how
  many lines and speakers it has and whether it has notes and a summary,
  with the name, size and time of the meeting's file, to tell when it
  changed. It holds no transcript, notes or summary. It is kept in Recap's
  private cache storage, is never backed up or shared, and is made again
  from your meetings whenever needed (after every app update, for example).
  A meeting's entry is removed when the meeting is erased from Recently
  deleted, when a recording is discarded, or when an import that failed
  removes its meeting, and otherwise the next time one of those screens
  opens (after a meeting is moved to Recently deleted, or if the list was
  being read at that moment). Restoring a backup deletes the whole list
  first, and so does Recap when it cannot write the list again, for example
  because the phone is full. Android may clear it at any time, and clearing
  Recap's cache in Android's settings, or uninstalling Recap, removes it.

## Backups

Recap opts out of Android's cloud backup and device-to-device transfer, so
Android does not copy any of this off the phone. The in-app backup (Settings
→ Data) writes a file to a place you choose. It contains meetings, audio,
photos, attached files, and voice profiles with the speech kept of them, can
be encrypted with a passphrase (AES-256; a new encrypted backup needs one of
at least 10 characters), and never includes settings or API keys.
Clear-voice copies are not included; they can be made again from the
recording. Nor are files that wait to be imported, results that wait for
your review, clips you shared, and meetings in Recently deleted with their
files.

Restoring a backup that is not encrypted always asks first, because Recap
cannot tell who made such a file or whether it was changed. A restore writes
recordings, photos and attached files only for the meetings it restores. For
a meeting on the phone that you keep as it is, it only brings back files of
that meeting that are missing from the phone. A file that belongs to a
meeting on the phone is replaced only if you choose to replace that meeting
with the backup's copy. Recordings, photos and attached files that belong to
none of these meetings are left out. Voice profiles in the backup are added,
with the speech kept of them, unless a voice of that name is already saved
on the phone.

## Transcription

By default Recap transcribes on the phone with a model you download once
(Whisper, Parakeet or Nemotron). Until a model is downloaded, meetings are
recorded as audio only and can be transcribed later. Neither the audio nor the
words leave the phone. Speaker detection and voice profiles also work entirely
on the phone. Imported recordings and videos are transcribed the same way;
the sound of a video is taken out on the phone, and an imported WebVTT or SRT
transcript is read on the phone. A transcription that stops part-way can be
continued later from where it stopped, also on the phone. Clear voice, which
removes background noise from a recording, uses a small model built into the
app and runs on the phone too. After you edit a transcript, Re-time words can
measure the timings of the edited words against the recording again (English
only), with an optional model you download once; it runs on the phone, and
nothing is sent.

If you turn off on-device transcription in Settings, Recap uses Android's
speech service instead. On most phones that service is Google's, and Android
documents that it is likely to send audio to remote servers; the speech
provider's own privacy policy then applies. With "Prefer on-device
transcription" on, a phone running Android 12 or later on which Recap finds
an offline speech model uses that instead. On other phones, including every
phone on Android 8 to 11, where Recap cannot check, Recap asks the speech
service to work offline, but the service may not do so and may still send
audio to its servers; the text under that switch says which of the two Recap
will do. With Android's speech service, Recap keeps no recording of the
meeting.

## Reading text in photos

Text in photos you attach, such as a whiteboard, is read on the phone with
Google's ML Kit text recognition, so you can search it and use it in
summaries. The photos and their text are not sent anywhere for this. ML Kit
does send Google diagnostic and usage-analytics information: details of the
device, the app and the network connection (such as phone model, Android
version, app version and connection type), identifiers of this installation
of the app, and how the text recognition runs (such as the time it takes,
the size of a photo, and errors). ML Kit starts with the app, so this can
happen even if you never attach a photo. Google describes it in its
[ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure).

## AI summaries and questions

Summaries, answers, enhanced notes, titles and digests are made on the phone
unless you set up an AI endpoint: by default with a built-in summariser, or
with an AI model you download, which never uses the network.

If you turn on an AI endpoint, each AI feature sends the text it works on to
the address you entered, with your API key, the name of the model and
Recap's own instructions:

- Summary, with its action items: the transcript with speaker names, your
  notes, the text read from the meeting's photos, the lines you highlighted,
  attendee names and the instructions of the summary style; in the Note to
  Self style also your name, if you entered it.
- Title: the transcript with speaker names and your notes.
- Enhanced notes: your notes and the transcript with speaker names.
- Topics: the transcript with speaker names.
- Suggest speakers: the transcript with speaker names, and attendee names.
- Catch me up, while recording: the latest part of the live transcript, with
  speaker names where there are any.
- A question about a meeting: the question, your last three answered
  questions about that meeting with their answers, and the meeting's
  summary, transcript with speaker names, notes and attendee names.
- Ask your library: the question and, for up to four meetings that match it,
  the title, date, matching lines, summary and transcript with speaker
  names.
- Pre-meeting brief: the name of the meeting series and, for up to four
  earlier meetings of it, the title, date, summary, open action items with
  their owners and transcript with speaker names.
- Weekly digest: for every meeting of the last seven days, the title, date,
  attendee names, tags, summary (or the start of the transcript when there
  is none), open action items with their owners and highlighted lines.

Long texts are cut to a fixed length before they are sent, except that
Topics and Suggest speakers send the whole transcript, in parts. A summary
or an answer is sent this way also when it was made on the phone. Like any
website, the server also sees your IP address and the technical details
Android sends with a web request, such as the Android version and phone
model.

This happens when you use one of these features. It happens without a tap
only if you agreed to send meetings automatically: after every meeting with
Summarise after the meeting on, and, with Name meetings from the transcript
on, when you open a meeting that still has its date-and-time name. The
weekly digest is sent only when you tap Write with AI. If you turn the
endpoint off, change its address or turn on Local-only AI while such work is
under way, Recap sends nothing more for it.

Local-only AI is on by default: Recap then sends only to an address on this
phone or in a private network range (for example Ollama on your computer).
This checks the address, not who answers there. Plain http is never used for
an address outside those ranges. If you turn Local-only AI off and use a
cloud provider such as Groq or OpenRouter, that provider receives the data and
its own terms and privacy policy apply.

Plain http is not encrypted, and Recap cannot check who answers at a plain
http address. Before Recap sends anything to one, you confirm it when you
save it in Settings, after a notice that says what Recap cannot guarantee:
at an address on this phone, another app can answer while your own server is
not running; at an address on your network, a different device can answer
when the phone is on another network. Recap sends to an address on your
network only while the phone is on a network you confirmed for it, and sends
nothing on any other network. If Recap could not tell which network the
phone was on when you confirmed, it also sends at other times when it cannot
tell. It tells networks apart by their address ranges, gateways and
connection type, for IPv4 and IPv6 (see Permissions). That guards against
sending on the wrong network by mistake, but many home routers use the same
addresses out of the box, and a network set up to copy yours looks the same.
Only https can show who answers.

For a server you run yourself, entered by its IP address on your network or
as localhost, with a certificate of its own, save the address as https. If
Android does not trust that certificate, Recap shows its fingerprint for you
to compare and approve, and from then on sends to that address only when the
server presents that same certificate. To check the certificate, Save
connects to the server without sending a request, meeting text or your key.
Changing the address's scheme, host or port forgets its confirmation, its
networks and its approved certificate.

Your API key is sent only to the address (scheme, host and port) it was
entered or approved for: when you change the address, Save asks before the
key goes to the new one. One agreement to send meetings automatically covers
automatic summaries and automatic names. It applies to one address too: Save
asks again when the address changes, or when you come back to the endpoint
from the on-device engine.

When a request fails, what Recap keeps of it (above an on-device summary
made instead, as a saved answer, or in a notification) is a fixed sentence
that can name the server's host, never its full address, the server's reply
or your key.

## Model downloads

Models are downloaded only when you ask, over https, from Hugging Face
(huggingface.co and its download servers) or GitHub (github.com and its
download servers). Like any website, they see your IP address, which file is
requested and the technical details Android sends with a web request, such
as the Android version and phone model. Their own privacy policies apply.
Nothing about your meetings is sent. The optional word re-timing model comes
from the sherpa-onnx project's releases on GitHub, like some of the other
models. An interrupted download goes on later only while the server still
offers the same file; otherwise it starts again. Recap checks what arrives:
a download that grows larger than its model should be is stopped and
deleted, and a downloaded on-device AI model whose file says it is a
different kind of model from the one chosen is deleted.

## Crash and bug reports

If Recap crashes, or Android closes it because it stopped responding, ran
short of memory or used too many resources, a report is saved on the phone:
the time, the app version, Android version, phone model and processor type,
and the technical error, which can include fragments of what the app was
working on. When Android recorded the close (Android 11 and later), the
report also notes which kind of on-device work and which model were running,
how much memory Recap was using and how much memory the phone has; for a
native crash (Android 12 and later), Android's full crash record is kept
with it on the phone, and only a summary of the error and where it happened
goes into the report. Recap never sends it, and deletes it the first time it
starts after 30 days (up to about 60 days if the phone's clock was set ahead
when the report was saved). On the next launch you can share it through your
own share sheet, to whoever you choose, or decline.

Settings → Report a bug opens a bug report in your own share sheet with the
app and Android versions, the phone model and processor type, and the time;
when a crash report is stored, it first asks whether to attach it, and shows
the date it was saved.

Separately, if your phone shares usage and diagnostics with Google, Android
may report crashes and freezes of any app, Recap included, to Google Play.
Google Play then shows statistics and error reports to the developer, with
the technical error, the time, the phone model, and the app and Android
versions. Whether your phone shares this is a setting of the phone, not of
Recap.

Report AI output, offered with summaries, answers and other generated text,
opens a draft email to the developer in your own email app. It holds the
reason you pick, your comment, where the text was shown, the app and Android
versions, and the model and summary style used; the generated text itself is
added only if you tick the box. Nothing is sent unless you send that email.
If no email app can open it, the report is copied to the clipboard instead,
and Recap keeps no copy of it. In all these reports the app version of a
published build is followed by a short code for the build, the same for
everyone who has that build.

## Sharing and export

When you share or export a meeting, audio, a clip, action items, a digest or a
backup, it goes where you choose and is then outside Recap's control. Recap
never shares your content on its own. A meeting too long to share as text is
shared as a text file, which Recap keeps in its private storage only until
your next share, until you erase the meeting or remove a passage from it, or
until Recap starts again more than an hour later.

Exports of every kind (Markdown, PDF, Word, subtitles, action items as a
calendar file, several meetings as a zip file, and your whole library as
Markdown files in a folder) are written only to a file or folder you pick in
Android's picker, and Recap sends them nowhere. If you pick a location
backed by a cloud service, that provider's own terms apply. For a library
export, Recap keeps access to the folder you picked only while the export
runs; if Android stops Recap during an export, Recap gives the access back
the next time it starts.

## No analytics, ads or accounts

Recap has no sign-in, shows no ads, and contains no analytics or tracking of
its own. Apart from the ML Kit diagnostics described above, it sends nothing
unless you ask for it or turn it on. The developer does not sell your data,
and sees only the reports and messages you choose to send and what Google
Play shows the developer of any app, such as crash reports (see Crash and
bug reports).

## Permissions

- **Microphone:** to record meetings (with a notification showing while a
  recording runs) and voice profiles (a 15-second capture on screen in
  Settings, which keeps the screen on while it runs and stops and saves
  nothing if that screen is left or reloaded), only when you start one.
  Pausing a recording turns the microphone off until you resume it.
- **Screen capture:** only if you choose to record audio from other apps, such
  as a webinar. Android asks each time, and only the audio is captured, never
  the screen.
- **Calendar (optional):** read-only, as described below.
- **Fingerprint or face:** for the app lock, if you turn it on (see
  Security). Android does the check, and Recap learns only whether it
  passed.
- **Notifications:** recording, transcription, summary, clear-voice, passage
  removal, word re-timing and download progress, notices of waiting work,
  playback controls, reminders, meeting nudges, and storage clean-up notices
  if you turn automatic clean-up on. On Android 16 a recording, and work you
  start such as an import, can show as a Live Update in the status bar and
  at the top of the lock screen; you can turn Live Updates off for Recap in
  Android's Settings. What a notification shows on the lock screen depends
  on your phone's setting. When your lock screen hides notification
  contents, recording, transcription, import and summary notifications,
  reminders and meeting nudges show a neutral version there, such as
  "Reminder from a meeting", with no meeting title, file name or task; a
  paused recording shows "Recording paused". When it shows contents, and
  once the phone is unlocked, they show in full. Notification buttons that
  pause or end work (Pause and Finish on a recording, Cancel or Stop on an
  import, a download or other work) need the phone unlocked when you tap
  them on its lock screen; Mark moment, and Pause and Stop in the playback
  controls, do not. The playback controls (on the lock screen, in the
  notification shade, and on connected headsets, cars and watches) show
  "Meeting audio" and "Recap", never the meeting's title.
- **Internet:** model downloads, your AI endpoint if you set one up, and ML Kit
  diagnostics.
- **Network state:** Recap uses it to warn before the first-time setup
  downloads models over mobile data and, when your AI endpoint is a plain
  http address on your network, to recognise the network the phone is on by
  its address ranges, gateways and connection type, for IPv4 and IPv6. It
  keeps a fingerprint of each network you confirm for that address, and of
  the last one a request to it was refused on (see What is stored on your
  phone), not the network's name or addresses, needs no location permission,
  and sends nothing about the network anywhere. Google's ML Kit also uses it,
  and its diagnostics include the type of connection (see Reading text in
  photos).
- **Running in the background, starting after a restart, exact alarms and
  keeping the phone awake:** so recordings, transcriptions, clear-voice
  copies, passage removals, word re-timing and downloads finish with the
  screen off, a meeting you play keeps playing when you leave the app or
  lock the phone, reminders arrive on time, and a once-a-day job erases meetings
  whose 30 days in Recently deleted are up and runs automatic clean-up if
  you turn it on.

Photos come from your camera app or the system picker; Recap has no camera
or photo-library permission. Files you import come from the share sheet,
"Open with" or the system picker, which give Recap access to those files
only; Recap has no storage permission. Files another app shares with Recap,
or opens with it, are added only after you tap Add, and with the app lock
on, only once Recap is unlocked. Files you pick in Recap for an import wait
for the unlock too, if Recap locked while you were choosing them.

## Calendar

If you allow calendar access, Recap reads event titles, times and attendees
on the phone to name meetings, suggest recording when one starts, and link
follow-on meetings. Calendar check, in Settings, also shows the names of the
phone's calendars and how many events each has in the next seven days; Recap
keeps none of that. Attendee email addresses are only used to make up a name
when an attendee has none, and are not saved; a meeting made with an earlier
version of Recap may still have one as an attendee's name. Recap never
changes your calendar and never sends calendar data anywhere, except as part
of a meeting you share, export, back up or send to an AI endpoint.

## Deleting your data

Deleting a meeting moves it, with its transcript, audio, clear-voice copy,
photos and attached files, to Recently deleted (Settings → Data), where you
can restore it for 30 days. Until then it stays on this phone, left out of
your library, search, exports and backups, and nothing is sent anywhere.
After 30 days, or at once if you choose Delete permanently or Empty there,
the meeting and its files are erased from the phone, with results that
waited for your review and clips you shared from it; a file that another
meeting on the phone also names is kept until that meeting is erased too.
The 30 days are counted by the phone's clock and never start before the
latest date Recap has seen on it, so if the clock was once set ahead, a
meeting deleted after it was put right is kept until 30 days after that
date. Deleting a meeting also cancels its reminders and removes any of its
reminder notifications that are showing, which are not shown again if you
restore it; Android's own notification history, if you turned it on, is kept
by Android.

Discard, on the recording screen, erases the recording at once, with its
transcript and notes and any photos and files you attached to it while it
ran; it does not go to Recently deleted. You can also remove only a
meeting's audio and keep its transcript, from the meeting's menu or from
Settings → Data → Storage and clean-up. That Storage screen also deletes
downloaded models you no longer use, and can turn on automatic clean-up:
once a day, on the phone, it removes the audio of meetings, or moves the
meetings themselves to Recently deleted, once they are older than a number
of days you choose. Automatic clean-up is off unless you turn it on, and
never touches starred meetings, meetings changed in the last week, meetings
with a reminder still to come, or meetings with work in progress. When it
removes only audio, it also leaves recordings in which no words were
recognised or whose transcript is incomplete. Erasing a meeting or removing
its audio also deletes its clear-voice copy, and the copy can be deleted on
its own from the player.

Remove passage, in a transcript line's menu, deletes the words of the
stretch you choose and, on the phone, replaces the recording with a copy in
which that stretch is silent; the earlier recording, clips cut from it and
its clear-voice copy are deleted. Summaries, the title, notes, action items,
answers and chapter titles made before are not rewritten, so they may still
mention that stretch until you generate them again, edit or delete them.

Recordings, photos and attached files left behind by work that was cut
short, for example when Android closed Recap during an import, are deleted
automatically. A copy that was not finished goes the next time Recap starts.
A recording copied in whole for an import that was cut off before it became
a meeting goes the next time Recap's home screen shows while no import or
summary is running. The rest go a few at a time, when Recap starts or runs
its daily job, once they are a day old and no meeting, deleted meeting or
waiting work refers to them. While a meeting's file, the list of waiting
work or the note of a passage being removed cannot be read, they stay,
because Recap cannot tell what they still belong to. Until they go, a backup
can include them. Files copied in for imports that wait in the queue are not
leftovers: they stay until the import has run or is cancelled or, if Recap
lost track of one, until you uninstall the app.

Saved voices are deleted, with the speech kept of them, under Settings →
Voice profiles; if Recap cannot delete all of it, it says so and offers to
try again. Downloaded models can also be deleted from their lists in
Settings. To remove everything, uninstall the app: Android's Manage space
button for Recap opens Recap's Storage screen rather than clearing all of
its data. Copies you exported or shared, and anything sent to a speech
service or AI endpoint, are outside Recap and have to be deleted there.

## Security

You can require your fingerprint, face or screen lock to open Recap, and
hide meeting content from screenshots and the recent-apps view. The short
messages that appear for a moment at the bottom of the screen are not
hidden. With the app lock on, the lock is checked whenever a Recap screen
comes back to the front, not only when one opens. While it holds, the
playback controls outside the app can pause and stop a meeting, and seek or
skip while it is playing, but cannot start it, and files shared from another
app wait until you unlock. A file you open from a meeting is shown by
another app's viewer; with the app lock on, Android closes that viewer as
soon as you leave it, but its picture in the recent-apps view may still show
the last page, since hiding content covers Recap's own screens only. Turning
the app lock or screenshot hiding off asks for your fingerprint, face or
screen lock first. Notification buttons that pause or end work need the
phone unlocked when tapped on its lock screen (see Permissions).

From Android 10, other apps cannot capture the audio Recap plays, for
example with a screen recorder that records sound; Android's own features
such as Live Caption still work. On Android 13 and later, text you copy with
the selection toolbar's Copy from a meeting's summary, an Ask your library
answer, the weekly digest or the pre-meeting brief, and a Report AI output
report that Recap copies because no email app could open it, is marked as
sensitive, so the clipboard preview hides it; other text you copy, and text
copied with a keyboard shortcut, is not marked.

Every AI endpoint is checked against your Local-only AI setting before
anything is sent, a plain http address is used only once you have confirmed
it (see AI summaries and questions), and model files are only accepted over
https.

## Children

Recap is not directed at children under 13. Apart from the ML Kit
diagnostics described under Reading text in photos, which include
per-installation identifiers and go to Google, Recap collects no personal
information from anyone: what you create stays on the phone unless you send it
somewhere.

## Recording other people

Recording people can require their consent depending on where you are. You
are responsible for recording lawfully.

## Changes

If this policy changes, the new version comes with an app update and is
published at the same web address with a new effective date.

## Contact

Questions or requests about privacy: [support email — the address on Recap's
Google Play listing, also `support_email` in the app]
