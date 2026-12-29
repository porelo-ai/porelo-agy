@credential
Feature: A mailbox message wakes the composer without interrupting work

    Background:
        Given the suite runs as an unprivileged user
        And the environment variable "GEMINI_API_KEY" is set
        And the environment variable "PORELO_E2E_MODEL" is set

    @slow
    Scenario: A message to an idle task is answered
        Given a vault of this scenario's own, unlocked with the passphrase "scenario-vault-passphrase"
        And the vault holds the value of "GEMINI_API_KEY" as "google" of kind "api-key"
        And a daemon of this scenario's own
        And a project called "wake" of class "guarded" with a file in it
        And a terminal on the machine
        When I run "porelo task start wake --project wake --repository wake --agent agy --provider google --model ${PORELO_E2E_MODEL} --clearance deny"
        Then the "agy" agent in task "wake" of "wake" reaches work without being asked anything
        # The CLI takes a line from outside only once its window had a prompt.
        When I type "Reply with the single word PONG."
        And I press Enter
        Then within 120 seconds this script exits zero:
            """
            container=$(porelo task status wake --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status wake --json names no container"; exit 1; }
            screen=$(podman exec --user root "$container" tmux -S /run/porelo-tmux/tmux capture-pane -p -t porelo)
            printf '%s\n' "$screen" | grep -v 'single word PONG' | grep -qw PONG && ! printf '%s\n' "$screen" | grep -qF 'esc to cancel' && exit 0
            printf 'screen, last lines:\n'; printf '%s\n' "$screen" | grep -v '^ *$' | tail -12
            exit 1
            """
        # What a person has half written stands in the input while the message comes.
        When I type "half a request, never sent"
        When a script runs "echo 'Which city is the capital of France? Reply with its name only.' | porelo talk tell wake"
        Then it exits zero
        # A note from the person is answered in the agent's own output, never with a message, as its card says: the
        # answer is read from the task's screen, where one sent only as a message to the person never shows.
        And within 120 seconds this script exits zero:
            """
            container=$(porelo task status wake --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status wake --json names no container"; exit 1; }
            screen=$(podman exec --user root "$container" tmux -S /run/porelo-tmux/tmux capture-pane -p -S - -t porelo) || { echo "the task's screen could not be read"; exit 1; }
            printf '%s\n' "$screen" | grep -qF 'Paris' && exit 0
            printf 'screen:\n%s\n' "$screen"; exit 1
            """
        # The half-written request still stands in the input, once and unsent: a line typed into the console would
        # have joined it and sent both.
        Then within 30 seconds this script exits zero:
            """
            container=$(porelo task status wake --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status wake --json names no container"; exit 1; }
            screen=$(podman exec --user root "$container" tmux -S /run/porelo-tmux/tmux capture-pane -p -S - -t porelo) || { echo "the task's screen could not be read"; exit 1; }
            [ "$(printf '%s\n' "$screen" | grep -cF 'half a request, never sent')" -eq 1 ] &&
              [ "$(printf '%s\n' "$screen" | grep -v '^ *$' | grep -F -B 1 -A 1 'half a request, never sent' | grep -cF '────')" -eq 2 ] && exit 0
            printf 'screen, last lines:\n'; printf '%s\n' "$screen" | grep -v '^ *$' | tail -25
            exit 1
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
        When I type "Run the shell command 'sleep 10' with your shell tool."
        And I press Enter
        Then within 60 seconds this script exits zero:
            """
            container=$(porelo task status busy --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status busy --json names no container"; exit 1; }
            podman exec --user root "$container" tmux -S /run/porelo-tmux/tmux capture-pane -p -t porelo | grep -qF 'esc to cancel'
            """
        When a script runs "echo 'Which city is the capital of France? Reply with its name only.' | porelo talk tell busy"
        Then it exits zero
        # A note from the person is answered in the agent's own output, never with a message, as its card says: the
        # answer is read from the task's screen, where one sent only as a message to the person never shows.
        And within 120 seconds this script exits zero:
            """
            container=$(porelo task status busy --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status busy --json names no container"; exit 1; }
            screen=$(podman exec --user root "$container" tmux -S /run/porelo-tmux/tmux capture-pane -p -S - -t porelo) || { echo "the task's screen could not be read"; exit 1; }
            printf '%s\n' "$screen" | grep -qF 'Paris' && exit 0
            printf 'screen:\n%s\n' "$screen"; exit 1
            """
        When a script runs "porelo task remove busy --force"
        And a script runs "porelo project remove busy --force"
        Then it exits zero
