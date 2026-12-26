#!/usr/bin/env bash
# Publishes one version of the adapter for both architectures, and nothing where one of them is missing.
#
#   publish.sh upload <package> <channel> <directory>    needs JF_URL and JF_ACCESS_TOKEN
#   publish.sh indexed <package> <channel> <directory>   needs JF_URL
#
# <directory>/amd64 and <directory>/arm64 hold what each architecture's build left: one .deb, one .rpm and one bill.
# Everything is checked before the first upload. A run that broke off between two uploads is finished by running it again:
# a release's .deb the index lists with the same digest is left, and one with another digest refuses the whole release.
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

published() { # <index> <deb>: the digest the index names for that file, or nothing
    awk -v "file=Filename: pool/main/p/$package/$(basename "$2")" '
        $0 == file { hit = 1 }
        /^SHA256: / { digest = $2 }
        /^$/ { if (hit) print digest; hit = 0; digest = "" }
        END { if (hit) print digest }' "$1"
}

command=${1:-}
[ $# -eq 4 ] || fail "usage: publish.sh upload|indexed <package> <channel> <directory>"
package=$2 channel=$3 directory=$4
[[ $package =~ ^porelo-agent-[a-z]+$ ]] || fail "'$package' is no adapter package"
[[ $channel == snapshots || $channel == releases ]] || fail "'$channel' is no channel"
JF_URL=${JF_URL:?}
JF_URL=${JF_URL%/}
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
    upload)
        art_login
        declare -A there=()
        if [ "$channel" = releases ]; then
            # An index that cannot be read stops the release rather than reading as "not published"; only arm64 may
            # have none yet, before its first release.
            for architecture in amd64 arm64; do
                index "$architecture" "$work/$architecture" && { [ -s "$work/$architecture" ] || [ "$architecture" = arm64 ]; } \
                    || fail "the release index of $architecture could not be read"
                digest=$(published "$work/$architecture" "${debs[$architecture]}")
                if [ -n "$digest" ]; then
                    [ "$digest" = "$(sha256sum "${debs[$architecture]}" | cut -d' ' -f1)" ] \
                        || fail "$(basename "${debs[$architecture]}") is published already, with other bytes"
                    there[$architecture]=yes
                    echo "  kept  $(basename "${debs[$architecture]}"), published already with the same bytes"
                fi
            done
        fi
        for architecture in amd64 arm64; do
            if [ -z "${there[$architecture]:-}" ]; then
                art_put "${debs[$architecture]}" "porelo-dist-deb/pool/main/p/$package/" \
                    "deb.distribution=$channel;deb.component=main;deb.architecture=$architecture"
            fi
            art_put "${rpms[$architecture]}" "porelo-dist-rpm/$channel/"
            # The bill beside the package, readable without installing.
            art_put "${bills[$architecture]}" "porelo-dist-deb/pool/main/p/$package/"
            art_put "${bills[$architecture]}" "porelo-dist-rpm/$channel/"
        done
        ;;
    indexed)
        # Uploaded is not installable. An index not there yet is waited for; a refused read ends here.
        for architecture in amd64 arm64; do
            tries=0
            until [ -n "$(published "$work/$architecture" "${debs[$architecture]}" 2> /dev/null)" ]; do
                [ "$tries" -lt 60 ] || fail "$(basename "${debs[$architecture]}") never appeared in the index of $architecture"
                [ "$tries" -eq 0 ] || sleep 10
                tries=$((tries + 1))
                index "$architecture" "$work/$architecture" || exit 1
            done
            echo "  OK    the Debian index of $architecture lists $(basename "${debs[$architecture]}")"
        done
        ;;
    *) fail "'$command' is neither upload nor indexed" ;;
esac
