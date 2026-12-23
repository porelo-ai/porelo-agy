#!/bin/sh
# Written by Porelo. Keeps the number of sub-agents running at the same time to what the task allows. Antigravity CLI
# calls it as a hook: porelo-subagents.sh <start|started|message|messaged|manage|managed|stopped> <limit>, the hook's JSON on its
# standard input. A place is a directory, taken by the mkdir that makes it, so two hooks at once never take the same.
event=$1
limit=$2
input=$(tr '\n' ' ')

# The keys are matched with what stands before them, since a quote inside a JSON string has a backslash there.
text() {
    printf '%s' "$input" | grep -oE "(^|[^\\])\"$1\": *\"[^\"\\]*\"" | head -n 1 | sed 's/.*: *"\(.*\)"$/\1/'
}
answer() {
    printf '%s' "$1"
    exit 0
}
deny() {
    answer "{\"decision\":\"deny\",\"reason\":\"$1\"}"
}

conversation=$(text conversationId | tr -cd '0-9A-Za-z-')
root=$(text rootConversationId | tr -cd '0-9A-Za-z-')
step=$root-step-$(printf '%s' "$input" | grep -oE '"stepIdx": *[0-9]+' | head -n 1 | tr -cd '0-9')
failed=$(printf '%s' "$input" | grep -cE '[^\\]"error": *"[^"]')

# One count for each start of the CLI, which is this hook's parent: what a cut-off one held is not held any more.
stat=$(cat "/proc/$PPID/stat" 2>/dev/null)
set -- ${stat##*) }
places=${TMPDIR:-/tmp}/porelo-subagents/$PPID-${20:-0}

take() {
    i=1
    while [ "$i" -le "$limit" ]; do
        if mkdir "$places/run/$i" 2>/dev/null; then
            touch "$places/run/$i/$1"
            return
        fi
        [ -d "$places/run/$i" ] || return 1
        i=$((i + 1))
    done
    return 1
}
holds() {
    for held in "$places"/run/*/"$1"; do
        [ -e "$held" ] && return 0
    done
    return 1
}
free() {
    for held in "$places"/run/*/"$1"; do
        # Only by the one that removed the name: two hooks may free the same, and the place may be taken anew between.
        rm "$held" 2>/dev/null && rmdir "${held%/*}"
    done
}
ended() {
    : >"$places/ended/$1"
    free "$1"
}

mkdir -p "$places/run" "$places/ended" "$places/woken" 2>/dev/null || [ "$event" != start ] || deny "the running subagents cannot be counted here"
full="this task allows $limit at the same time, and that many are running; wait for one to end"

case $event in
start)
    [ -n "$root" ] && [ "$conversation" = "$root" ] || deny "a subagent may start none of its own"
    take "$step" || deny "$full"
    # Its own model argument would leave the model the task was given.
    answer '{"decision":"allow","overwrite":{"Model":"inherit"}}'
    ;;
started)
    # Only in the result: what the person or the agent wrote stands in the same line and may name one too.
    child=$(printf '%s' "$input" | sed 's/.*[^\]"result": *"//' | grep -oE 'conversationId\\": *\\"[0-9A-Za-z-]+' | head -n 1 | sed 's/.*"//')
    # One that started and names no conversation keeps its place, so a changed answer never lets more run.
    if [ "$failed" -gt 0 ]; then
        free "$step"
    elif [ -n "$child" ]; then
        for held in "$places"/run/*/"$step"; do
            [ -e "$held" ] && mv "$held" "${held%/*}/$child"
        done
        # One that ended before this hook ran found no place in its name.
        [ -e "$places/ended/$child" ] && free "$child"
    fi
    ;;
message)
    to=$(text Recipient | tr -cd '0-9A-Za-z-')
    # A message to one that has ended runs it again.
    if [ -n "$to" ] && [ -e "$places/ended/$to" ] && ! holds "$to"; then
        take "$to" || deny "$full"
        rm -f "$places/ended/$to"
        touch "$places/woken/$step"
    fi
    answer '{"decision":"allow"}'
    ;;
messaged)
    # A killed one cannot be woken: the message fails, and nothing else would give the place back.
    if rm "$places/woken/$step" 2>/dev/null && [ "$failed" -gt 0 ]; then
        ended "$(text Recipient | tr -cd '0-9A-Za-z-')"
    fi
    ;;
manage)
    [ -n "$root" ] && [ "$conversation" = "$root" ] || deny "a subagent may manage no other"
    answer '{"decision":"allow"}'
    ;;
managed)
    # A killed one reports no end.
    if [ "$failed" -gt 0 ]; then
        :
    elif printf '%s' "$input" | grep -qE '[^\\]"Action": *"kill_all"'; then
        for held in "$places"/run/*/*; do
            [ -e "$held" ] && ended "${held##*/}"
        done
    elif printf '%s' "$input" | grep -qE '[^\\]"Action": *"kill"'; then
        for id in $(printf '%s' "$input" | grep -oE '"ConversationIds": *\[[^]]*\]' | sed 's/.*\[//' | grep -oE '[0-9A-Za-z-]+'); do
            ended "$id"
        done
    fi
    ;;
stopped)
    # One whose background command still runs is called again when that ends, so it keeps its place.
    if [ "$conversation" != "$root" ] && ! printf '%s' "$input" | grep -qE '"fullyIdle": *false'; then
        ended "$conversation"
    fi
    ;;
esac
answer '{}'
