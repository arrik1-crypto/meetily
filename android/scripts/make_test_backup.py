#!/usr/bin/env python3
"""Write a Recap backup of made-up meetings, for testing a large library.

Restore it only on a test phone or a test profile (a separate Android user
with nothing of yours in it), never on a phone or profile with real
meetings: a restore adds every meeting in the file to the library, thousands
of them, and the only way back is to delete them again.

    python3 android/scripts/make_test_backup.py --hours 3000 --captions 20 library.zip

--hours N     N one-hour recorded meetings: 360 lines of 25 words, every word
              timed, four speakers, a summary, notes and three action items,
              eight hours apart going back from now. About 220 KB each.
--captions N  N meetings as a caption import at the share limits makes them:
              50,000 lines of about 40 characters, ten speakers, dated within
              the last day. About 6 MB each.
--seed N      The same seed writes the same meetings (dates follow the clock).

The file is a plain zip of "meetings/<id>.json" entries, which is what a
Recap backup holds for its meetings (BackupManager.inspect reads them), not
encrypted. The meetings name no audio, photo or attachment file. Every name,
title and word is made up; nothing comes from a real meeting. Members are
written in the order Meeting.toJson writes them on a phone. Standard library
only; nothing is sent anywhere.

Then copy the file to the test phone and restore it in Recap: Settings,
Restore. The library above (3,000 hours, 20 caption imports) is about
800 MB unpacked.
"""
import argparse
import json
import random
import sys
import time
import uuid
import zipfile

VOCAB = (
    "the we and to of a that is it for on in this with so i you be have are not do just "
    "budget roadmap hiring release customer churn pricing launch feedback design review "
    "quarter target metric dashboard migration database latency outage incident backlog "
    "sprint estimate deadline contract invoice partner onboarding training document draft "
    "decision owner action follow next week monday friday team product engineering sales "
    "marketing support legal finance plan risk issue blocker dependency scope priority"
).split()
SPEAKERS = ["Speaker A", "Speaker B", "Speaker C", "Speaker D"]
CAPTION_SPEAKERS = ["Caption speaker %d" % n for n in range(1, 11)]
SERIES = ["Weekly sync", "Team standup", "One to one", "Client call", "Design review"]
HOUR_MS = 3_600_000


def words(rnd, n):
    return [rnd.choice(VOCAB) for _ in range(n)]


def hour_meeting(i, rnd, now_ms):
    created = now_ms - i * 8 * HOUR_MS
    segments = []
    for s in range(360):
        w = words(rnd, 25)
        seg = {"t": created + s * 10_000, "text": " ".join(w), "speaker": SPEAKERS[(s // 3) % 4]}
        if s % 97 == 0:
            seg["highlighted"] = True
        seg["audioMs"] = s * 10_000
        seg["words"] = [[k * 400, x] for k, x in enumerate(w)]
        segments.append(seg)
    m = {
        "id": str(uuid.UUID(int=rnd.getrandbits(128), version=4)),
        "title": ("Test interview %d" % i) if i % 3 == 0 else "%s %d" % (SERIES[i % len(SERIES)], i % 52),
        "createdAtMs": created,
        "notes": " ".join(words(rnd, 60)),
        "summary": "\n".join("- " + " ".join(words(rnd, 18)) for _ in range(12)),
        "attendees": SPEAKERS[: 2 + i % 3],
        "segments": segments,
        "qa": [],
        "actionItems": [
            {"task": " ".join(words(rnd, 8)), "owner": SPEAKERS[a], "done": a == 0}
            for a in range(3)
        ],
        "photos": [],
    }
    if i % 4 == 0:
        m["tags"] = ["test-library"]
    if i % 20 == 0:
        m["starred"] = True
    m["language"] = "en"
    return m


def caption_meeting(i, rnd, now_ms):
    created = now_ms - i * HOUR_MS // 2
    segments = [
        {"t": created + s * 2000, "text": " ".join(words(rnd, 7)),
         "speaker": CAPTION_SPEAKERS[(s // 2) % 10], "audioMs": s * 2000}
        for s in range(50_000)
    ]
    return {
        "id": str(uuid.UUID(int=rnd.getrandbits(128), version=4)),
        "title": "Test captions %d" % i,
        "createdAtMs": created,
        "notes": "",
        "summary": "",
        "attendees": CAPTION_SPEAKERS,
        "segments": segments,
        "qa": [],
        "actionItems": [],
        "photos": [],
    }


def main():
    parser = argparse.ArgumentParser(
        description=__doc__.split("\n\n", 2)[0] + "\n\n" + __doc__.split("\n\n", 2)[1],
        epilog=__doc__.split("\n\n", 2)[2],
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    parser.add_argument("--hours", type=int, default=1000, help="one-hour meetings (default 1000)")
    parser.add_argument("--captions", type=int, default=0, help="caption-sized meetings (default 0)")
    parser.add_argument("--seed", type=int, default=42, help="random seed (default 42)")
    parser.add_argument("out", help="the zip file to write")
    args = parser.parse_args()
    if args.hours < 0 or args.captions < 0:
        parser.error("--hours and --captions must not be negative")
    rnd = random.Random(args.seed)
    now_ms = int(time.time() * 1000)
    count = 0
    with zipfile.ZipFile(args.out, "w", zipfile.ZIP_DEFLATED) as z:
        for i in range(args.hours):
            m = hour_meeting(i, rnd, now_ms)
            z.writestr("meetings/%s.json" % m["id"], json.dumps(m, ensure_ascii=False, separators=(",", ":")))
            count += 1
        for i in range(args.captions):
            m = caption_meeting(i, rnd, now_ms)
            z.writestr("meetings/%s.json" % m["id"], json.dumps(m, ensure_ascii=False, separators=(",", ":")))
            count += 1
    print("wrote %d meetings to %s; restore it only on a test phone or a test profile" % (count, args.out))
    return 0


if __name__ == "__main__":
    sys.exit(main())
