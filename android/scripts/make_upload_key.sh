#!/usr/bin/env bash
# Generates Recap's upload signing key and prints the four values that go into
# GitHub secrets.
#
# Run this on YOUR OWN machine, never on a build runner or in a container: the
# private key it produces is the app's identity, and anyone holding it can
# build an APK that installs over yours as an update.
#
# It writes two files into the output directory (the current directory when
# none is given), readable by you alone: recap-upload.keystore, and
# recap-upload.keystore.base64, a one-line copy of it for the GitHub secret.
# Both hold the private key. The password is printed on the terminal and
# stored nowhere.
#
# It refuses to write inside a git checkout, where either file could be
# committed and published by accident; the .gitignore rules for these names
# are a second line of defence, not the first. Give it a directory outside
# any repository.
#
# Needs a JDK for keytool — Android Studio bundles one, or `brew install
# openjdk` / `apt install default-jdk`.
#
#   bash android/scripts/make_upload_key.sh ~/recap-signing
#
set -euo pipefail
# The keystore and its base64 copy are created readable by their owner only.
umask 077

OUT_DIR="${1:-$PWD}"
if [ ! -d "$OUT_DIR" ]; then
    echo "no such directory: $OUT_DIR" >&2
    echo "Create it first, for example: mkdir -p ~/recap-signing" >&2
    exit 1
fi
OUT_DIR="$(cd "$OUT_DIR" && pwd -P)"

# Never inside a git checkout (this one or any other): look for a .git entry
# in the directory and in every directory above it. Done without git itself,
# so the check cannot be skipped because git is missing or refuses to answer.
dir="$OUT_DIR"
while :; do
    if [ -e "$dir/.git" ]; then
        echo "refusing to write the key inside a git checkout: $OUT_DIR" >&2
        echo "(found $dir/.git). A keystore left in a repository can be committed" >&2
        echo "and published by accident. Give a directory outside any repository:" >&2
        echo "  bash $0 ~/recap-signing" >&2
        exit 1
    fi
    [ "$dir" = "/" ] && break
    dir="$(dirname "$dir")"
done
ALIAS="recap-upload"
KEYSTORE="$OUT_DIR/recap-upload.keystore"

if [ -e "$KEYSTORE" ]; then
    echo "refusing to overwrite an existing key: $KEYSTORE" >&2
    echo "Move it aside first — regenerating changes the app's identity and" >&2
    echo "every installed copy would need uninstalling again." >&2
    exit 1
fi

command -v keytool >/dev/null || {
    echo "keytool not found — install a JDK first." >&2
    exit 1
}

# PKCS12 (keytool's default since JDK 9) does not support a key password that
# differs from the store password, so both are the same value throughout.
if command -v openssl >/dev/null; then
    PASSWORD="$(openssl rand -base64 24 | tr -d '\n/+=' | cut -c1-28)"
else
    PASSWORD="$(head -c 32 /dev/urandom | base64 | tr -d '\n/+=' | cut -c1-28)"
fi

# 10000 days ≈ 27 years. Play requires an upload key valid past 2033-10-22.
keytool -genkeypair \
    -keystore "$KEYSTORE" \
    -storetype PKCS12 \
    -alias "$ALIAS" \
    -keyalg RSA -keysize 4096 -sigalg SHA384withRSA \
    -validity 10000 \
    -dname "CN=Recap Mobile, OU=Recap, O=Recap, C=US" \
    -storepass "$PASSWORD" \
    -keypass "$PASSWORD" >/dev/null 2>&1

# base64 with no line wrapping: GNU coreutils wants -w0, BSD/macOS wraps only
# when asked, so strip newlines either way.
base64 < "$KEYSTORE" | tr -d '\n' > "$KEYSTORE.base64"

FINGERPRINT="$(keytool -list -v -keystore "$KEYSTORE" -storepass "$PASSWORD" 2>/dev/null \
    | awk '/SHA256:/ { print $2; exit }')"

cat <<EOF

Key written to: $KEYSTORE
Base64 written to: $KEYSTORE.base64
Certificate SHA-256: $FINGERPRINT

BACK BOTH UP NOW, somewhere private (a password manager). Losing the key
means sideload updates can never install in place again, and the Play upload
key has to be reset through support.

Add these four to the android-signing environment, which only the job that
signs uses — GitHub → Settings → Environments → android-signing →
Environment secrets → Add secret (if it is not listed yet, create it under
that name with New environment):

  ANDROID_KEYSTORE_BASE64     the whole one-line contents of
                              $KEYSTORE.base64
  ANDROID_KEYSTORE_PASSWORD   $PASSWORD
  ANDROID_KEY_ALIAS           $ALIAS
  ANDROID_KEY_PASSWORD        $PASSWORD

The same four must not also exist as repository secrets (Settings → Secrets
and variables → Actions), where a job that builds the app could be given
them. Delete any that are there.

Put the certificate SHA-256 above into UPLOAD_CERT_SHA256 in
.github/workflows/sign-android.yml and into android/PLAY_RELEASE.md,
section 1, and push both: the job that signs refuses any other certificate.

Then run the Build Android APK workflow twice and confirm both APKs report
the certificate SHA-256 above; that is what proves signing is stable.
EOF
