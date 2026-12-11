@credential
Feature: A mailbox message wakes the composer without interrupting work

    Background:
        Given the suite runs as an unprivileged user
        And the environment variable "GEMINI_API_KEY" is set
        And the environment variable "PORELO_E2E_MODEL" is set

    @slow
    Scenario: A message to an idle task obtains a computed answer
        Given a vault of this scenario's own, unlocked with the passphrase "scenario-vault-passphrase"
        And the vault holds the value of "GEMINI_API_KEY" as "google" of kind "api-key"
        And a daemon of this scenario's own
        And a project called "wake" of class "guarded" with a file in it
        And a terminal on the machine
        When I run "porelo task start wake --project wake --repository wake --agent agy --provider google --model ${PORELO_E2E_MODEL} --clearance deny"
        Then the "agy" agent in task "wake" of "wake" reaches work without being asked anything
        When a script runs "echo 'What is 1234 plus 4321? Reply with the digits only.' | porelo talk tell wake"
        Then it exits zero
        # The guide has a message answered with a message, and this project cannot address the person, so the reply is
        # held and read from there alone: an answer only on the screen was never sent.
        And within 120 seconds this script exits zero:
            """
            container=$(porelo task status wake --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status wake --json names no container"; exit 1; }
            held=$(porelo talk held wake --json) || { echo "porelo talk held wake --json failed"; exit 1; }
            files=$(printf '%s' "$held" | python3 -c 'import json, sys; [print(e["message"]) for e in json.load(sys.stdin) if e["standing"] == "held"]') || { printf 'talk held --json unreadable: %s\n' "$held"; exit 1; }
            answers=""
            for file in $files; do
              answer=$(porelo talk read wake "$file" 2>&1)
              printf '%s\n' "$answer" | grep -qE '5,?555' && exit 0
              answers="$answers$answer
"
            done
            printf 'held: %s\nanswers:\n%s\n' "$held" "$answers"; podman exec --user root "$container" tmux -S /run/porelo-tmux/tmux capture-pane -p -S - -t porelo; exit 1
            """
        When a script runs "porelo task remove wake --force"
        And a script runs "porelo project remove wake --force"
        Then it exits zero

    @slow
    Scenario: A message arriving during work is handled after the turn
        Given a vault of this scenario's own, unlocked with the passphrase "scenario-vault-passphrase"
        And the vault holds the value of "GEMINI_API_KEY" as "google" of kind "api-key"
        And a daemon of this scenario's own
        And a project called "busy" of class "guarded" with a file in it
        And a terminal on the machine
        When I run "porelo task start busy --project busy --repository busy --agent agy --provider google --model ${PORELO_E2E_MODEL} --clearance deny"
        Then the "agy" agent in task "busy" of "busy" reaches work without being asked anything
        When I type "Run the shell command 'sleep 10' with your shell tool, then reply with the single word DONE."
        And I press Enter
        Then within 60 seconds this script exits zero:
            """
            container=$(porelo task status busy --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status busy --json names no container"; exit 1; }
            podman exec --user root "$container" tmux -S /run/porelo-tmux/tmux capture-pane -p -t porelo | grep -qF 'esc to cancel'
            """
        When a script runs "echo 'What is 1234 plus 4321? Reply with the digits only.' | porelo talk tell busy"
        Then it exits zero
        # The guide has a message answered with a message, and this project cannot address the person, so the reply is
        # held and read from there alone: an answer only on the screen was never sent.
        And within 120 seconds this script exits zero:
            """
            container=$(porelo task status busy --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status busy --json names no container"; exit 1; }
            held=$(porelo talk held busy --json) || { echo "porelo talk held busy --json failed"; exit 1; }
            files=$(printf '%s' "$held" | python3 -c 'import json, sys; [print(e["message"]) for e in json.load(sys.stdin) if e["standing"] == "held"]') || { printf 'talk held --json unreadable: %s\n' "$held"; exit 1; }
            answers=""
            for file in $files; do
              answer=$(porelo talk read busy "$file" 2>&1)
              printf '%s\n' "$answer" | grep -qE '5,?555' && exit 0
              answers="$answers$answer
"
            done
            printf 'held: %s\nanswers:\n%s\n' "$held" "$answers"; podman exec --user root "$container" tmux -S /run/porelo-tmux/tmux capture-pane -p -S - -t porelo; exit 1
            """
        When a script runs "porelo task remove busy --force"
        And a script runs "porelo project remove busy --force"
        Then it exits zero
