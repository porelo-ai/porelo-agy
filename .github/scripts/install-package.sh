#!/usr/bin/env bash
# Installs a package this run built as a person does, with Porelo from its own repository, and asks the installed adapter
# to describe itself and for its definition. Run as root in a fresh container of the distribution's own image.
# usage: install-package.sh <channel> <.deb or .rpm> <adapter> <file the definition goes to>
set -euo pipefail

here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=../actions/porelo-fetch/pinned.sh
. "$here/../actions/porelo-fetch/pinned.sh"

base=https://fuinorg.jfrog.io/artifactory
channel=$1 package=$(realpath "$2") adapter=$3 definition=$4
[[ $channel == snapshots || $channel == releases ]] || {
    echo "::error::'$channel' is no channel" >&2
    exit 1
}
distribution=$(. /etc/os-release && echo "$ID-$VERSION_ID")
bash "$here/../actions/porelo-fetch/porelo-packages.sh" mirrors "$distribution"
# systemd first in both, which every machine has and the images leave out: the filter's package calls systemd-tmpfiles.
case $package in
    *.deb)
        export DEBIAN_FRONTEND=noninteractive
        key=$(mktemp -d)
        pinned_retry "the apt lists" apt-get update -qq
        pinned_retry "the system packages" apt-get install -y -qq ca-certificates curl gnupg systemd
        # The key porelo-machines pins for its acceptance machines.
        pinned_fetch "$base/api/security/keypair/porelo-packages/public" \
            e6e1f9f0bfd76a816d12560937377926f5bfe3b48b58125337f8266915f2c280 "$key/porelo-key.asc"
        gpg --dearmor < "$key/porelo-key.asc" > /usr/share/keyrings/porelo.gpg
        echo "deb [signed-by=/usr/share/keyrings/porelo.gpg] $base/porelo-dist-deb $channel main" \
            > /etc/apt/sources.list.d/porelo.list
        pinned_retry "the apt lists" apt-get update -qq
        # A dependency the channel lacks comes with no further try, so it ends here, named by apt.
        apt-get satisfy --simulate "$(dpkg-deb -f "$package" Depends)" > "$key/simulated" || {
            cat "$key/simulated"
            echo "::error::$package cannot be installed from what the channel holds" >&2
            exit 1
        }
        pinned_retry "Porelo and $package" apt-get install -y -qq "$package"
        ;;
    *.rpm)
        printf '%s\n' '[porelo]' 'name=Porelo' "baseurl=$base/porelo-dist-rpm/$channel" 'enabled=1' 'gpgcheck=0' \
            'timeout=30' 'minrate=1024' 'retries=2' > /etc/yum.repos.d/porelo.repo
        pinned_retry "the system packages" dnf install -y -q systemd
        pinned_retry "Porelo and $package" dnf install -y -q "$package"
        ;;
    *)
        echo "::error::'$package' is neither a .deb nor an .rpm" >&2
        exit 1
        ;;
esac
installed=/usr/libexec/porelo/adapters/$adapter/adapter
"$installed" describe | grep -F "\"adapter\":\"$adapter\"" || {
    echo "::error::$installed does not describe itself as $adapter" >&2
    exit 1
}
"$installed" definition > "$definition"
