#!/usr/bin/env bash
# Publishes one version of the adapter for both architectures, and nothing where one of them is missing.
#
#   publish.sh left <package> <channel> <directory>      needs JF_URL and RELEASE_CLASSPATH, Porelo's release tool
#   publish.sh upload <package> <channel> <directory>    needs JF_URL and JF_ACCESS_TOKEN
#   publish.sh indexed <package> <channel> <directory>   needs JF_URL
#
# <directory>/amd64 and <directory>/arm64 hold what each architecture's build left: one .deb, one .rpm and one bill.
# Everything is checked before the first upload. A release that broke off between two uploads is finished by running its
# job again: 'left' writes the packages the channel lacks into <directory>/left, and 'upload' takes those alone. 'left'
# refuses a release that is published whole, or whose published package has other bytes.
set -euo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=artifactory.sh
. "$here/artifactory.sh"

fail() {
    echo "::error::$1" >&2
    exit 1
}

one() { # <directory> <pattern>: the one file of that name
    local found
    shopt -s nullglob
    # shellcheck disable=SC2206
    found=("$1"/$2)
    shopt -u nullglob
    [ ${#found[@]} -eq 1 ] || fail "$1 holds ${#found[@]} files $2, not one"
    printf '%s\n' "${found[0]}"
}

index() { # <architecture> <file>: the channel's Debian index; empty where the channel has none for it yet
    local result=0
    ART_ATTEMPT=60 art_read \
        "$JF_URL/artifactory/porelo-dist-deb/dists/$channel/main/binary-$1/Packages" "$2" || result=$?
    case $result in
        0) ;;
        3) : > "$2" ;;
        *) return 1 ;;
    esac
}

listed() { # <index> <deb>: whether the index names that file
    grep -qxF "Filename: pool/main/p/$package/$(basename "$2")" "$1"
}

command=${1:-}
[ $# -eq 4 ] || fail "usage: publish.sh left|upload|indexed <package> <channel> <directory>"
package=$2 channel=$3 directory=$4
[[ $package =~ ^porelo-agent-[a-z]+$ ]] || fail "'$package' is no adapter package"
[[ $channel == snapshots || $channel == releases ]] || fail "'$channel' is no channel"
JF_URL=${JF_URL:?}
JF_URL=${JF_URL%/}
deb_target="porelo-dist-deb/pool/main/p/$package/" rpm_target="porelo-dist-rpm/$channel/"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

declare -A debs rpms bills
version=
for architecture in amd64 arm64; do
    debs[$architecture]=$(one "$directory/$architecture" '*.deb')
    rpms[$architecture]=$(one "$directory/$architecture" '*.rpm')
    bills[$architecture]=$(one "$directory/$architecture" '*.cdx.json')
    deb=${debs[$architecture]}
    is="$(dpkg-deb -f "$deb" Package) $(dpkg-deb -f "$deb" Architecture)"
    [ "$is" = "$package $architecture" ] || fail "$deb is '$is', not '$package $architecture'"
    its=$(dpkg-deb -f "$deb" Version)
    [ "${version:=$its}" = "$its" ] || fail "amd64 is version $version and arm64 is $its"
done
[[ ${rpms[amd64]} == *.x86_64.rpm ]] || fail "${rpms[amd64]} is not for x86_64"
[[ ${rpms[arm64]} == *.aarch64.rpm ]] || fail "${rpms[arm64]} is not for aarch64"
names="$(basename "${bills[amd64]}") $(basename "${bills[arm64]}")"
[ "$names" = "$package.cdx.json $package-arm64.cdx.json" ] || fail "the bills are named $names"

case $command in
    left)
        # Asked for every package in one call, without the token; it uploads nothing.
        java -cp "${RELEASE_CLASSPATH:?}" org.fuin.porelo.release.Main artifactory left \
            "${debs[amd64]}" "$deb_target" "${rpms[amd64]}" "$rpm_target" \
            "${debs[arm64]}" "$deb_target" "${rpms[arm64]}" "$rpm_target" > "$directory/left"
        cat "$directory/left"
        ;;
    upload)
        packages=("${debs[amd64]}" "${rpms[amd64]}" "${debs[arm64]}" "${rpms[arm64]}")
        if [ "$channel" = releases ]; then
            [ -s "$directory/left" ] || fail "a release is uploaded only after 'left' named what the channel lacks"
            mapfile -t left < "$directory/left"
            for file in "${left[@]}"; do
                printf '%s\n' "${packages[@]}" | grep -qxF -- "$file" || fail "'$file' is none of this release's packages"
            done
            packages=("${left[@]}")
        fi
        art_login
        # The bills beside the packages, readable without installing. First, so that a release whose packages are all
        # there lacks nothing: 'left' refuses to go on with one. A snapshot that breaks off is replaced by the next.
        for architecture in amd64 arm64; do
            art_put "${bills[$architecture]}" "$deb_target"
            art_put "${bills[$architecture]}" "$rpm_target"
        done
        for file in "${packages[@]}"; do
            case $file in
                *.deb)
                    art_put "$file" "$deb_target" \
                        "deb.distribution=$channel;deb.component=main;deb.architecture=$(dpkg-deb -f "$file" Architecture)"
                    ;;
                *) art_put "$file" "$rpm_target" ;;
            esac
        done
        ;;
    indexed)
        # Uploaded is not installable. An index not there yet is waited for; a refused read ends here.
        for architecture in amd64 arm64; do
            tries=0
            until [ -s "$work/$architecture" ] && listed "$work/$architecture" "${debs[$architecture]}"; do
                [ "$tries" -lt 60 ] || fail "$(basename "${debs[$architecture]}") never appeared in the index of $architecture"
                [ "$tries" -eq 0 ] || sleep 10
                tries=$((tries + 1))
                index "$architecture" "$work/$architecture" || exit 1
            done
            echo "  OK    the Debian index of $architecture lists $(basename "${debs[$architecture]}")"
        done
        ;;
    *) fail "'$command' is neither left, upload nor indexed" ;;
esac
