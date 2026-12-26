# Building

Build with GraalVM and `./mvnw -U -B -s settings.xml verify`. The native executable and Debian/RPM
packages are built by `./mvnw -U -B -s settings.xml -Pnative,dist verify` and require
`porelo (>= 0.5.1~snapshot.718)`. Main dependencies are the latest published Porelo agent API and
wire snapshot selected by the imported BOM, and `porelo-contracts-base` at the version `porelo.contracts.version` names; no Porelo implementation checkout is required.

**The packages are for the machine that builds them**: `amd64` and `x86_64` on x86-64, `arm64` and `aarch64` on
arm64, each with the download and digest of its own architecture; on any other the build fails. The Build makes both,
installs the arm64 ones beside Porelo's in its `arm64` job, and publishes the two together or neither. The acceptance
suites run on x86-64. The arm64 bill is published as `porelo-agent-agy-arm64.cdx.json`.

**A release whose upload broke off is finished by *Re-run failed jobs* of its own run on GitHub**, which GitHub allows
for 30 days and only while it keeps that run's artifacts. The job asks for each package whether the channel holds it, and uploads only those it
lacks, with the bytes that run built. *Re-run all jobs* builds other bytes: a release that is published in part then
refuses them, since a published package is never replaced. A release that is published whole is refused too.

## Building in a task

The root `porelo.yml` drafts the build image: pinned Ubuntu and verified GraalVM and shfmt
downloads, with native-linkage and Debian/RPM packaging tools. It contains tools only; egress,
resource limits, agent selection and credentials belong to the project running the task.

Porelo does not read this repository-image declaration yet. A task-build measurement must derive
an equivalent disposable `project.yml` from its exact image block, outside the repository, and
run the applicable Build commands in that task. This demonstrates the declared toolchain, not
automatic repository-image discovery. GitHub checkout/cache/upload actions and `jdk --github`
are runner-specific: use a commit-scoped handover checkout, the image's pinned JDK and local
package inspection instead. No Maven verification or shared check is exempted.

## Acceptance, as a person at a terminal: Google sign-in

To verify the Google sign-in path end to end with a dedicated Google AI account on a test machine
(about 3 minutes once the login image is built):

1. Open an interactive shell on the test machine and point `PORELO_VAULT` at a disposable vault file:
   `umask 077 && mkdir -p /tmp/agy-signin && export PORELO_VAULT=/tmp/agy-signin/vault.age`.
2. Initialize and unlock the disposable vault, typing an invented passphrase at each prompt (nothing
   is echoed or placed on a command line): `porelo vault init && porelo vault unlock`.
3. Preview the login without starting a container: `porelo vault login agy --dry-run`.
4. Run `porelo vault login agy`:
   - At `Select login method: > 1. Continue with Google`, press `Enter`.
   - Open the printed `https://accounts.google.com/o/oauth2/auth?...` URL in a browser signed into
     the dedicated Google AI account and approve access; Google redirects to
     `https://antigravity.google/oauth-callback` and displays an authorization code.
   - Paste that authorization code at `authorization code...` in the terminal and press `Enter`.
   - Confirm the plan the CLI then shows with `Enter`.
   - Once the CLI writes `antigravity-oauth-token-unified` and its session file, Porelo collects the sign-in,
     `.client-ids` and `.client-secrets`, picks the client that renews the sign-in, stores it in the
     encrypted vault and removes the login container
     automatically.
5. Verify with `porelo vault list` that `google-sign-in` (`oauth`) is stored with `client_id`,
   `expires_at` and `token_url`.
6. Run a signed-in task in `default`:
   `porelo task start check -p default -r default --agent agy --clearance deny -P "Reply with the single word PORELOOAUTH and nothing else."`
   and verify that the response contains `PORELOOAUTH`, that `.gemini/antigravity-cli/antigravity-oauth-token-unified` in the agent's home
   in `porelo-default-check` holds only the `porelo_pt_` phantom token and `2099-01-01T00:00:00Z`,
   and that no refresh token, ID token, `.client-ids` or `.client-secrets` file exists in `.gemini/antigravity-cli` in the agent's home.
7. Remove the task and disposable vault:
   `porelo task remove porelo-default-check --force && porelo vault lock && rm -rf /tmp/agy-signin`.

