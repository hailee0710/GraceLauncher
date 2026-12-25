#!/usr/bin/env bash
# Run Gradle for this project inside Docker (JDK 21 + Android SDK, see ../Dockerfile).
# Usage: scripts/docker-gradle.sh [gradle tasks...]      default: :app:assembleDebug
# Examples:
#   scripts/docker-gradle.sh :app:testDebugUnitTest --tests '*ClockStyleTest'
#   scripts/docker-gradle.sh :app:connectedDebugAndroidTest   # needs a device; see AGENTS.md
set -euo pipefail

repo=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
image=${GRACE_BUILD_IMAGE:-grace-launcher-build}
gradle_volume=${GRACE_GRADLE_VOLUME:-grace-launcher-gradle}
uid=$(id -u)
gid=$(id -g)

if [ "$#" -eq 0 ]; then set -- :app:assembleDebug; fi

if ! docker image inspect "$image" >/dev/null 2>&1; then
    docker build -t "$image" "$repo"
fi

# One-time (cheap afterwards) ownership fix so the cache volume is writable by the host user.
docker run --rm -v "$gradle_volume":/gradle-cache -e U="$uid" -e G="$gid" "$image" \
    bash -c 'test "$(stat -c %u:%g /gradle-cache)" = "$U:$G" || chown -R "$U:$G" /gradle-cache'

# Run as the host user: this checkout lives on NTFS, where root-owned outputs would not be
# writable/deletable by the user.
exec docker run --rm \
    --user "$uid:$gid" \
    -e HOME=/tmp -e GRADLE_USER_HOME=/gradle-cache \
    -v "$repo":/work \
    -v "$gradle_volume":/gradle-cache \
    -w /work \
    "$image" bash gradlew "$@"
