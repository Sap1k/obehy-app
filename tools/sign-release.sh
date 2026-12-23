#!/usr/bin/env bash
# Signs a release's APK and AAB in place, and checks that they carry the certificate they must.
# $1: the keystore, its password in SIGNING_PASSWORD. $2: the certificate's SHA-256. The rest: the files.
set -euo pipefail

keystore=$1
certificate=$(tr -d ': \r\n' <<< "$2" | tr '[:upper:]' '[:lower:]')
shift 2
alias=obehy
apksigner="$(printf '%s\n' "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)lib/apksigner.jar"

# Android updates an app only to one with the same certificate, so another key must never get out.
[[ $certificate =~ ^[0-9a-f]{64}$ ]] || { echo "::error::No SHA-256 of the certificate to expect"; exit 1; }

for file in "$@"; do
  if [[ $file == *.aab ]]; then
    jarsigner -keystore "$keystore" -storepass:env SIGNING_PASSWORD \
      -sigalg SHA256withRSA -digestalg SHA-256 "$file" "$alias" > /dev/null
    jarsigner -verify "$file" > /dev/null
    signed=$(keytool -J-Duser.language=en -printcert -jarfile "$file" | sed -nE 's/^\s*SHA256: ([0-9A-F:]+).*/\1/p')
  else
    java -jar "$apksigner" sign --ks "$keystore" --ks-key-alias "$alias" --ks-pass env:SIGNING_PASSWORD "$file"
    signed=$(java -jar "$apksigner" verify --print-certs "$file" |
      sed -nE 's/.*certificate SHA-256 digest: ([0-9a-f]+).*/\1/p')
  fi
  signed=$(tr -d ':\r' <<< "$signed" | tr '[:upper:]' '[:lower:]')
  [[ $signed == "$certificate" ]] || { echo "::error::$file is signed with another key: $signed"; exit 1; }
  echo "Signed $file"
done
