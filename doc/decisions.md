# Decisions

| Subject | What holds | Detail |
|---|---|---|
| Provider boundary | Google sign-in defaults to Cloud Code Assist; API keys use the Gemini dialect | [Provider boundary](#provider-boundary) |
| Upstream artifact | The task image verifies the `antigravity` binary and installs a login-aware `agy` wrapper | [Installation](#installation) |
| Command grammar | Unattended and resumed turns use the declarative flag builder; turn limits are refused | [Commands](#commands) |
| Task-local profile | Phantom-only OAuth state and completed onboarding suppress interactive setup | [Profile](#profile) |
| Terminal state | Measured composer, busy and dialog boundaries gate wake input | [Terminal state](#terminal-state) |
| Wake | A waiting program in the task hands Porelo's line to `agy agentapi`; nothing is typed | [A wake line is handed over, never typed](#a-wake-line-is-handed-over-never-typed) |
| Artifact checks | Shared named-pin calls check and record the fetched CLI component; the weekly job follows the release | [Artifact checks](#artifact-checks) |
| Build boundary | Packages require `porelo >= 0.5.2~snapshot.779`, publish to Artifactory and run acceptance against `GOOGLE_API` | [Build boundary](#build-boundary) |
| Snapshot repositories | The forge's token goes to the forge's registry alone; what it does not hold comes from an anonymous upstream | [Snapshot repositories](#snapshot-repositories) |
| Central's rate limit | The suite comes from the build job's cache, a leg asks nothing anew, and a 429 is retried eight times | [An acceptance leg rides out Central's rate limit](#an-acceptance-leg-rides-out-centrals-rate-limit) |
| Counting subagents | Hooks take a place per running subagent, on the task's model; the record names each start and no end | [Subagents are counted by hooks](#subagents-are-counted-by-hooks) |
| MCP servers | In `mcp_config.json`; a repository's entry of the same name does not replace them | [The MCP servers of a task are named in the agent's own file](#the-mcp-servers-of-a-task-are-named-in-the-agents-own-file) |
| Subagent bound | The CLI holds it, and its shell can start another copy; a hard bound is Porelo's | [Accepted risk: a task's subagent bound is the agent's own](#accepted-risk-a-tasks-subagent-bound-is-the-agents-own) |

## Provider boundary

The adapter defaults to `google-sign-in`, supported by Porelo's published Google sign-in contract
in `porelo >= 0.5.1~snapshot.318`. Its URL broker supports `google-generative-ai` through
`GOOGLE_GEMINI_BASE_URL` and `cloud-code` through `CLOUD_CODE_URL`, both with `adds_path: true`
because the CLI appends the dialect path itself. API keys use `GEMINI_API_KEY`; OAuth uses
`GOOGLE_SIGN_IN_TOKEN` and the task-local phantom token file. The `google` provider remains the
explicit API-key choice.

A sign-in of an Antigravity CLI before 1.6.0, in `antigravity-oauth-token`, is refused with a line that says
to sign in again, and found but reported as one the adapter cannot read. No Google sign-in is taken over by
`porelo vault import`, whichever form it has. The adapter is not told at a task's start which form a
stored sign-in has and gives every task the present CLI's, so the older one would be presented to Google as
something it is not. **Accepted risk:** a record stored from the older form before that refusal is still given
out so, until its owner signs in again; closing it needs Porelo to pass the form on.

`AgyCredentialExtractor` verifies that the configuration directory and every file it reads are
regular and contain no symbolic links along their path, reads the token file the CLI itself uses
(`antigravity-oauth-token-unified` while `antigravity-oauth-token-unified-session` lies beside it) of at most one mebibyte, validates the consumer access and refresh tokens and converts its ISO-8601 expiry to
epoch milliseconds. It collects every client ID and every client secret from `.client-ids` and
`.client-secrets` first, then a profile-local `antigravity` binary, then
the installed `/usr/local/lib/agy/antigravity`; a single `.client-id` or `.client-secret` from an older image is
ignored. The candidate files are limited to 4096 bytes and every line must be a whole id or secret;
a binary is scanned whole, whatever its size, through one 8 KiB buffer, keeping a value split across
chunk boundaries whole and once. `AgyCredentialExtractor` calls the two classes that do the work:
`AgyConsumerSignIn` reads the token file, `AgyOAuthClientScanner` the candidate files and binaries. Candidates are kept distinct in the binary's order, and more than eight of one kind is refused.
A present invalid candidate file fails closed. Diagnostics never include credential contents or parser
causes. The host receives the refresh token, expiry, token URL and the two candidate lists
(`clientIdCandidates`, `clientSecretCandidates`); Porelo's login tries each id with each secret once
with the fresh refresh token and stores the pair that renews it. This adapter-specific extraction
differs from the single-CLI baseline because Google's consumer renewal requires the installed client's
ID and secret as well as the person's refresh token.

The CLI holds several OAuth clients and chooses one by sign-in kind in its code: the client IDs differ
in their number of leading digits, and nothing in the strings' order or neighborhood pairs an id with
its secret. Reading the pairing from the machine code would tie the adapter to one processor architecture and
one compiler's code shape, so the pair is picked live at login instead.

The login-only plaintext collection window is an accepted exposure: the wrapper creates owner-only
`.client-ids` and `.client-secrets` files beside the CLI's login file so the host can collect and
encrypt the picked pair before deleting the temporary host directory and login container. Runtime-backed
collection that avoids plaintext filesystem copies would remove the need for this window. Signed-in
tasks never receive either renewal secret.

## Installation

Antigravity CLI publishes `agy_cli_linux_x64.tar.gz` and `agy_cli_linux_arm64.tar.gz` on GitHub Releases, each with a
publisher SHA-256 digest, the x86-64 one matching its Google Cloud Storage manifest. Each package names the build of
its own architecture; the pom holds the address and digest of both. Each archive contains a single binary named
`antigravity`, statically linked on x86-64. The definition verifies the archive digest and member list before
installing `/usr/local/lib/agy/antigravity` and a mode `0755` POSIX shell wrapper at `/usr/local/bin/agy`, both
root's, so the agent in a task cannot replace what the next start runs. With neither broker URL set and no
`/run/porelo`, the wrapper uses `set -eu`, `umask 077`, removes any preexisting `.client-id`, `.client-secret`,
`.client-ids` and `.client-secrets`, and writes every matching client ID and client secret with `set -C`
(`noclobber`); when `grep` finds none of either, it stops the wrapper before the CLI runs. In a task it immediately
executes the CLI without writing files. The image sets `AGY_CLI_DISABLE_AUTO_UPDATE=true` to disable the background
self-updater, and refuses `antigravity-cli-auto-updater-974169037036.us-central1.run.app`, `play.googleapis.com`,
`www.googleapis.com` and `antigravity-unleash.goog` at the network boundary. The signed-in CLI's user-info request to
`www.googleapis.com` tolerates that refusal and proceeds through Cloud Code Assist.

## Commands

Antigravity CLI uses `-p` for unattended work, `--conversation` to resume a recorded session,
`--model` for model selection, and `--output-format stream-json` for structured turn output. It has no
flag for verbose output and exits with 2 on one it does not know, so the definition names none.
The sandboxed launch passes `--dangerously-skip-permissions` rather than `--mode auto`, because
`--mode auto` emits a warning on API-key and standard accounts while `--dangerously-skip-permissions`
combined with `"toolPermission": "always-proceed"` suppresses tool and command confirmation prompts.
The CLI has no `--max-turns` flag, so a requested turn limit is refused rather than silently ignored.

## Artifact checks

The shared pin command checks the archive of the architecture built for against its GitHub release asset digest, by
the pin `agy` on x86-64 and `agy-arm64` on arm64. The fetched-CLI recorder records the definition's one artifact as
`agy` in the bill of materials. It is a Maven plugin dependency only, never a dependency of the adapter or its tests.
The package checks read the actual generated bill and require the fetched component, its built version, checked
digest, download URL and fetched-at-image-build provenance.

The weekly job "Follow Antigravity CLI" in `update.yml` follows the release through the same named pin. It takes the
newest release once it is three days old (`porelo.release.min-age`), pins its version with the address and digest
GitHub publishes for `agy_cli_linux_x64.tar.gz` and `agy_cli_linux_arm64.tar.gz`, or nothing when one is missing, and
proposes it in a pull request only after the unit suite, the pin check, the packages, the bill comparison and both
acceptance legs on the candidate packages, all on x86-64; the request's Build covers arm64. It stops, opens a request
that says why and merges nothing when a gate fails, the key `GOOGLE_API` is empty, the major version moved or upstream
points below the pin. A week with nothing to take still checks the pinned digest.

**The same job checks that a release still holds the OAuth clients a sign-in collects.** The legs sign in with an API
key, so a release that moved the client IDs or secrets would pass them and sign nobody in. The job downloads the
release for both architectures, each checked against its pinned digest, and `SignInClientsCheck` searches both with
the host's patterns, `AgyOAuthClientScanner`'s; it reads the programs, never starts them, and prints how many clients
it found, never a value. The login itself searches with two `grep` patterns in `agy.yaml`, and
`AgyLoginWrapperTest` holds both pairs to find the same clients in one file. No Build downloads the CLI for this,
since only the update job changes the pin.

An update merges itself once it is green. The run opens its request with a one-hour token of the GitHub App
`porelo-update`, so the request's Build runs, and sets it to merge; GitHub squashes it onto `main` when the checks
*Build and provider-independent checks* and *Build and provider-independent checks on arm64* are green, and the push
that makes publishes Antigravity CLI. A red request stays open, and one the run stopped is never set to merge: its
text says why. A request left behind by another push waits; the next run on the same version opens a fresh one, while a newer version
gets a request of its own and leaves the older one open.

**The pinned Ubuntu packages move the same way, once a day.** `packages.yml` resolves
`packages/ubuntu-24.04.list` and, on an arm64 runner, `packages/ubuntu-24.04-arm64.list` anew from the root
packages in the `.roots` file beside each and opens a request only for a list that installs in a fresh container. It and `package-list.sh` are copies of porelo-buildtools'
master, changed there first; `check-shared` refuses a copy that differs. Merging a package request starts no
Build on `main` and publishes nothing.

Switched on in this order:

1. The GitHub App `porelo-update` is installed on this repository, and the organization secrets
   `PORELO_UPDATE_APP_ID` and `PORELO_UPDATE_APP_PRIVATE_KEY` are available to it. Without them both jobs stop
   red.
2. *Settings > General*: auto-merge and squash merging are allowed.
3. A ruleset on `main` requires the status checks *Build and provider-independent checks* and *Build and
   provider-independent checks on arm64* and branches to be up to date, with squash as the only merge method, no
   required review and a bypass for whoever pushes to `main` directly, not for the app. Without that rule the package job stops red, and so does an update that would
   merge itself; the request stays open. Both ask only whether some check is required:
   with the arm64 one missing from the rule, a request whose arm64 job is red merges, and `main` publishes
   neither architecture. A request the Build ignores, of documents or of `.github/` alone,
   never gets that check and is merged by somebody with the bypass. A ruleset of the organization that asks
   for a review exempts the app.
4. *Propose the pinned Ubuntu packages* is dispatched once, and its request is watched until it has merged
   itself.
5. The repository variable `PORELO_UPDATE_AUTO_MERGE` is `true`. Until then an agent update waits for a person
   to merge it, and the run says so.

## Profile

The image links `.gemini/GEMINI.md` in the agent's home to `/run/porelo/guide/README.md`, which Antigravity
CLI loads into its `<user_rules>` system prompt when the guide is mounted and ignores cleanly when
absent.

For a brokered task, `AgyContainerSetup` validates the endpoint, task token, credential type and workspace path,
refusing a missing endpoint/token pair, unsafe URL/token characters, or a relative/root workspace
without echoing secret values. For `api-key` it writes `.gemini/antigravity-cli/settings.json` in the agent's home (mode
`0600`) with `"modelProvider": "gemini"`, `"model": "Gemini 3.6 Flash (Low)"`,
`"toolPermission": "always-proceed"`, `"artifactReviewPolicy": "always-proceed"`,
`"enableTelemetry": false` and `"trustedWorkspaces"` scoped to the normalized task workspace,
alongside `.gemini/antigravity-cli/cache/onboarding.json` in the agent's home with onboarding flags set to
`true` so interactive first-run wizards and workspace-trust dialogs never block startup, and tasks
started without an explicit `--model` flag default to a free-tier model rather than a zero-quota Pro
model.

For `oauth`, settings omit `modelProvider` and `model` so the CLI uses Cloud Code Assist. The
owner-only `antigravity-oauth-token-unified` contains only `auth_method: consumer`, `unified: true`,
the phantom access token, `token_type: Bearer` and `expiry: 2099-01-01T00:00:00Z`; it contains no refresh
token, ID token, client secret, account name or plan. The empty `antigravity-oauth-token-unified-session`
beside it makes the CLI use it. This is the form the CLI writes after its own sign-in; given the older
`antigravity-oauth-token`, it leaves out of its requests which kind of account signed in. Alongside the same onboarding cache, non-secret `jetski_state.pbtxt`
completes welcome, usage mode, agent configuration, workspace selection and migrations 3, 4 and 5.
A shell with neither endpoint nor token receives no setup files.

## Terminal state

The composer footer `? for shortcuts` establishes startup readiness; it goes once a person has typed something. During
a working turn the composer remains visible while the footer switches to `esc to cancel`; a wake
requires the composer and excludes `esc to cancel` together with interactive confirmation or
selection footers (`enter Confirm · esc Exit` and `enter Select · esc Cancel`).
Waiting rules cover the measured workspace-trust (`enter Confirm · esc Exit`) and question
(`enter Select · esc Cancel`) footers in the last five lines of the terminal.

## A wake line is handed over, never typed

Porelo wakes an agent at rest with one fixed line. Typed into the console, that line joined whatever a person had
half written there, and its Enter sent both. So the definition names `session.wake_command`, which Porelo runs in the
container as the agent's user, and nothing is typed.

**The way in is the CLI's own `agy agentapi send-message`, and only a command the model runs can use it**: the CLI gives
its address and token to those alone, not to a hook, an MCP server or a command Porelo starts. So a hook has the model start
`porelo-wake.py wait` once per window; that program detaches and waits on a socket in the agent's home without
calling the model. Porelo's command gives it the line, and it passes the line on. It ends with its CLI.
The token stays in its environment and is written nowhere.

**A line counts as handed over only when it goes to the conversation the window shows.** The hook notes the conversation at
each prompt; the window's own is the one whose presence lock the CLI holds. Where the two differ, as after `/clear`, the
command fails and nothing is sent, since the CLI would take the line and start no turn. They are compared again after
sending, so a `/clear` in between, like an answer that comes too late, sends the line a second time rather than losing it.

**So a message waits for the person's next prompt after a start and after `/clear`**: no hook runs before one. A task
started with an opening text has had its first.

Measured on 1.6.4 with a stand-in for the model: at rest the line starts a turn, a two-line draft stays, at work the
line is taken in the running turn, and an unattended run is left alone. **The price** is two to three more model
calls per window and one visible row `Ran (python3 ...)`. It rests on the model running the command it is told to: one that does
not is asked again at each turn's end, once per turn, and the message waits. After Esc the CLI keeps the cancelled request in its
history without saying so, so a model may take it up again with the next line, a typed one too.

The script needs `python3` in the task's image, which Porelo installs where the base has a package manager; without it the
command fails and a message waits for the person.

## Last message

A finished unattended run answers its text from the `result` record of a successful run, field
`result.response`. In 1.4.5 a reply streams as `agent_response` records of `text_delta` pieces, and
the piece closing a step may be a bare newline. A short reply can stand whole in its closing piece,
as the last one of the recorded run does, but a longer one does not, so no streamed record holds a
reply for sure; the result's `response` holds every reply of the run joined. The answer is therefore
all replies, ending in the last, rather than the last alone; tool output stays out. A run that ends
without a successful result, failed or cut off, answers nothing. The declaration holds no screen
rule.

## Build boundary

The Java and resource layout follows the existing adapters: a small `YamlAgent` subclass, a
stateless JSON formatter and container setup, service registration and a null-marked main package.
The setup and extractor consume only the published agent contract; provider upstreams, headers,
vault storage and renewal requests remain outside the adapter.

Both packages require `porelo >= 0.5.2~snapshot.779`, the first that speaks Agent 8.2; it carries the `google-sign-in` provider and `cloud-code`
dialect alongside API-key URL brokering and structured conversation-ID extraction. CI publishes `porelo-agent-agy`
(`.deb`, `.rpm` and `.cdx.json`) for x86-64 and arm64, both or neither, to Artifactory using the shared
curl helper (the agent adapters' copy of porelo's) with
the token on standard input, so neither `set -x` nor a process listing shows it. Each attempt is bounded by
`--connect-timeout` and `--max-time`; no answer, an answer cut off midway, a 5xx, a 408 or a 429 is tried again by the
pinned rule's pauses, or after the `Retry-After` Artifactory names, and any other refusal ends the step at once. A 404
is a refusal too, except where a read of an index takes it as "not there yet". A refusal prints Artifactory's status,
the message of its error body and its `Retry-After` beside the step's own words, never the token. The workflow verifies
that the Debian index of each architecture lists the built package, and runs the acceptance suite on x86-64
Ubuntu and Fedora with `GOOGLE_API` and `gemini-3.6-flash-low`.

## Snapshot repositories

`settings.xml` reads snapshots through one of three profiles, the same as in `porelo-claude-code`, `porelo-pi` and
`porelo-omp`: `standard` (Central's snapshots, under the id `central.sonatype.snapshots`, asked only for
`org.fuin.porelo`) wherever the filter's switch in `.mvn/maven.config` and its file in `.mvn/rrf/` are, on a forge
too, `forge` where `MAVEN_SNAPSHOTS_URL` does, read with the forge's read-only token under the server id
`porelo-forge`, and `upstream` where `MAVEN_UPSTREAM_SNAPSHOTS_URL` names where the Porelo snapshots a forge's
registry does not hold come from. On a forge Sonatype is so asked beside its registry: on the local Forgejo a newer
snapshot of `main` on Sonatype can shadow one the forge published from a branch, and a forge that cannot reach
Sonatype waits on it; on GitHub the forge's repository is Sonatype itself and unfiltered. Accepted with the filter, by
the coordinator on 2026-11-12. The upstream repository's id has no `<server>`, so no token is sent there;
porelo-release's `check-upstream-snapshots` fails when any repository other than the forge's would get its credential. A tag's build
passes `-P!standard,!forge,!upstream`, so a release reads no snapshot repository; a tag's run on GitHub proves that
list.

Measured from an empty local repository, with `MAVEN_SNAPSHOTS_URL` naming a repository without Porelo's snapshots:
the build resolves them from `porelo-upstream-snapshots` with `MAVEN_UPSTREAM_SNAPSHOTS_URL` set, and fails without it
and with `-P!standard,!forge,!upstream`.

**Accepted risk:** for one snapshot version Maven takes the newest timestamp over every repository it reads, so where
the forge and upstream hold the same version, upstream's can win. Nothing here builds against a snapshot it publishes
itself; a forge that does would name only what it lacks upstream, or mirror upstream itself.

## An acceptance leg rides out Central's rate limit

**A leg failed on HTTP 429 from Maven Central** while its Cucumber half, run by Maven on the runner,
fetched the suite's dependencies. Three things answer it:

- **The build job resolves the suite** (`-Pacceptance`, Failsafe loaded, no test run) before it saves
  the Maven cache that both legs restore, so each artifact is fetched once per run, not once per leg.
- **A leg runs Maven without `-U`.** The build job of the same run asked for everything anew; a leg
  asking again would send the metadata of every version range the suite's dependencies declare, such
  as the range in a BouncyCastle pom, to Central once more.
- **A 429 is retried eight times**, `aether.connector.http.retryHandler.count=8` in `.mvn/jvm.config`.
  Measured on Maven 3.9.15 (resolver 1.9.27) against a stand-in repository answering 429: by default the
  resolver retries a 429 three times, waiting 5, 10 and 15 seconds, and fails on the fourth; a
  `Retry-After` of one second was waited instead; with the count at 8, read from `.mvn/jvm.config`,
  five 429s in a row passed after waits of 5 to 25 seconds. Computed from that 5-second step, eight
  retries wait up to 180 seconds for one request, and an artifact and its checksum are two requests.

**What it costs:** the count holds for every Maven call of the repository, local and CI, not only a
leg's. A request Central refuses for longer than three minutes still fails the build, now after a wait
instead of at once. How a long `Retry-After` is bounded was not measured.

## Subagents are counted by hooks

Antigravity CLI has no setting that counts subagents. `AgyContainerSetup` therefore writes hooks, measured on 1.6.0:

- **At 0** a `PreToolUse` hook denies every tool that starts or manages one.
- **Above 0** the script `porelo-subagents.sh` takes a place before `invoke_subagent`, and denies the start with a
  reason when none is free; the agent then waits and starts it again. `run_workflow`, `browser_subagent` and
  `define_subagent` stay denied, since what they start was not measured.
- **A place is a directory**, taken by the `mkdir` that makes it: hooks do run at the same moment, and a lock held by
  a hook cut off at its timeout would let every later start through.
- **A place is freed** by the subagent's `Stop` once it is fully idle, by a start that failed, and by a kill, which
  sends no `Stop`. A message to one that has ended runs it again, so it takes a place or is denied, and one that failed
  gives it back.
- **The count belongs to one start of the CLI**, its process and start time, so a run that was cut off holds nothing.
- **A subagent starts none of its own and manages no other**: both are denied to any conversation but the first.
- **Not measured:** whether a subagent that ends by a provider error or a cancelled turn sends a `Stop`. If not, its
  place stays taken until the CLI starts again: fewer run, never more.

**A subagent uses the task's model.** `invoke_subagent` has an argument `Model` by which the agent can choose another;
the hook sets it to `inherit`, the caller's.

**The task's record names each subagent by its role when it started, and no end.** The stream names a start only; the
end and the subagent's own tool calls are nowhere in it. Their tokens are in the task's usage, which counts every
request.

**What would change it:** a CLI setting that counts subagents, or a stream that names their end.

## Accepted risk: a task's subagent bound is the agent's own

The number a task allows is held by the hooks above, inside the CLI.

**The exposure:** the agent has a shell and can start another copy of the CLI, whose subagents are counted apart, and it
can change its own hooks and the count. The CLI lets a call through when a hook fails or runs into its timeout. Its skills are not switched off: nothing
measured at the pin hides them, and it reads one with `read_file`.

**Why it stays:** the container, not the CLI, is the boundary of a task, and a bound the agent cannot leave is Porelo's own to set, outside this repository.

**What would change it:** a CLI setting that reaches its internal choice of allowed subagents, which would replace the
hook, or a bound Porelo enforces from outside the agent.

## The MCP servers of a task are named in the agent's own file

Porelo hands the adapter the MCP servers a task may use, each with a name, the gateway's address and the task's own
token for it. The adapter writes them into `mcp_config.json` in the CLI's configuration directory, each with the
address and the token as an `Authorization` header. The address is the same for all; the token alone says which
server is meant. The server's real key never reaches the task. A file that names a server is readable by the agent
alone, and a task without servers gets exactly the files it got before.

It is written for a task without a model provider too. `--dangerously-skip-permissions`, which Porelo passes,
covers MCP tools: no question came before a call, so no permission per server is written.

Measured on the pinned 1.6.0 with two servers at one address: it sent each server its own token, read both tool
lists and called a tool of each. The tool lists are read at the start, before the first model answer.

**A repository's own entry with the same name:** Porelo's entry wins over the repository's
`.agents/mcp_config.json`; the address named there got no request.

**What would change it:** a release that reads its servers from another place, or ranks the two entries otherwise.
