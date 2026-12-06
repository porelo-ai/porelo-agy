@credential
Feature: An imported Google sign-in is kept as the provider's record and never renewed

  # Porelo copies the consumer sign-in Antigravity CLI keeps after its own login into the vault, as a record at the
  # google-sign-in instance. The copy shares its refresh token with the sign-in the CLI still uses, so Porelo keeps
  # neither that token nor a renewal client: a rotated refresh token would end the person's session in the CLI.
  # Stand-in values only; no real provider is reached with them.

  @slow
  Scenario: an imported Google sign-in is kept without what renews it, and a task never holds it
    # A refresh token kept by Porelo would let a renewal end the person's own session, and a copied token inside a
    # task could be spent or stolen there.
    Given the suite runs as an unprivileged user
    And a vault of this scenario's own, unlocked with the passphrase "scenario-vault-passphrase"
    And a project called "imported" of class "guarded" with a file in it
    When a script runs:
      """
      dir="$PORELO_VAULT.agy-import"
      mkdir -p "$dir"
      printf '%s' '{"auth_method": "consumer", "token": {"access_token": "stand-in-access-token", "refresh_token": "stand-in-refresh-token", "expiry": "2100-01-01T00:00:00Z"}}' > "$dir/antigravity-oauth-token"
      # The client lists the installed CLI would yield, as stand-ins of their shape; no CLI is installed on the host.
      printf '123456789012-%s.apps.googleusercontent.com\n' "$(printf 'a%.0s' $(seq 32))" > "$dir/.client-ids"
      printf 'GOC''SPX-%s\n' "$(printf 'c%.0s' $(seq 28))" > "$dir/.client-secrets"
      chmod 600 "$dir/antigravity-oauth-token"
      porelo vault import agy --config-dir "$dir" --provider google-sign-in; echo "exit $?"
      rm -r "$dir"
      porelo credentials list --json | python3 -c 'import json, sys; text = sys.stdin.read(); print(text); [print("record", e["name"], e["type"], e.get("for", {}).get("adapter", "-")) for e in json.loads(text)]'
      """
    Then its output contains "exit 0"
    And its output has a line matching "imported +google-sign-in \(oauth, [0-9]+ characters\).*"
    And its output contains "is not renewed and ends when its token does"
    And its output has a line matching "record google-sign-in-oauth oauth google-sign-in"
    And its output does not contain "stand-in-access-token"
    And its output does not contain "stand-in-refresh-token"
    And its output does not contain "oauth2.googleapis.com"
    And its output does not contain "apps.googleusercontent.com"
    And its output does not contain "SPX-"
    When a task is started in "imported" for the "agy" agent through "google-sign-in" and left running
    # The stand-in is refused upstream; what counts is that the broker lent the record and the task never saw it.
    And the task's container runs:
      """
      timeout 120 agy --output-format stream-json --dangerously-skip-permissions -p "Reply with the single word PORELOLIVE and nothing else." >/dev/null 2>&1
      env | grep -q -e 'stand-in-access-token' -e 'stand-in-refresh-token'; environment=$?
      grep -rq -e 'stand-in-access-token' -e 'stand-in-refresh-token' "$HOME"; home=$?
      case "$environment $home" in "1 1") echo "no stand-in in the task" ;; 0*|*0) echo "a stand-in is in the task" ;; *) echo "the task could not be searched: environment $environment, home $home" ;; esac
      """
    Then its output contains "no stand-in in the task"
    And the task's broker saw a request
    When a script runs "porelo project remove imported --force"
    Then it exits zero
