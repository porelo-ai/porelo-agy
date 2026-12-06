# Artifactory's REST interface over curl, for the jobs that publish: nothing is downloaded to speak to it, so
# nothing runs beside the token that a pin or a checksum would have to vouch for.
#
# Sourced, not run. Needs JF_URL (the platform URL, without /artifactory), and JF_ACCESS_TOKEN for art_login.
# The token reaches each curl call as its config on standard input ('-K -'), never in a file and never on a
# command line: neither 'set -x' nor /proc/<pid>/cmdline shows it, and nothing is left on the runner's disk.

. "${BASH_SOURCE[0]%/*}/../actions/porelo-fetch/pinned.sh" || return 1

# Refuses to go on without the token, before any call is made.
art_login() {
    # ':+set' so that a trace shows the word, not the token.
    if [ -z "${JF_ACCESS_TOKEN:+set}" ]; then
        echo "::error::secret JF_ACCESS_TOKEN is not set"
        return 1
    fi
}

# art_curl ARGS...: curl with the token's header on standard input; prints the answer's body. A 404 is a refusal.
art_curl() {
    art_call token refuse "$@"
}

# art_read URL FILE: the address read as an installer reads it, without a token and following redirects, into FILE.
# Returns 3 on a 404, which a caller may take as "not there yet"; every other refusal fails with Artifactory's answer.
art_read() {
    art_call none missing -L "$1" > "$2"
}

# art_call token|none refuse|missing ARGS...: one request, tried again by pinned_pause's rule on no answer, a cut
# answer, a 5xx, a 408 or a 429, after the Retry-After Artifactory names where it names one; another 4xx is its answer
# and ends at once, a 404 with 3 where 'missing' asks for it. Every attempt is bounded by ART_ATTEMPT seconds, 600 by
# default. A refusal prints Artifactory's own status, error and Retry-After beside these words, the token never among
# them, and tracing is off throughout, since the token stands in this shell's variables.
art_call() {
    local trace=0 result=0
    case $- in *x*) trace=1; set +x ;; esac
    art_calling "$@" || result=$?
    [ "$trace" = 0 ] || set -x
    return "$result"
}

art_calling() {
    local auth=$1 absent=$2 dir most=${ART_ATTEMPT:-600} attempt=1 start elapsed status answer art_code art_after
    local wait errexit= what
    shift 2
    what="${*: -1}"
    what="${what%%;*}"
    [[ $most =~ ^[1-9][0-9]*$ ]] || { echo "::error::ART_ATTEMPT takes whole seconds" >&2; return 1; }
    dir=$(mktemp -d) || return 1
    start=$(pinned_now) || { rm -rf "$dir"; return 1; }
    case $- in *e*) errexit=1 ;; esac
    while :; do
        set +e
        pinned_attempted "$most" art_attempt "$auth" "$dir" "$most" "$@"
        status=$?
        [ -z "$errexit" ] || set -e
        if [ "$status" -eq 0 ]; then
            [ ! -f "$dir/body" ] || cat "$dir/body"
            rm -rf "$dir"
            return 0
        fi
        art_answer "$dir" "$status" "$most"
        case "$art_code" in
            404)
                rm -rf "$dir"
                if [ "$absent" = missing ]; then
                    echo "::warning::Artifactory has no $what: $answer" >&2
                    return 3
                fi
                echo "::error::Artifactory has no $what: $answer" >&2
                return 1
                ;;
            408 | 429 | 5?? | '') ;;
            *)
                echo "::error::Artifactory refused $what: $answer" >&2
                rm -rf "$dir"
                return 1
                ;;
        esac
        elapsed=$(($(pinned_now) - start))
        if ! wait=$(pinned_pause "$attempt" "$elapsed"); then
            echo "::error::Artifactory did not answer $what; given up after $attempt attempts in $elapsed s: $answer" >&2
            rm -rf "$dir"
            return 1
        fi
        if [ -n "$art_after" ]; then
            [ "$art_after" -le $((900 - elapsed)) ] || art_after=$((900 - elapsed))
            [ "$art_after" -lt 0 ] || wait=$art_after
        fi
        echo "::warning::Artifactory did not take $what on attempt $attempt: $answer; trying again in $wait s" >&2
        sleep "$wait"
        attempt=$((attempt + 1))
    done
}

# One attempt; the header is printed anew each time, since a standard input is spent after the first. The body, the
# headers and the status go to files of their own, which never hold the token.
art_attempt() {
    local auth=$1 dir=$2 most=$3
    shift 3
    rm -f "$dir/body" "$dir/headers" "$dir/code"
    if [ "$auth" = token ]; then
        printf 'header = "Authorization: Bearer %s"\n' "$JF_ACCESS_TOKEN" |
            curl -sS --fail-with-body --connect-timeout 30 --max-time "$most" --speed-limit 1024 --speed-time 60 \
                -o "$dir/body" -D "$dir/headers" -w '%{http_code}' -K - "$@" > "$dir/code"
    else
        curl -sS --fail-with-body --connect-timeout 30 --max-time "$most" --speed-limit 1024 --speed-time 60 \
            -o "$dir/body" -D "$dir/headers" -w '%{http_code}' "$@" < /dev/null > "$dir/code"
    fi
}

# art_answer DIR EXIT LIMIT: sets art_code, art_after and answer, the caller's, from what Artifactory sent - 'HTTP
# <status>', the message of its JSON error body or the start of another body, and 'Retry-After <seconds> s' - or, for
# an attempt that ended without a refusal, why. The token is taken out before anything is cut or printed.
art_answer() {
    local code= body= message= header=
    [ ! -f "$1/code" ] || code=$(tr -cd '0-9' < "$1/code")
    [ "$code" != 000 ] || code=
    art_after=
    if [ -z "$code" ] || [ "$code" -lt 400 ]; then
        art_code=
        if [ "$2" = 124 ]; then
            answer="no answer within $3 s"
        else
            answer="no whole answer (curl exit $2${code:+ after HTTP $code})"
        fi
        return 0
    fi
    art_code=$code
    if [ -f "$1/body" ]; then
        body=$(tr -s '[:space:]' ' ' < "$1/body" | tr -cd '[:print:]')
        [ -z "${JF_ACCESS_TOKEN:+set}" ] || body=${body//"$JF_ACCESS_TOKEN"/***}
        message=$(printf '%s' "${body:0:4096}" | sed -n 's/.*"message" *: *"\([^"]*\)".*/\1/p')
        [ -n "$message" ] || message=$body
        message=${message:0:300}
    fi
    [ ! -f "$1/headers" ] || header=$(sed -n 's/^[Rr][Ee][Tt][Rr][Yy]-[Aa][Ff][Tt][Ee][Rr]: *\([^[:space:]]*\).*$/\1/p' "$1/headers" | tail -n 1)
    art_after=$(art_seconds "$header")
    answer="HTTP $code${message:+: $message}${art_after:+; Retry-After $art_after s}"
}

# art_seconds VALUE: a Retry-After as whole seconds from now, a date rounded up; nothing for a value that is neither.
art_seconds() {
    local at
    if [[ $1 =~ ^[0-9]{1,6}$ ]]; then
        echo "$((10#$1))"
    elif [ -n "$1" ] && at=$(date -d "$1" +%s 2> /dev/null); then
        at=$((at - $(date +%s)))
        [ "$at" -gt 0 ] || at=0
        echo "$at"
    fi
}

# art_put FILE TARGET [PROPERTIES]: uploads FILE to TARGET, a path in a repository; a TARGET ending in '/' takes
# the file's own name, as 'jf rt upload --flat=true' did. PROPERTIES are 'key=value' joined by ';', set with the
# upload - a Debian package needs deb.distribution, deb.component and deb.architecture, or it is stored and never
# indexed. Both checksums travel with it, and Artifactory refuses an upload whose bytes do not match them.
art_put() {
    art_file="$1" art_target="$2" art_props="${3:-}"
    [ -f "$art_file" ] || { echo "::error::no file '$art_file' to upload"; return 1; }
    case "$art_target" in */) art_target="$art_target$(basename "$art_file")" ;; esac
    art_curl -T "$art_file" \
        -H "X-Checksum-Sha1: $(sha1sum "$art_file" | cut -d' ' -f1)" \
        -H "X-Checksum-Sha256: $(sha256sum "$art_file" | cut -d' ' -f1)" \
        "${JF_URL%/}/artifactory/${art_target}${art_props:+;$art_props}" > /dev/null
    echo "  put   $art_target"
}

# art_api METHOD PATH: a call to the REST interface, PATH starting with '/'; prints the answer.
art_api() {
    art_curl -X "$1" "${JF_URL%/}/artifactory$2"
}
