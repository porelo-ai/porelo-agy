# Antigravity CLI adapter in detail

The adapter is discovered through Porelo's published agent protocol. Its package supplies the
adapter executable and bill of materials; a task image downloads the pinned Antigravity CLI archive
and verifies its digest before extraction.

Google sign-in (`google-sign-in`) is the default provider. Run `porelo vault login agy` for the
CLI's attended login, or use `--dry-run` to preview it. The extractor reads the consumer sign-in
from `.gemini/antigravity-cli/antigravity-oauth-token` in the home and collects every OAuth client ID and secret
of the installed CLI; Porelo's login tries them with the fresh sign-in and keeps the pair that renews
it, for encrypted host-side renewal. The login wrapper writes `.client-ids` and `.client-secrets` only in
the throwaway login container; it writes nothing in a brokered task.

Signed-in tasks use the `cloud-code` dialect through `CLOUD_CODE_URL` and receive only a phantom
access token in an owner-only `antigravity-oauth-token`, with a far expiry and completed onboarding
state. No refresh token, ID token or client secret enters the task profile. The firewall refuses
`www.googleapis.com` (the CLI's non-inference user-info request), `antigravity-unleash.goog`,
`play.googleapis.com` and the self-updater host.

The `google` API-key provider remains available explicitly. It uses `GEMINI_API_KEY` and
`GOOGLE_GEMINI_BASE_URL` with `provider.adds_path: true` and selects Gemini mode in task settings.
Both paths use phantom credentials; the broker keeps the real credential on the host.

Task profiles use `.gemini/antigravity-cli` in the agent's home for settings, onboarding state and SQLite
conversation stores, and `.gemini/GEMINI.md` in the agent's home for Porelo's standing instructions.

Why it works the way it does: [the decisions](decisions.md).
