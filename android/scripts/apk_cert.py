"""Read the signing certificate out of an APK's signing block.

Prints the leaf certificate's SHA-256 in the same colon-separated form
keytool uses, so an APK can be matched directly against the keystore that
was supposed to sign it, plus which signature schemes are present.

It only reads the certificate. It does not verify the signature, so the
right fingerprint here does not show that an APK is genuine or unchanged:
`apksigner verify --print-certs <apk>` (Android build-tools) does, and is
the check for an APK that came from anywhere but your own build.

A file that two readers could understand differently is not guessed at. It
is REFUSED, with the reason.

    python3 android/scripts/apk_cert.py app.apk ...
    python3 android/scripts/apk_cert.py --self-test

Exit status: 0 when every file has one signing certificate, 1 when one of
them is unsigned or refused, 2 on a usage error (no file given, or one that
cannot be read).
"""
import hashlib
import struct
import sys

NOTE = ("note: this reads the certificate and does not verify the signature; "
        "apksigner verify --print-certs does")

EOCD = b'PK\x05\x06'
ZIP64_LOCATOR = b'PK\x06\x07'
MAGIC = b'APK Sig Block 42'
V2, V3, V31 = 0x7109871a, 0xf05368c0, 0x1b93ad61
V32 = 0x70e1c89f  # Android 17's, which has two signers
SCHEMES = {V2: 'v2', V3: 'v3', V31: 'v3.1', 0x7109871b: 'v4'}


class Refused(Exception):
    """The file is damaged, or can be read in more than one way."""


def _end_record(data):
    """
    Where the zip's end record starts. It has to end the file, and nothing
    else within reach of a zip comment (64 KB) may look like it does.
    """
    last = at = data.rfind(EOCD)
    if last < 0:
        raise ValueError("no EOCD")
    reach = max(0, len(data) - 22 - 0xffff)
    whole = []
    while at >= reach:
        if at + 22 <= len(data) and at + 22 + struct.unpack_from('<H', data, at + 20)[0] == len(data):
            whole.append(at)
        at = data.rfind(EOCD, reach, at)
    if last not in whole:
        raise Refused("the zip does not end where the file does")
    if len(whole) > 1:
        raise Refused("more than one end record")
    return last


def _pairs(data):
    """{id: value} of the APK signing block, and the zip's directory, which follows it."""
    eocd = _end_record(data)
    cd_size, cd_off = struct.unpack_from('<II', data, eocd + 12)
    if data[eocd - 20:eocd - 16] == ZIP64_LOCATOR:
        raise Refused("a zip64 file")
    if cd_off + cd_size != eocd:
        raise Refused("the zip's directory is not where the end record says")
    if cd_off < 32 or data[cd_off - 16:cd_off] != MAGIC:
        raise ValueError("no APK signing block")
    size_end = struct.unpack_from('<Q', data, cd_off - 24)[0]
    start = cd_off - size_end - 8
    if size_end < 24 or start < 0 or struct.unpack_from('<Q', data, start)[0] != size_end:
        raise Refused("the signing block's two sizes differ")
    pos, end = start + 8, cd_off - 24
    out = {}
    while pos < end:
        pair_len = struct.unpack_from('<Q', data, pos)[0]
        if not 4 <= pair_len <= end - pos - 8:
            raise Refused("a length runs outside the signing block")
        pid = struct.unpack_from('<I', data, pos + 8)[0]
        if pid in out:
            raise Refused(f"two blocks with the id {pid:#010x}")
        out[pid] = data[pos + 12: pos + 8 + pair_len]
        pos += 8 + pair_len
    return out, data[cd_off:eocd]


def _part(data, pos):
    """The length-prefixed part of [data] at [pos], and where it ends."""
    start = pos + 4
    size = struct.unpack_from('<I', data, pos)[0] if start <= len(data) else None
    if size is None or size > len(data) - start:
        raise Refused("a length runs outside its signer block")
    return data[start:start + size], start + size


def _parts(data):
    """The length-prefixed parts [data] consists of."""
    parts, pos = [], 0
    while pos < len(data):
        part, pos = _part(data, pos)
        parts.append(part)
    return parts


def _leaf_cert(block, sdks):
    """
    The certificate of the one signer in [block]. [sdks] is the size of the
    range of Android versions that v3 adds after the signed data, and in it
    after the certificates: 8 bytes, 0 for v2.
    """
    signers = [signer for part in _parts(block) for signer in _parts(part)]
    if len(signers) != 1:
        raise Refused(f"{len(signers)} signers, not one")
    signed, pos = _part(signers[0], 0)
    _, pos = _part(signers[0], pos + sdks)  # signatures
    _part(signers[0], pos)  # public key
    _, pos = _part(signed, 0)  # digests
    certs, pos = _part(signed, pos)
    _part(signed, pos + sdks)  # attributes
    certs = _parts(certs)
    if not certs or not certs[0]:
        raise Refused("a signer without a certificate")
    return certs[0]


def _fingerprint(cert):
    digest = hashlib.sha256(cert).hexdigest().upper()
    return ':'.join(digest[i:i + 2] for i in range(0, len(digest), 2))


def describe(data):
    """The line to print for the APK [data], and whether it has one signing certificate."""
    try:
        pairs, directory = _pairs(data)
        certs = {SCHEMES[pid]: _leaf_cert(pairs[pid], sdks)
                 for pid, sdks in ((V2, 0), (V3, 8), (V31, 8)) if pid in pairs}
        if 'v2' not in certs and 'v3' not in certs:
            raise ValueError("no v2/v3 signer")
        if V32 in pairs:
            raise Refused("a v3.2 signature, which this does not read")
        # Android 8 does not know v3 and goes by the jar signature instead.
        if 'v2' not in certs and b'META-INF/MANIFEST.MF' in directory:
            raise Refused("no v2 signature, but a jar signature, which this does not read")
        if len(set(certs.values())) > 1:
            raise Refused(f"the certificates of {' and '.join(certs)} differ")
    except Refused as e:
        return f"REFUSED ({e})", False
    except ValueError as e:
        return f"UNSIGNED ({e})", False
    present = [name for pid, name in sorted(SCHEMES.items(), key=lambda kv: kv[1])
               if pid in pairs]
    return f"{_fingerprint(next(iter(certs.values())))}  [{'+'.join(present)}]", True


# ---------------------------------------------------------------------------
# Self-test: small made-up files. What they hold is bytes from 0x80 up, so
# every byte below that in a v2 signing block is part of a length, size or id.


def _sized(*parts):
    """Each of [parts] after its length."""
    return b''.join(struct.pack('<I', len(part)) + part for part in parts)


def _signed(pid, *certs, issuers=()):
    """
    A v2, v3 or v3.1 block, by its id, with one signer for each of [certs],
    and [issuers] after its certificate, as in a chain.
    """
    sdks = b'' if pid == V2 else struct.pack('<II', 28, 0x7fffffff)
    signers = []
    for cert in certs:
        signed = _sized(b'\xd1' * 9, _sized(cert, *issuers)) + sdks + _sized(b'')
        signers.append(_sized(signed) + sdks + _sized(b'\xd2' * 9, b'\xd3' * 9))
    return pid, _sized(_sized(*signers))


def _end(cd_size, cd_off, comment=b''):
    return EOCD + struct.pack('<HHHHIIH', 0, 0, 1, 1, cd_size, cd_off, len(comment)) + comment


def _apk(*pairs, directory=b'\xf1' * 46, comment=b''):
    """What a zip has around a signing block that holds [pairs] of id and value."""
    body = b''.join(struct.pack('<QI', 4 + len(value), pid) + value for pid, value in pairs)
    size = struct.pack('<Q', 24 + len(body))
    head = b'\xf0' * 40 + size + body + size + MAGIC
    return head + directory + _end(len(directory), len(head), comment)


def self_test():
    a, b = b'\xaa' * 30, b'\xbb' * 31
    # The SHA-256 of a, written out: from sha256sum, not from this script.
    sha_a = ("2A:A1:FD:59:CB:BB:CE:BB:09:9B:84:A2:F9:91:1E:4C:"
             "B4:AE:17:93:72:51:9E:CB:04:31:19:89:CC:D1:93:65")
    v2, v3, v31 = _signed(V2, a), _signed(V3, a), _signed(V31, a)
    other = (0xf4f4f4f4, b'\xf2' * 5)  # a block of another kind, as builds and stores add
    jar = b'\xf1' * 46 + b'META-INF/MANIFEST.MF'
    good = _apk(v2)
    second_end = _end(46 + 22, len(good) - 68)  # its directory takes in the first end record
    cases = [
        ("one v2 signer", good, "[v2]"),
        ("a block of another kind beside it", _apk(v2, other), "[v2]"),
        ("a certificate with its issuer's", _apk(_signed(V2, a, issuers=[b])), "[v2]"),
        ("v3 alone", _apk(v3), "[v3]"),
        ("three schemes, one certificate", _apk(v2, v3, v31), "[v2+v3+v3.1]"),
        ("a zip comment", _apk(v2, comment=b'hello'), "[v2]"),
        ("an id twice", _apk(v2, _signed(V2, b)), "REFUSED"),
        ("an id twice, the other way round", _apk(_signed(V2, b), v2), "REFUSED"),
        ("an id twice, not side by side", _apk(v2, other, v2), "REFUSED"),
        ("another kind's id twice", _apk(v2, other, other), "REFUSED"),
        ("two signers", _apk(_signed(V2, a, b)), "REFUSED"),
        ("two v3 signers", _apk(v2, _signed(V3, a, a)), "REFUSED"),
        ("two lists of signers", _apk((V2, v2[1] + v2[1])), "REFUSED"),
        ("no signer", _apk(_signed(V2)), "REFUSED"),
        ("no certificate", _apk(_signed(V2, b'')), "REFUSED"),
        ("v2 and v3 differ", _apk(v2, _signed(V3, b)), "REFUSED"),
        ("v3 and v3.1 differ", _apk(v2, v3, _signed(V31, b)), "REFUSED"),
        ("v3.2 beside v2", _apk(v2, _signed(V32, a, a)), "REFUSED"),
        ("a jar signature beside v3", _apk(v3, directory=jar), "REFUSED"),
        ("a jar signature beside v2 and v3", _apk(v2, v3, directory=jar), "[v2+v3]"),
        ("two end records", _apk(v2, comment=second_end), "REFUSED"),
        ("an end record that is not the end", _apk(v2, comment=second_end + b'\0'), "REFUSED"),
        ("data after the end", good + b'\0', "REFUSED"),
        ("a gap before the end record", good[:-22] + b'\0' + good[-22:], "REFUSED"),
        ("a zip64 file", _apk(v2, directory=b'\xf1' * 46 + ZIP64_LOCATOR + bytes(16)), "REFUSED"),
        ("v3.1 alone", _apk(v31), "UNSIGNED"),
        ("only another kind", _apk(other), "UNSIGNED"),
        ("no signing block", b'\xf1' * 46 + _end(46, 0), "UNSIGNED"),
        ("an empty file", b'', "UNSIGNED"),
        ("not a zip", b'\xf0' * 99, "UNSIGNED"),
    ]
    failed = []
    for name, data, want in cases:
        line, one = describe(data)
        if one != want.startswith('[') or not (
                line == f"{sha_a}  {want}" if one else line.startswith(want + " (")):
            failed.append(f"{name}: {line}")
    # A length, size or id that is off, and a file cut off anywhere.
    data = _apk(v2, other)
    for at in range(40, len(data) - 68):
        for new in {data[at] + 1, 0x7f}:
            if data[at] < 0x80 and describe(data[:at] + bytes([new]) + data[at + 1:])[1]:
                failed.append(f"byte {at} changed to {new:#x}")
    failed += [f"cut to {size} bytes" for size in range(len(data)) if describe(data[:size])[1]]
    print("apk_cert self-test: " + ("FAILED\n  " + "\n  ".join(failed) if failed else "OK"))
    return 1 if failed else 0


def main(argv):
    if argv == ['--self-test']:
        return self_test()
    if not argv:
        print("usage: apk_cert.py <apk>... | --self-test", file=sys.stderr)
        return 2
    status = 0
    for path in argv:
        try:
            with open(path, 'rb') as f:
                line, one = describe(f.read())
        except OSError as e:
            print(f"error: {e}", file=sys.stderr)
            status = 2
            continue
        name = path.split('/')[-1]
        print(f"{name if name.isprintable() else ascii(name)}\n  {line}")
        if not one and status == 0:
            status = 1
    print(NOTE, file=sys.stderr)
    return status


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
