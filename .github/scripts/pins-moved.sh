#!/usr/bin/env bash
# Whether a pin moved against the commit a run is built on, as 'moved=yes' or 'moved=no'. Without a base it moved, so
# the publisher is asked.
# usage: pins-moved.sh [<base commit>]
set -euo pipefail

# Every line that holds a pin: the version, each architecture's digest and address, and where the release tool reads them.
pins() { # <commit>
    git show "$1:pom.xml" | grep -E '<(agent\.(cli|helper)\.|porelo\.release\.)[^>]*>' || return 1
    git show "$1:$definition" | grep -E '^ *(- )?(url|sha256|version|license):' || return 1
}

base=${1:-}
definition=$(sed -n 's:.*<porelo.release.definition>\(.*\)</porelo.release.definition>.*:\1:p' pom.xml)
[ -n "$definition" ] || {
    echo "::error::pom.xml names no porelo.release.definition" >&2
    exit 1
}
is=$(pins HEAD) || {
    echo "::error::this commit names no pin" >&2
    exit 1
}
moved=yes
if [ -n "$base" ] && was=$(pins "$base" 2> /dev/null) && [ "$was" = "$is" ]; then
    moved=no
fi
echo "pins moved: $moved (base ${base:-none})" >&2
echo "moved=$moved"
