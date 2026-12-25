# Antigravity CLI adapter in detail

## The package

- **The adapter is discovered through Porelo's published agent protocol.** Its package supplies the adapter
  executable and bill of materials.
- **A task image downloads the pinned Antigravity CLI archive** and verifies its digest before extraction.

## What the agent describes

`adapter describe`, in `/usr/libexec/porelo/adapters/agy/`, answers what Porelo asks of every adapter: the service
`agent` on the contract Agent 8.1, the functions it serves and the kinds of credential it takes, `oauth` and
`api-key`. Porelo calls no function the describe leaves out, and refuses an agent describing another major of the
contract.

## The Google sign-in

- **Google sign-in (`google-sign-in`) is the default provider.** `porelo vault login agy` runs the CLI's
  attended login; `--dry-run` previews it.
- **The extractor reads the consumer sign-in the CLI uses** from `.gemini/antigravity-cli` in the home:
  `antigravity-oauth-token-unified` while `antigravity-oauth-token-unified-session` lies beside it. It collects every OAuth client ID and secret of the installed CLI.
- **A sign-in of an Antigravity CLI before 1.6.0 is not taken**: where `antigravity-oauth-token` is the one in
  use, `porelo vault import agy` and `porelo vault login agy` store nothing and say to sign in again with
  `porelo vault login agy --force`. A task presents every sign-in as the present CLI's, which that one is not.
- **Porelo's login tries them with the fresh sign-in** and keeps the pair that renews it, for encrypted
  host-side renewal.
- **The login wrapper writes `.client-ids` and `.client-secrets` only in the throwaway login container**; it
  writes nothing in a brokered task.
- **`porelo vault import agy --provider google-sign-in` copies the sign-in the CLI holds** as the
  `google-sign-in` record, `oauth`, with its end. Porelo never renews an import: the copy shares its refresh
  token with the CLI's own session, which a renewal would end, so the record keeps neither that token nor a
  renewal client. Import again, or sign in with `porelo vault login agy`, once it ends.

## Signed-in tasks

- **They use the `cloud-code` dialect** through `CLOUD_CODE_URL`.
- **They receive only a phantom access token** in an owner-only `antigravity-oauth-token-unified`, the form
  Antigravity CLI 1.6.0 writes itself, with its empty session file, a far expiry and completed onboarding state.
- **No refresh token, ID token, client secret, account name or plan enters the task profile.**

## The API-key path

- **The `google` API-key provider remains available explicitly.** It uses `GEMINI_API_KEY` and
  `GOOGLE_GEMINI_BASE_URL` with `provider.adds_path: true` and selects Gemini mode in task settings.
- **Both paths use phantom credentials**; the broker keeps the real credential on the host.

## What the task reaches

The firewall refuses:

- `www.googleapis.com`, the CLI's non-inference user-info request;
- `antigravity-unleash.goog`;
- `play.googleapis.com`;
- the self-updater host.

## The task's usage

Porelo's broker sees every request the task sends its provider and every answer, and counts what each answer
reports, with the model and the tools called. It reads no provider's format itself. The adapter declares which
requests generate, and reads each answer with `read-usage`, from what the broker saw, never from the agent's own
output. Antigravity speaks generateContent, to Google's API and to Code Assist alike, whose answers report
input, cache reads, output and reasoning, with no cache writes.
`porelo task status <task>` shows the sums.

## The task profile

- **`.gemini/antigravity-cli` in the agent's home** holds settings, onboarding state and SQLite conversation
  stores.
- **`.gemini/GEMINI.md` in the agent's home** holds Porelo's standing instructions.

## Google's terms

- **Google's terms call it a breach** to use third-party software to access the service with Antigravity's
  sign-in, and say such use may suspend the account.
- **Porelo does not replace the CLI:** the requests are `agy`'s own, and the broker only keeps the token out
  of the container.
- **Whether Google reads that as third-party access is not known.** The API-key path is not touched by it.

Why it works the way it does:
[the decisions](https://github.com/porelo-ai/porelo-agy/blob/main/doc/decisions.md).
