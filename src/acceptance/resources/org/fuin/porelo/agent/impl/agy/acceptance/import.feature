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
      # The form of a CLI before 1.6.0 is refused; the same sign-in in the present form is then taken.
      porelo vault import agy --config-dir "$dir" --provider google-sign-in; echo "older exit $?"
      echo "older stored $(porelo credentials list --json | grep -c google-sign-in)"
      mv "$dir/antigravity-oauth-token" "$dir/antigravity-oauth-token-unified"
      : > "$dir/antigravity-oauth-token-unified-session"
      chmod 600 "$dir/antigravity-oauth-token-unified"
      porelo vault import agy --config-dir "$dir" --provider google-sign-in; echo "exit $?"
      rm -r "$dir"
      porelo credentials list --json | python3 -c 'import json, sys; text = sys.stdin.read(); print(text); [print("record", e["name"], e["type"], e.get("for", {}).get("adapter", "-")) for e in json.loads(text)]'
      """
    Then it exits zero
    And its output contains "exit 0"
    And its output contains "comes from an older Antigravity CLI"
    And its output does not contain "older exit 0"
    And its output has a line matching "older stored 0"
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
    # The CLI's own sign-in, made in the task's image without a network against a stand-in for Google, so a pinned CLI
    # that writes its sign-in elsewhere or otherwise is seen here; a hand-written file would go on passing.
    When a script runs:
      """
      dir="$PORELO_VAULT.agy-cli"
      mkdir -p -m 700 "$dir"
      openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 2 -subj /CN=stand-in -addext 'subjectAltName=DNS:*.googleapis.com' -keyout "$dir/key.pem" -out "$dir/cert.pem" 2>/dev/null || { echo "no certificate for the stand-in"; exit 1; }
      cat > "$dir/sign-in.py" <<'PY'
      import fcntl, http.server, json, os, pty, pwd, re, select, shutil, ssl, struct, sys, termios, threading, time

      PLAN = {"currentTier": {"id": "free-tier", "name": "Free"}, "paidTier": {"id": "stand-in-plan", "name": "Stand-in plan"},
              "allowedTiers": [{"id": "free-tier", "name": "Free", "isDefault": True}], "cloudaicompanionProject": "stand-in"}
      ANSWERS = {"/token": {"access_token": "access-token-from-the-cli", "refresh_token": "refresh-token-from-the-cli", "expires_in": 3599,
                            "token_type": "Bearer", "id_token": "e30.e30.e30"},
                 "/oauth2/v2/userinfo": {"id": "1", "email": "person@example.org", "verified_email": True, "name": "Person"},
                 "/v1internal:loadCodeAssist": PLAN}


      class Google(http.server.BaseHTTPRequestHandler):
          def answer(self):
              self.rfile.read(int(self.headers.get("content-length") or 0))
              body = json.dumps(ANSWERS.get(self.path.split("?")[0], {})).encode()
              self.send_response(200)
              self.send_header("content-type", "application/json")
              self.send_header("content-length", str(len(body)))
              self.end_headers()
              self.wfile.write(body)

          do_GET = do_POST = answer

          def log_message(self, *args):
              pass


      context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
      context.load_cert_chain("/out/cert.pem", "/out/key.pem")
      server = http.server.ThreadingHTTPServer(("127.0.0.1", 443), Google)
      server.socket = context.wrap_socket(server.socket, server_side=True)
      shutil.copy("/out/cert.pem", "/tmp/cert.pem")
      os.chmod("/tmp/cert.pem", 0o644)
      agent = pwd.getpwnam("agent")
      child, terminal = pty.fork()
      if child == 0:
          os.initgroups("agent", agent.pw_gid)
          os.setgid(agent.pw_gid)
          os.setuid(agent.pw_uid)
          os.chdir("/tmp")
          os.execve("/usr/local/lib/agy/antigravity", ["antigravity"], {"HOME": agent.pw_dir, "PATH": "/usr/bin:/bin", "TERM": "xterm-256color",
                                                                        "SSL_CERT_FILE": "/tmp/cert.pem"})
      # Tall enough that the CLI shows its whole sign-in page.
      fcntl.ioctl(terminal, termios.TIOCSWINSZ, struct.pack("HHHH", 60, 200, 0, 0))
      threading.Thread(target=server.serve_forever, daemon=True).start()
      screen = ""


      def until(*texts):
          global screen
          end = time.time() + 60
          while time.time() < end:
              if select.select([terminal], [], [], 1)[0]:
                  try:
                      screen += os.read(terminal, 65536).decode(errors="replace")
                  except OSError:
                      break
              plain = re.sub(r"\x1b(\[[0-9;?<>=]*[ -/]*[@-~]|\][^\x07\x1b]*(\x07|\x1b\\)?|.)", "", screen)
              for text in texts:
                  if text in plain:
                      screen = ""
                      time.sleep(1)
                      return text
          sys.exit("the CLI never showed any of %s, but: %s" % (texts, " | ".join(plain.split())[-800:]))


      def enter(text=""):
          os.write(terminal, text.encode())
          time.sleep(1)
          os.write(terminal, b"\r")


      until("Select login method")
      enter()
      until("authorization code below")
      enter("4/stand-in-code")
      if until("Other plan options", "[Next]") != "[Next]":
          enter()
          until("[Next]")
      shutil.copytree(agent.pw_dir + "/.gemini/antigravity-cli", "/out/config", ignore=shutil.ignore_patterns("builtin", "log", "crashes"))
      print("the CLI signed in")
      PY
      image=$(podman ps --filter name=porelo-imported_ --format '{{.ImageID}}' | head -1)
      hosts=; for host in oauth2 www cloudcode-pa daily-cloudcode-pa businessaicode people; do hosts="$hosts --add-host $host.googleapis.com:127.0.0.1"; done
      podman run --timeout 280 --rm --log-driver none --network none --user root $hosts -v "$dir:/out:Z" --entrypoint python3 "$image" -I /out/sign-in.py || { echo "the CLI's own sign-in failed"; rm -r "$dir"; exit 1; }
      printf '123456789012-%s.apps.googleusercontent.com\n' "$(printf 'a%.0s' $(seq 32))" > "$dir/config/.client-ids"
      printf 'GOC''SPX-%s\n' "$(printf 'c%.0s' $(seq 28))" > "$dir/config/.client-secrets"
      porelo vault import agy --config-dir "$dir/config" --provider google-sign-in; echo "exit $?"
      rm -r "$dir"
      """
    Then it exits zero
    And its output contains "the CLI signed in"
    And its output contains "exit 0"
    # The length of the token the stand-in gave to the CLI, which is not that of the hand-written one.
    And its output contains "(oauth, 25 characters)"
    And its output does not contain "access-token-from-the-cli"
    When a script runs "porelo project remove imported --force"
    Then it exits zero
