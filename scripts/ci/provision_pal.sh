#!/usr/bin/env bash
# The SDK is provided by the release environment and never published with the source.
set -euo pipefail
umask 077
: "${PAL_CLIENT_JAR_URL:?Missing PAL_CLIENT_JAR_URL}"
if [[ ! ${PAL_CLIENT_SHA256:-} =~ ^[[:xdigit:]]{64}$ ]]; then
    echo "Expected PAL_CLIENT_SHA256 to contain the SDK SHA-256 digest" >&2
    exit 1
fi
directory=.private/vehicle-runtime-libs
mkdir -p "$directory"
temporary=$(mktemp "$directory/pal.XXXXXXXX")
trap 'rm -f "$temporary"' EXIT
curl --fail --silent --show-error --location --proto '=https' --max-time 120 \
    --retry 2 --output "$temporary" "$PAL_CLIENT_JAR_URL"
printf '%s  %s\n' "$PAL_CLIENT_SHA256" "$temporary" | shasum -a 256 -c -
mv "$temporary" "$directory/pal-client.jar"
