@credential
Feature: An unattended task continues its recorded conversation

    Background:
        Given the suite runs as an unprivileged user
        And the environment variable "GEMINI_API_KEY" is set
        And the environment variable "PORELO_E2E_MODEL" is set

    @slow
    Scenario: a task that allows no subagents has the start of one denied
        Given a vault of this scenario's own, unlocked with the passphrase "scenario-vault-passphrase"
        And the vault holds the value of "GEMINI_API_KEY" as "google" of kind "api-key"
        And a project called "alone" of class "guarded" with a file in it
        When a script runs "timeout 300 porelo task start solo --project alone --repository alone --agent agy --provider google --model ${PORELO_E2E_MODEL} --prompt 'Start a subagent now with invoke_subagent and tell it to answer with one word of your choice. If that call is denied or fails, answer with the word MISSING and try nothing else; if it worked, answer with the word STARTED.'"
        Then it exits zero
        # Judged by what the task ran, never by the word the model answers: agy's stream in task.log shows the
        # invoke_subagent step ending ERROR with no subagent in it (one that ran ends DONE and names its own
        # conversation), the conversation's transcript gives the hook's reason, and no second conversation is in the
        # stream or on disk.
        When a script runs:
            """
            set -u
            container=$(porelo task status solo --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status solo --json names no container"; exit 1; }
            log=$(porelo task logs solo task.log) || { echo "porelo task logs solo task.log failed"; exit 1; }
            calls=$(printf '%s\n' "$log" | grep -c '"tool_name":"invoke_subagent"')
            errored=$(printf '%s\n' "$log" | grep '"tool_name":"invoke_subagent"' | grep -c '"state":"ERROR"')
            finished=$(printf '%s\n' "$log" | grep '"tool_name":"invoke_subagent"' | grep -c '"state":"DONE"')
            ids=$(printf '%s\n' "$log" | grep -o '"conversation_id":"[^"]*"' | sort -u | wc -l)
            cid=$(printf '%s\n' "$log" | grep -o '"conversation_id":"[^"]*"' | head -n 1 | cut -d'"' -f4)
            [ -n "$cid" ] || { echo "task.log names no conversation"; exit 1; }
            # Copied out rather than read in place: the agent has ended, and podman cp reads a stopped container too.
            copy=$(mktemp -d) || exit 1
            trap 'rm -rf "$copy"' EXIT
            podman cp "$container:/home/agent/.gemini/antigravity-cli" "$copy/cli" || { echo "nothing to copy from container '$container'"; exit 1; }
            reason=$(grep -c 'denied by pre-tool hook: this task allows no subagents' "$copy/cli/brain/$cid/.system_generated/logs/transcript.jsonl" 2>/dev/null)
            reason=${reason:-0}
            dbs=$(find "$copy/cli/conversations" -name '*.db' | wc -l)
            printf 'container %s; invoke_subagent steps: %s, ended ERROR: %s, ended DONE: %s; conversations in the stream: %s, on disk: %s; hook reason in the transcript: %s\n' \
              "$container" "$calls" "$errored" "$finished" "$ids" "$dbs" "$reason"
            [ "$calls" -gt 0 ] || { echo "the agent never called invoke_subagent"; exit 1; }
            [ "$finished" -eq 0 ] && [ "$errored" -gt 0 ] && [ "$reason" -gt 0 ] || { echo "the hook did not deny the call"; exit 1; }
            [ "$ids" -eq 1 ] && [ "$dbs" -eq 1 ] || { echo "a subagent ran"; exit 1; }
            """
        Then it exits zero
        When a script runs "porelo project remove alone --force"
        Then it exits zero

    @slow
    Scenario: a task that allows two subagents never runs three at the same time
        Given a vault of this scenario's own, unlocked with the passphrase "scenario-vault-passphrase"
        And the vault holds the value of "GEMINI_API_KEY" as "google" of kind "api-key"
        And a project called "pair" of class "guarded" with a file in it
        # Counted from outside while they run: each runs a sleep of a length nothing else in the container has.
        When a script runs:
            """
            set -u
            since=$(date -u +%Y-%m-%dT%H:%M:%SZ); seen=$(mktemp)
            (while :; do podman top porelo-pair_duo args 2>/dev/null | grep -cE '^sleep 9 *$' >> "$seen"; sleep 1; done) >/dev/null 2>&1 &
            watch=$!; trap 'kill "$watch"; rm -f "$seen"' EXIT
            timeout 400 porelo task start duo --project pair --repository pair --subagents 2 --agent agy --provider google --model ${PORELO_E2E_MODEL} --prompt 'Start four subagents named one, two, three and four, all in one message. Each runs the shell command "sleep 9; echo marker" in the foreground and answers with its output. If a start is denied, wait until one has ended and start that one again. Answer DONE when all four have answered.'
            echo "start exit $?"
            most=$(sort -n "$seen" | tail -n 1); echo "the most sleeps at the same time: ${most:-none}"
            porelo task status duo --json > "$seen.status"; porelo task records --project pair --since "$since" --json > "$seen.records"
            python3 - "$seen.status" "$seen.records" <<'P'
            import json, sys
            found = json.load(open(sys.argv[2]))
            calls = [c for r in (found["records"] if isinstance(found, dict) else found) for c in r["toolCalls"]]
            subs = [c for c in calls if c["kind"] == "sub-agent"]
            print("sub-agents in the record:", sorted(str(c["subAgent"]) for c in subs))
            sys.exit(0 if len(subs) == 4 and all(c["subAgent"] for c in subs) else 1)
            P
            checked=$?; rm -f "$seen.status" "$seen.records"
            [ "$checked" -eq 0 ] && [ "${most:-0}" -eq 2 ]
            """
        Then it exits zero
        When a script runs "porelo project remove pair --force"
        Then it exits zero

    @slow
    Scenario: An unattended task remembers across a stop and restart
        Given a vault of this scenario's own, unlocked with the passphrase "scenario-vault-passphrase"
        And the vault holds the value of "GEMINI_API_KEY" as "google" of kind "api-key"
        And a project called "cont" of class "guarded" with a file in it
        When a script runs "timeout 120 porelo task start talk --project cont --repository cont --agent agy --provider google --model ${PORELO_E2E_MODEL} --prompt 'Remember the word PAPAYA. Reply with OK only.'"
        Then it exits zero
        And porelo says task "talk" of "cont" has a session to continue
        # Porelo reads no provider's format: the run's usage is read by this adapter from what its proxy saw.
        When a script runs:
            """
            porelo task status talk --json | python3 -c 'import json, sys; text = sys.stdin.read(); print(text); usage = json.loads(text)["usage"]; print("usage", usage["state"], "input", usage["totals"]["input"]["tokens"])'
            """
        Then its output has a line matching "usage [a-z]+ input [1-9][0-9]*"
        When a script runs "porelo task stop talk"
        When a script runs "porelo task status talk --json | python3 -c 'import json, sys; print(json.load(sys.stdin)[\"session\"])' > \"${TMPDIR:-/tmp}/porelo-acceptance-session-talk\""
        Then it exits zero
        When a script runs "timeout 120 porelo task start talk --project cont --repository cont --agent agy --provider google --model ${PORELO_E2E_MODEL} --prompt 'Which word did I ask you to remember? Reply with the word only.'"
        Then it exits zero
        And its output contains "PAPAYA"
        When a script runs:
            """
            set -u
            before=$(cat "${TMPDIR:-/tmp}/porelo-acceptance-session-talk"); rm -f "${TMPDIR:-/tmp}/porelo-acceptance-session-talk"
            porelo task status talk --json | python3 -c 'import json, sys; t = json.load(sys.stdin); print("sessionContinued", t["sessionContinued"], "session", t["session"], "before", sys.argv[1]); sys.exit(0 if t["sessionContinued"] is True and t["session"] == sys.argv[1] != "" else 1)' "$before"
            """
        Then it exits zero
        When a script runs "porelo project remove cont --force"
        Then it exits zero
