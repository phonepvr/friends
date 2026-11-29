#!/usr/bin/env bash
# Runs ./gradlew with the given arguments, and runs it again (up to 3 tries)
# only when it failed downloading a dependency. Maven Central rate-limits
# GitHub's shared runner IPs (HTTP 429) every so often, which used to fail a
# build that would pass a minute later. A real compile or test failure is
# NOT retried: it fails on the first try, as before.
#
# Usage: .github/scripts/gradlew-retry.sh <gradle args...>
set -uo pipefail

attempts=3
wait_seconds=30
log="$(mktemp)"

for attempt in $(seq 1 "$attempts"); do
  ./gradlew "$@" 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  if [ "$status" -eq 0 ]; then
    exit 0
  fi
  # MavenArtifactFetcher: Robolectric's own download of android-all jars,
  # which fails the tests themselves rather than Gradle's resolution.
  if ! grep -q -E "Received status code (429|5[0-9][0-9])|Could not (GET|HEAD|download) |Read timed out|Connection reset|MavenArtifactFetcher" "$log"; then
    exit "$status"
  fi
  if [ "$attempt" -lt "$attempts" ]; then
    echo "::warning::Gradle failed downloading a dependency (try $attempt of $attempts). Retrying in ${wait_seconds}s."
    sleep "$wait_seconds"
    wait_seconds=$(( wait_seconds * 2 ))
  fi
done

echo "::error::Gradle still failed downloading dependencies after $attempts tries."
exit "$status"
