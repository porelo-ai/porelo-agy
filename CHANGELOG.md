# Changelog

## [Unreleased]

### Security

- `porelo-agent-agy` is built by GraalVM CE 25.6, whose Base64 decoder no longer lets a malformed string from outside run code (CVE-2026-114938), and its build refuses a JDK below 25.0.5.1; a task's image on this repository installs the same GraalVM by its digest.

### Changed

- The adapter answers Porelo over HTTP in the contract Agent 8.2 from porelo-contracts, no longer over varlink, and both packages require a Porelo that speaks it, `porelo-agent-protocol` 8.
- The adapter builds against `porelo-wire-adapter` beside `porelo-wire`, since Porelo moved the adapter protocol into an artifact of its own; the package's copyright names both, under Apache-2.0.
- Both packages depend on Porelo 0.5.2~snapshot.779 or later, the first that speaks Agent 8.2 and so wakes the agent by its command, so the package manager refuses an older Porelo.
- The adapter installs as `/usr/libexec/porelo/adapters/agy/adapter`, which Porelo discovers by its describe.
- The agent describes itself as every Porelo adapter does: one service `agent` on the contract Agent 8.2, the functions it serves and the credential kinds it takes, `oauth` and `api-key`; Porelo calls no function the describe does not name.
- Both packages depend, beside `porelo`, on a Porelo that speaks the major 8 of the agent contract, `porelo-agent-protocol` 8, since Porelo refuses an agent describing another major, so the package manager refuses that pairing before the first task.
- The hook that keeps a task's subagents from starting is given its 10 seconds times the `machines` factor of the limits Porelo passes with `--limits`, rounded up to whole seconds, so a slow machine does not cut it off.
- Collecting an agy sign-in scans the installed Antigravity CLI for its OAuth clients whatever its size, one buffer at a time, so a CLI that grows past 512 MiB no longer makes every sign-in fail.
- The definition says how Antigravity CLI takes a reasoning effort - `--effort {effort}` with low, medium, high, xhigh, max - for a Porelo that offers it at a start; an older Porelo skips it.
- agy is installed by root, the CLI at `/usr/local/lib/agy/antigravity` and its wrapper at `/usr/local/bin/agy`, so the agent in a task cannot replace what the next start runs, and a self-update fails to write over it.
- The acceptance legs run on every forge, the host's lending each a machine of its kind from its pool through `PORELO_POOL_SSH`, and a leg takes the packages its run built from the Actions cache, keyed by the run; GitHub's artifact stays for the release job.
- Central's snapshots (`central.sonatype.snapshots`) are asked only for `org.fuin.porelo`, the group listed in `.mvn/rrf/`, through the switch in the now committed `.mvn/maven.config`, on a forge too, where they are read beside its registry and the newest wins; the forge's own repository stays unfiltered. The daily shared rules check refuses a filter that would let another name out.
- Antigravity CLI pinned to 1.6.4 (was 1.4.5).
- The Build takes the runner's distribution packages from the Actions cache, keyed by the package list's hash, each file checked against the hash apt names before it is installed, so an outage of a package mirror fails only a Build on a new list; the agy archive the task image fetches on a rented machine stays uncached until the machines can take a staged file.
- Unattended tasks use stream-json output, with step text, final outcomes and session discovery
  read from its nested records.
- The package says that the `porelo-wire` classes in its executable are under Apache-2.0, in its
  Debian copyright and its RPM license, with the license's text beside the GPL's in the RPM.

### Added

- `porelo-agent-agy` is published for arm64 too, as a .deb and an .rpm beside the x86-64 ones, and a task there runs the arm64 build of Antigravity CLI at the pinned version and digest.
- A task's Antigravity CLI knows the MCP servers the project grants it: the adapter writes each into its settings with the address of Porelo's gateway and the task's own token, never the server's key.
- A task may allow Antigravity CLI subagents: hooks deny a start over the number running at the same time, each runs on the task's model, and the task's record names each one that started, but not its end.
- The adapter tells Porelo when Google's quota for agy is exhausted and when it resets, from Google's own error details; a rate limit or any other error tells it nothing.
- The adapter reads its task's usage from the provider's answers Porelo's broker saw, with porelo-agent-wire, and declares which requests generate, so Porelo itself reads no provider's format.
- Asked for the provider `google-sign-in`, the adapter answers the sign-in named so, as Porelo's listing of what can be carried to a host asks, and asked for any other provider it answers nothing.
- The adapter says what it finds of Antigravity CLI on the person's machine: its configuration and the consumer sign-in in its token file, with the provider, the kind, when the access token expires and when the file last changed, and whether an import takes it to carry to a host, never a value.
- A finished unattended run answers what it replied, `session.waiting.last_message` over the
  successful result record's `result.response`; Antigravity CLI 1.4.5 holds whole text for sure
  only there, so the answer is every reply of the run joined, ending in the last.
- The weekly update job follows Antigravity CLI: it takes a release once it is three days old, pins its version and digest, builds and tests the packages, runs both acceptance legs on them and opens the pull request, or says why not; a week with nothing newer still checks the pinned digest.
- The definition says how an attended session takes an opening text, `session.opening_flag: "-i"`, so
  Porelo can open a discussion on Antigravity CLI with the person's text as its first turn, after which it waits
  for them.
- Tool-call events report call identity, kind, shell commands and measured durations. Task status
  and cancellation records correlate background job ends without copying tool output.
- A task's agent starts no subagent, and a task allowing one is refused, since nothing here can count them.
- The definition names how its sign-in is answered, `login.flow: paste-code`, so a person signing
  in on a host over SSH can be told to paste the code Google's page shows; the Porelo it builds
  against reads the key, and its agent listing names the flow.
- A provider-independent Antigravity CLI adapter with task-local settings, structured turn outcomes
  and a pinned, verified CLI installation archive.
- A draft task-build image declaration with pinned build tools and native package prerequisites.
- Google Gemini API-key broker routing (`provider.adds_path: true`) through owner-only task-profile
  settings, with unsafe or incomplete endpoints and task tokens refused before launch.
- Task-scoped workspace trust, pre-populated onboarding state and measured startup, question-dialog
  and safe wake boundaries that exclude a working turn even when its composer remains visible.
- Package dependency floor `porelo (>= 0.5.1~snapshot.318)` on Debian and RPM packages, and a
  free-tier default model (`Gemini 3.6 Flash (Low)`) in task-local settings so brokered API-key tasks
  started without an explicit `--model` flag do not default to a zero-quota Pro model.
- Google sign-in as the default `google-sign-in` provider, with the `cloud-code` dialect routed
  through `CLOUD_CODE_URL` alongside Gemini API-key routing. `AgyCredentialExtractor` reads
  the CLI's token file and the installed CLI's OAuth clients for host-side renewal; the login
  wrapper collects them only in a throwaway login container. `AgyContainerSetup` writes a
  phantom-only `antigravity-oauth-token-unified` and completed post-onboarding state for signed-in tasks.
  The task firewall also refuses `www.googleapis.com` and `antigravity-unleash.goog`.
- The package carries the full license texts of what its executable compiles in from outside Porelo - SnakeYAML, JSpecify and the GraalVM runtime - in `THIRD-PARTY-NOTICES`, in its doc directory and as an RPM license file, and its Debian copyright names them.

### Fixed

- A message that wakes Antigravity CLI no longer joins and sends what a person has half written in its input: a small program the CLI starts in the task once per window hands the line over instead of having it typed. After a start and after `/clear` a message now waits for the person's next prompt.
- In a task that allows subagents, a tool that stays denied, such as `define_subagent`, is refused with a reason that says so and names `invoke_subagent`; before, the agent read that the task allows no subagents, and could give up on starting any.
- A Google sign-in made with Antigravity CLI 1.6.0 is kept: `porelo vault login agy` and `porelo vault import agy` read the file that CLI writes it to; before, a login that had gone through ended with nothing stored.
- A task signed in with Google gets the sign-in in the form Antigravity CLI 1.6.0 writes itself, still with the phantom token alone, so the CLI tells Google which kind of account signed in.
- A Google sign-in made with an Antigravity CLI before 1.6.0 is refused, with a line that says to sign in again, and no longer offered for import, since a task would present it to Google as the newer kind.
- The definition no longer names a flag for verbose output, which Antigravity CLI does not know, so an unattended run asked for it starts instead of ending with exit code 2.
- A Google sign-in renews on the host: the login hands Porelo every OAuth client id and secret the
  installed CLI holds, each id whole, so Porelo picks the pair the sign-in was granted to. Before,
  the first id and the first secret were taken, a pair Google refuses with `invalid_client`.
