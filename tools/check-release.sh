#!/usr/bin/env bash
# Whether the version tagged $1 may go out: its tag and build number are right, and the API's
# repository keeps what it reads, so no later change to the API breaks it unnoticed.
# $2: another place for the API's files, to try this out.
set -euo pipefail

tag=$1
api=${2:-https://raw.githubusercontent.com/Sap1k/obehy/main/src/obehy/data/api/app-releases}
gradle=app/build.gradle.kts

fail() {
  echo "::error::$1"
  exit 1
}
code() { sed -nE 's/^ *versionCode = ([0-9]+).*/\1/p'; }

name=$(sed -nE 's/^ *versionName = "([^"]+)".*/\1/p' "$gradle")
build=$(code < "$gradle")
[[ $tag == "v$name" ]] || fail "The tag is $tag, but versionName is $name"

highest=0
for other in $(git tag --list 'v*'); do
  [[ $other == "$tag" ]] && continue
  theirs=$(git show "$other:$gradle" | code)
  ((theirs > highest)) && highest=$theirs
done
((build > highest)) || fail "versionCode $build must be higher than $highest, the last released"

kept=$(mktemp)
curl --fail --silent --show-error --location --retry 3 "$api/$build.json" --output "$kept" ||
  fail "The API's repository has no $build.json: run 'obehy api add-app-release' there and push it"
cmp --silent "$kept" core/network/api-contract.json ||
  fail "The API's repository has another $build.json than this version's api-contract.json"

echo "$tag (build $build) may go out"
