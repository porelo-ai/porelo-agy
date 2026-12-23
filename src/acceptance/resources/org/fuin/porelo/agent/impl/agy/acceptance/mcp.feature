@credential
Feature: A task reaches an outside MCP server through Porelo's gateway

    Porelo hands the adapter the servers a task may use, and the adapter names them in the file Antigravity CLI reads. This
    proves at the pinned version that Antigravity CLI reads that file: it asks for the tool list and calls a tool.

    Background:
        Given the suite runs as an unprivileged user
        And the environment variable "GEMINI_API_KEY" is set
        And the environment variable "PORELO_E2E_MODEL" is set

    @slow
    Scenario: the agent lists and calls a server's tool with the task's token, never the server's key
        Given a vault of this scenario's own, unlocked with the passphrase "scenario-vault-passphrase"
        And the vault holds the value of "GEMINI_API_KEY" as "google" of kind "api-key"
        And a stand-in MCP server "search" of revision "2025-11-25" with the tools "alpha_word"
        And a script runs:
            """
            set -eu
            servers="$HOME/porelo-stub-mcp-server/servers"
            destinations="${XDG_DATA_HOME:-$HOME/.local/share}/porelo/destinations"
            mkdir -p "$destinations"
            printf '%s\n' 'name: acceptance-mcp' 'kind: mcp' "upstream: $(cat "$servers/search.url")" \
                'auth_header: Authorization' 'auth_prefix: "Bearer "' > "$destinations/acceptance-mcp.yaml"
            porelo vault put search < "$servers/search.key"
            """
        And it exits zero
        And a project called "outside" of class "guarded" whose project file also says:
            """
            mcp_servers:
              search: acceptance-mcp
            tools:
              search:
                tools: [alpha_word]
            """
        When a script runs "timeout 300 porelo task start asks --project outside --repository outside --agent agy --provider google --model ${PORELO_E2E_MODEL} --prompt 'Call the MCP tool alpha_word of the server search once and answer with the text it returns, nothing else.'"
        Then it exits zero
        And every request at the stand-in MCP server "search" carried its key
        And the stand-in MCP servers received no request at another address
        # Judged by what the gateway saw, never by the words the model answers.
        When a script runs:
            """
            set -u
            container=$(porelo task status asks --json | python3 -c 'import json, sys; print(json.load(sys.stdin)["container"])') || { echo "task status asks --json names no container"; exit 1; }
            journal=$(find "${XDG_STATE_HOME:-$HOME/.local/state}/porelo" "${XDG_RUNTIME_DIR:-/run/user/$(id -u)}/porelo" -path "*$container*" -name mcp-calls.jsonl 2>/dev/null | head -n 1)
            [ -n "$journal" ] || { echo "the gateway wrote no mcp-calls.jsonl for container '$container'"; exit 1; }
            cat "$journal"
            python3 - "$journal" <<'PY' || exit 1
            import json, sys
            lines = [json.loads(line) for line in open(sys.argv[1])]
            listed = [l for l in lines if l["server"] == "search" and l["event"] == "list" and "alpha_word" in l["digests"]]
            called = [l for l in lines if l["server"] == "search" and l["event"] == "call" and l["tool"] == "alpha_word"]
            print("lists", len(listed), "calls", len(called))
            sys.exit(0 if listed and called else 1)
            PY
            # The token must be found where the adapter wrote it, or finding no key would prove nothing.
            copy=$(mktemp -d) || exit 1
            trap 'rm -rf "$copy"' EXIT
            podman cp "$container:/home/agent" "$copy/settings" || { echo "nothing to copy from container '$container'"; exit 1; }
            podman inspect --format '{{range .Config.Env}}{{println .}}{{end}}' "$container" > "$copy/env" || exit 1
            sed -n 's/^PORELO_TOKEN_SEARCH=//p' "$copy/env" > "$copy/token"
            [ -s "$copy/token" ] || { echo "the task holds no token for search"; exit 1; }
            tokens=$(grep -rlFf "$copy/token" "$copy/settings" | wc -l)
            keys=$(grep -rlFf "$HOME/porelo-stub-mcp-server/servers/search.key" "$copy/settings" "$copy/env" | wc -l)
            logs=$(porelo task logs asks task.log | grep -cFf "$copy/token")
            echo "files with the task's token: $tokens, with the server's key: $keys, log lines with the token: $logs"
            [ "$tokens" -gt 0 ] && [ "$keys" -eq 0 ] && [ "$logs" -eq 0 ]
            """
        Then it exits zero
        When a script runs "rm -f \"${XDG_DATA_HOME:-$HOME/.local/share}/porelo/destinations/acceptance-mcp.yaml\"; porelo project remove outside --force"
        Then it exits zero
