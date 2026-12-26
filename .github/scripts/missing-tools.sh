#!/usr/bin/env bash
# What the native build and the package checks run, where the machine lacks it: the part of a pinned list that is not
# installed, as 'missing=<name>=<version> ...', so a pin never downgrades what the machine has.
# usage: missing-tools.sh <packages list>
set -euo pipefail

installed() { # <package>
    dpkg-query -W -f='${db:Status-Status}\n' "$1" 2> /dev/null | grep -qx installed
}

lacks=no
for tool in gcc rpm dpkg-deb; do
    command -v "$tool" > /dev/null || lacks=yes
done
installed zlib1g-dev || lacks=yes
missing=
if [ "$lacks" = yes ]; then
    while IFS= read -r pin; do
        installed "${pin%%=*}" || missing+="$pin "
    done < "$1"
fi
echo "missing=$missing"
