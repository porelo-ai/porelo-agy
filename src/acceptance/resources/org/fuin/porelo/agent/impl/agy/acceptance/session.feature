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
        # Counted from outside while they run: each sub-agent has a sleep of its own length, which nothing else in the
        # container has. The command prints what nobody can guess, and the prompt does not say so, since a model that
        # knows the answer gives it without running anything. One that still skips a command does not fail this: three
        # that ran one, and a start refused beside two running, show the limit. The record holds no end and no command
        # of a sub-agent, so the log's starts say which id was given which sleep. The sleeps alone would miss a third
        # sub-agent that is slow to start its own, so each also counts from its recorded start to its sleep's end. What
        # one still does after its sleep is not seen: nothing names its end.
        When a script runs:
            """
            set -u
            since=$(date -u +%Y-%m-%dT%H:%M:%SZ); seen=$(mktemp)
            (while :; do date +'at %s.%N'; podman top porelo-pair_duo pid args 2>/dev/null | grep -E '^[0-9]+ +sleep 9\.[1-4] *$'; sleep 1; done) >"$seen" 2>/dev/null &
            watch=$!; trap 'kill "$watch"; rm -f "$seen"' EXIT
            timeout 400 porelo task start duo --project pair --repository pair --subagents 2 --agent agy --provider google --model ${PORELO_E2E_MODEL} --prompt 'Start four subagents named one, two, three and four, all in one message. Each runs one shell command in the foreground and answers with its output: one "sleep 9.1; cat /proc/sys/kernel/random/uuid", two "sleep 9.2; cat /proc/sys/kernel/random/uuid", three "sleep 9.3; cat /proc/sys/kernel/random/uuid" and four "sleep 9.4; cat /proc/sys/kernel/random/uuid". If a start is denied, wait until one has ended and start that one again. Answer DONE when all four have answered.'
            echo "start exit $?"
            porelo task logs duo task.log > "$seen.log"; porelo task records --project pair --since "$since" --json > "$seen.records"
            python3 - "$seen.records" "$seen.log" "$seen" <<'P'
            import json, re, sys
            from datetime import datetime
            found = json.load(open(sys.argv[1]))
            calls = [c for r in (found["records"] if isinstance(found, dict) else found) for c in r["toolCalls"]]
            subs = {c["id"]: c for c in calls if c["kind"] == "sub-agent"}
            seconds = lambda at: datetime.fromisoformat(at[:19] + "+00:00").timestamp() + float("0" + at[19:].rstrip("Z"))
            lengths = lambda text: set(re.findall(r"sleep (9\.[1-4])\b", text or ""))
            # The log's starts, by the id the record has too: the name as Porelo keeps one, and the sleeps its prompt names.
            names, given, begun, refused = {}, {}, set(), 0
            for line in open(sys.argv[2]):
                try:
                    step = json.loads(line)["step_update"]
                except (ValueError, KeyError, TypeError):
                    continue
                if step.get("step_type") != "subagent":
                    continue
                if step.get("state") == "DONE":
                    for s in step["subagent_info"]["subagents"]:
                        names[s["conversation_id"]] = re.sub("[^ -~]", "?", s.get("role") or "")[:128]
                        given[s["conversation_id"]] = lengths(s.get("initial_prompt"))
                # Beside two begun, not two done: a refusal may be told before the starts it was refused beside.
                begun.add(step.get("step_index"))
                if step.get("state") == "ERROR":
                    begun.discard(step.get("step_index"))
                    refused += len(begun) >= 2
            # A shell call in the record is the agent's own: a sleep it ran itself is no sub-agent's.
            own = {n for c in calls if c["kind"] == "shell" for n in re.findall(r"(?:^|[;&|(])\s*sleep (9\.[1-4])\b", c["command"] or "")}
            samples, runs = [], {}
            for row in map(str.split, open(sys.argv[3])):
                if row[0] == "at":
                    at = float(row[1])
                    samples.append(0)
                elif row[2] not in own:
                    samples[-1] += 1
                    # Only a length's first run: one woken again later was not running in between.
                    run = runs.setdefault(row[2], [row[0], at, at])
                    if run[0] == row[0]:
                        run[2] = at
            most = max(samples, default=0)
            # Only a prompt that names one sleep says whose it is.
            sleepers = [i for i in subs if len(given.get(i, ())) == 1 and given[i] <= set(runs)]
            lives, late = [], []
            for length, (_, first, last) in runs.items():
                # A start arrives through the log, so it may be written a moment after what it started.
                starts = [s for s in (seconds(subs[i]["start"]) for i in sleepers if length in given[i]) if s <= first + 2]
                late += [] if starts else [length]
                lives.append((min(max(starts, default=first), first), last))
            alive = max((sum(a <= start <= b for a, b in lives) for start, _ in lives), default=0)
            print("the most sleeps at the same time:", most, "sleeps seen:", sorted(runs), "of sub-agents in the record:", len(sleepers))
            print("the most sub-agents alive at the same time, from the recorded starts:", alive)
            print("sub-agents in the record:", sorted(str(s["subAgent"]) for s in subs.values()), "started in the log:", len(given), "refused beside two or more:", refused)
            wrong = []
            if len(runs) < 3 or len(sleepers) < 3 or not refused:
                wrong.append("fewer than three sub-agents ran their sleep, or none was refused: no proof of the limit")
            # The sleeps of two that run together need not overlap, so fewer than two of them say nothing.
            if most > 2 or alive != 2:
                wrong.append("the limit is 2 at the same time")
            if late:
                wrong.append("the record holds no sub-agent that started before each sleep seen")
            if {i: s["subAgent"] for i, s in subs.items()} != names or not all(names.values()):
                wrong.append("the record does not hold each sub-agent that started, with its name")
            print("wrong:", wrong)
            sys.exit(1 if wrong else 0)
            P
            checked=$?; rm -f "$seen.records" "$seen.log"
            [ "$checked" -eq 0 ]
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
