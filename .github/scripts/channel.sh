#!/usr/bin/env bash
# The channel this commit publishes to, as 'channel=releases' or 'channel=snapshots': a tag publishes a release, everything
# else a snapshot. A release is refused unless the tag is exactly 'v' plus the version it carries and Porelo is a release
# too, and a version is never both at once.
set -euo pipefail

fail() {
    echo "::error::$1" >&2
    exit 1
}

version=$(sed -n 's|^    <version>\(.*\)</version>$|\1|p' pom.xml | head -1)
[ -n "$version" ] || fail "no version in pom.xml"
porelo=$(sed -n 's|^        <porelo.version>\(.*\)</porelo.version>$|\1|p' pom.xml | head -1)
[ -n "$porelo" ] || fail "no porelo.version in pom.xml"
if [ "$GITHUB_REF_TYPE" = tag ]; then
    [ "$GITHUB_REF_NAME" = "v$version" ] \
        || fail "the tag $GITHUB_REF_NAME is not v$version, the version this commit carries"
    [[ $version != *-SNAPSHOT ]] || fail "$version is a snapshot; a release carries its own version"
    [[ $porelo != *-SNAPSHOT ]] \
        || fail "porelo.version $porelo is a snapshot; a release is built against a released Porelo"
    echo "channel=releases"
else
    [[ $version == *-SNAPSHOT ]] || fail "$version on a branch would publish a release as a snapshot"
    echo "channel=snapshots"
fi
