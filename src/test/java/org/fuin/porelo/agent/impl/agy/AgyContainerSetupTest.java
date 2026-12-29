package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.agent.api.AgentException;
import org.fuin.porelo.agent.api.ContainerFile;
import org.fuin.porelo.agent.api.McpServer;
import org.fuin.porelo.agent.api.SetupContext;
import org.fuin.porelo.contracts.base.Json;
import org.fuin.porelo.wire.LimitFactors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Guards container setup files against credential leaks, interactive onboarding blocks, and
 * untrusted or overbroad workspaces.
 */
class AgyContainerSetupTest {

    private final AgyAgent agent = new AgyAgent();

    @Test
    void theDenyHookIsGivenItsTenSecondsTimesTheMachinesFactor() {
        // On a slow machine a hook cut off before it answers must not let a subagent through.
        assertThat(hookTimeout(agent)).as("all four factors 1.0").isEqualTo(10L);
        assertThat(hookTimeout(agent.withLimits(LimitFactors.parse("machines=2.5"))))
                .as("ten seconds times 2.5")
                .isEqualTo(25L);
        assertThat(hookTimeout(agent.withLimits(LimitFactors.parse("machines=0.15"))))
                .as("1.5 seconds, rounded up to whole seconds as the hook file takes them")
                .isEqualTo(2L);
        assertThat(hookTimeout(agent.withLimits(LimitFactors.parse("services=9,polling=9"))))
                .as("only the machines factor applies")
                .isEqualTo(10L);
    }

    private static long hookTimeout(final org.fuin.porelo.agent.api.Agent given) {
        final ContainerFile hooks =
                given.containerSetup().files(new SetupContext("", "", "", "", "")).stream()
                        .filter(file -> file.path().equals(AgyContainerSetup.HOOKS))
                        .findFirst()
                        .orElseThrow();
        final Map<?, ?> root = (Map<?, ?>) Json.parse(hooks.content());
        final Map<?, ?> entry =
                (Map<?, ?>)
                        ((List<?>) ((Map<?, ?>) root.get("no-subagents")).get("PreToolUse"))
                                .getFirst();
        final Map<?, ?> hook = (Map<?, ?>) ((List<?>) entry.get("hooks")).getFirst();
        return ((Number) hook.get("timeout")).longValue();
    }

    @Test
    void deniesEverySubagentToolWhicheverWayTheTaskIsSignedIn() {
        for (final List<ContainerFile> given :
                List.of(
                        files("", ""),
                        new AgyContainerSetup()
                                .files(
                                        new SetupContext(
                                                "task-token",
                                                "api-key",
                                                "/workspace",
                                                "http://host.containers.internal:1/v1",
                                                "google")),
                        new AgyContainerSetup()
                                .files(
                                        new SetupContext(
                                                "task-token",
                                                "oauth",
                                                "/workspace",
                                                "http://host.containers.internal:1/v1",
                                                "google")))) {
            final ContainerFile hooks =
                    given.stream()
                            .filter(file -> file.path().equals(AgyContainerSetup.HOOKS))
                            .findFirst()
                            .orElseThrow();
            final Map<?, ?> root = (Map<?, ?>) Json.parse(hooks.content());
            final Map<?, ?> entry =
                    (Map<?, ?>)
                            ((List<?>) ((Map<?, ?>) root.get("no-subagents")).get("PreToolUse"))
                                    .getFirst();
            assertThat(entry.get("matcher"))
                    .isEqualTo(
                            "invoke_subagent|run_workflow|browser_subagent|define_subagent"
                                    + "|manage_subagents");
            final Map<?, ?> hook = (Map<?, ?>) ((List<?>) entry.get("hooks")).getFirst();
            assertThat(hook.get("type")).isEqualTo("command");
            assertThat((String) hook.get("command")).contains("\"decision\":\"deny\"");
        }
    }

    // Harm: a task allowing some runs without a count, or with another number than its own.
    @Test
    void countsTheSubagentsOfATaskThatAllowsSomeWhicheverWayItIsSignedIn() {
        for (final List<String> signIn :
                List.of(
                        List.of("", "", "", ""),
                        List.of("task-token", "api-key", "http://127.0.0.1:1/v1", "google"),
                        List.of("task-token", "oauth", "http://127.0.0.1:1/v1", "google"))) {
            final List<ContainerFile> given =
                    new AgyContainerSetup()
                            .files(
                                    new SetupContext(
                                            signIn.get(0),
                                            signIn.get(1),
                                            "/workspace",
                                            signIn.get(2),
                                            signIn.get(3),
                                            3));
            assertThat(given)
                    .as("the hooks and their script for " + signIn)
                    .extracting(ContainerFile::path)
                    .contains(AgyContainerSetup.HOOKS, AgyContainerSetup.COUNT_SCRIPT);
            final Map<?, ?> events =
                    (Map<?, ?>)
                            ((Map<?, ?>) Json.parse(content(given, AgyContainerSetup.HOOKS)))
                                    .get("counted-subagents");
            assertThat(String.valueOf(events.get("PreToolUse")))
                    .contains(
                            "matcher=run_workflow|browser_subagent|define_subagent",
                            "exec sh " + AgyContainerSetup.COUNT_SCRIPT + " start 3");
            assertThat(String.valueOf(events.get("Stop")))
                    .contains("exec sh " + AgyContainerSetup.COUNT_SCRIPT + " stopped 3");
        }
    }

    // Harm: the agent of a task that allows some believes it may start none, or an answer the CLI
    // cannot read lets the tool through.
    @Test
    void deniesAnUncountedToolByNamingTheOneThatStartsASubagent(@TempDir final Path dir)
            throws Exception {
        final List<ContainerFile> given =
                new AgyContainerSetup().files(new SetupContext("", "", "", "", "", 2));
        final Map<?, ?> events =
                (Map<?, ?>)
                        ((Map<?, ?>) Json.parse(content(given, AgyContainerSetup.HOOKS)))
                                .get("counted-subagents");
        final Map<?, ?> entry =
                ((List<?>) events.get("PreToolUse"))
                        .stream()
                                .map(value -> (Map<?, ?>) value)
                                .filter(
                                        value ->
                                                String.valueOf(value.get("matcher"))
                                                        .contains("define_subagent"))
                                .findFirst()
                                .orElseThrow();
        final Map<?, ?> hook = (Map<?, ?>) ((List<?>) entry.get("hooks")).getFirst();

        final ScriptRuns.Run run =
                ScriptRuns.run(
                        "echo '{}' | { " + hook.get("command") + "; }",
                        dir,
                        Map.of(),
                        ScriptRuns.LIMIT);

        assertThat(run.exit()).as("the hook's exit code").isZero();
        final Map<?, ?> answer = (Map<?, ?>) Json.parse(run.output());
        assertThat(answer.get("decision")).as("the hook's decision").isEqualTo("deny");
        assertThat((String) answer.get("reason"))
                .as("the reason the agent reads")
                .doesNotContain("allows no subagents")
                .contains("this tool is not allowed", "invoke_subagent");
    }

    private static String content(final List<ContainerFile> files, final String path) {
        return files.stream()
                .filter(file -> file.path().equals(path))
                .findFirst()
                .orElseThrow()
                .content();
    }

    @Test
    void writesNoSetupFilesWhenNeitherEndpointNorTokenIsProvided() {
        assertThat(files("", ""))
                .as("an unbrokered task receives no credential or onboarding files")
                .extracting(ContainerFile::path)
                .containsExactly(AgyContainerSetup.HOOKS, AgyContainerSetup.WAKE_SCRIPT);
    }

    @Test
    void writesSecretSettingsAndCompletedOnboardingForABrokeredTask() {
        final List<ContainerFile> files =
                files("porelo_pt_secret_token", "http://10.0.2.2:43123", "/workspace/repo");

        assertThat(files)
                .as("settings.json, onboarding.json, the hooks and the wake script are written")
                .hasSize(4);

        final ContainerFile settings = files.get(0);
        assertThat(settings.path())
                .as("settings path in the container")
                .isEqualTo("/home/agent/.gemini/antigravity-cli/settings.json");
        assertThat(settings.ownerOnly()).as("settings file is owner-readable only").isTrue();
        assertThat(Json.parse(settings.content()))
                .as(
                        "settings select Gemini API-key mode, a free-tier default model, auto-approve tools, disable telemetry, and trust the workspace")
                .isEqualTo(
                        Map.of(
                                "modelProvider",
                                "gemini",
                                "model",
                                "Gemini 3.6 Flash (Low)",
                                "toolPermission",
                                "always-proceed",
                                "artifactReviewPolicy",
                                "always-proceed",
                                "enableTelemetry",
                                false,
                                "trustedWorkspaces",
                                List.of("/workspace/repo")));

        final ContainerFile onboarding = files.get(1);
        assertThat(onboarding.path())
                .as("onboarding cache path in the container")
                .isEqualTo("/home/agent/.gemini/antigravity-cli/cache/onboarding.json");
        assertThat(onboarding.ownerOnly())
                .as("onboarding cache file does not need secret restriction")
                .isFalse();
        assertThat(Json.parse(onboarding.content()))
                .as("onboarding flags prevent interactive first-run setup wizards")
                .isEqualTo(
                        Map.of(
                                "consumerOnboardingComplete",
                                true,
                                "enterpriseOnboardingComplete",
                                true,
                                "onboardingComplete",
                                true));
    }

    @Test
    void workspaceTextCannotEscapeItsJsonArray() {
        final ContainerFile settings =
                files("porelo_pt_token", "http://10.0.2.2:43123", "/work/quoted\"\\name")
                        .getFirst();
        assertThat(Json.parse(settings.content()))
                .as("quotes and backslashes in a task path cannot inject JSON fields")
                .isInstanceOf(Map.class)
                .extracting(map -> ((Map<?, ?>) map).get("trustedWorkspaces"))
                .isEqualTo(List.of("/work/quoted\"\\name"));
    }

    // Prevents a task path from closing its JSON string and adding fields to a file the CLI trusts.
    @Test
    void aQuoteAndABackslashInTheWorkspaceAreEscapedByTheWriterAndParseBackUnchanged() {
        final String workspace = "/work/quoted\"\\name";
        final List<ContainerFile> signedIn =
                new AgyContainerSetup()
                        .files(
                                new SetupContext(
                                        "synthetic-phantom-token",
                                        "oauth",
                                        workspace,
                                        "http://10.0.2.2:43123",
                                        "google-sign-in"));
        for (final ContainerFile settings :
                List.of(
                        files("porelo_pt_token", "http://10.0.2.2:43123", workspace).getFirst(),
                        signedIn.getFirst())) {
            assertThat(settings.content())
                    .as("the written text carries the escaped quote and backslash")
                    .contains("\"/work/quoted\\\"\\\\name\"");
            assertThat(((Map<?, ?>) Json.parse(settings.content())).get("trustedWorkspaces"))
                    .as("the parsed value is the original path, with no extra field")
                    .isEqualTo(List.of(workspace));
            assertThat(((Map<?, ?>) Json.parse(settings.content())).containsKey("name"))
                    .as("no field was injected")
                    .isFalse();
        }
    }

    @Test
    void refusesPartialOrUnsafeEndpointAndTokenWithoutEchoingTheSecret() {
        for (final String[] pair :
                List.of(
                        new String[] {"", "http://10.0.2.2:43123"},
                        new String[] {"porelo_pt_secret_token", ""},
                        new String[] {"porelo_pt_secret_token", "   "})) {
            assertThatThrownBy(() -> files(pair[0], pair[1]))
                    .as("endpoint and task token must be supplied together")
                    .isInstanceOf(AgentException.class)
                    .hasMessageNotContaining("porelo_pt_secret_token")
                    .hasNoCause();
        }

        for (final String endpoint :
                List.of(
                        "file:///secret-marker",
                        "http://secret-marker@10.0.2.2:43123",
                        "http://10.0.2.2:43123?key=secret-marker",
                        "http://10.0.2.2:43123#secret-marker",
                        "http://10.0.2.2:70000/secret-marker",
                        "http://10.0.2.2/secret-marker\n\"",
                        "http://10.0.2.2/secret-marker\\")) {
            assertThatThrownBy(() -> files("porelo_pt_secret_token", endpoint))
                    .as("external endpoint input cannot leak via diagnostics")
                    .isInstanceOf(AgentException.class)
                    .hasMessageNotContaining("secret-marker")
                    .hasMessageNotContaining("porelo_pt_secret_token")
                    .hasNoCause();
        }

        for (final String token :
                List.of(
                        "secret-marker\n",
                        "secret-marker\r",
                        "secret-marker\"",
                        "secret-marker\\",
                        "secret-marker ",
                        "secret-marker\t")) {
            assertThatThrownBy(() -> files(token, "http://10.0.2.2:43123"))
                    .as("an unsafe task token is refused without echoing its contents")
                    .isInstanceOf(AgentException.class)
                    .hasMessageNotContaining("secret-marker")
                    .hasNoCause();
        }
    }

    @Test
    void refusesRelativeRootOrUnnormalizedWorkspacePaths() {
        for (final String workspace :
                List.of(
                        "",
                        "/",
                        "relative",
                        "/work/../",
                        "/work/./task",
                        "/work//task",
                        "/work/task/",
                        "/work/secret-marker\n")) {
            assertThatThrownBy(() -> files("porelo_pt_token", "http://10.0.2.2:43123", workspace))
                    .as("trust must not expand to an ambiguous or broader path")
                    .isInstanceOf(AgentException.class)
                    .hasMessageNotContaining("secret-marker")
                    .hasNoCause();
        }
    }

    @Test
    void aSignedInTaskReceivesOnlyAPhantomCredentialAndCompletedOnboarding() {
        final List<ContainerFile> files =
                new AgyContainerSetup()
                        .files(
                                new SetupContext(
                                        "synthetic-phantom-token",
                                        "oauth",
                                        "/workspace/repo",
                                        "http://10.0.2.2:43123",
                                        "google-sign-in"));
        assertThat(files)
                .as(
                        "the sign-in profile has settings, token, onboarding, post-onboarding state, the sign-in's session, the hooks and the wake script")
                .hasSize(7);
        final ContainerFile settings = files.get(0);
        assertThat(settings.path())
                .as("settings stay in the task profile")
                .isEqualTo("/home/agent/.gemini/antigravity-cli/settings.json");
        assertThat(settings.ownerOnly()).as("settings are owner-only").isTrue();
        assertThat(Json.parse(settings.content()))
                .as("OAuth must not select Gemini API-key mode")
                .isEqualTo(
                        Map.of(
                                "toolPermission",
                                "always-proceed",
                                "artifactReviewPolicy",
                                "always-proceed",
                                "enableTelemetry",
                                false,
                                "trustedWorkspaces",
                                List.of("/workspace/repo")));
        final ContainerFile token = files.get(1);
        assertThat(token.path())
                .as("the CLI reads the task-local sign-in file")
                .isEqualTo("/home/agent/.gemini/antigravity-cli/antigravity-oauth-token-unified");
        assertThat(token.ownerOnly()).as("the phantom credential is owner-only").isTrue();
        assertThat(Json.parse(token.content()))
                .as(
                        "the token profile contains only the phantom and a far expiry, with no renewal material")
                .isEqualTo(
                        Map.of(
                                "auth_method",
                                "consumer",
                                "unified",
                                true,
                                "token",
                                Map.of(
                                        "access_token",
                                        "synthetic-phantom-token",
                                        "token_type",
                                        "Bearer",
                                        "expiry",
                                        "2099-01-01T00:00:00Z")));
        assertThat(files.get(2).path())
                .as("onboarding cache is installed")
                .isEqualTo("/home/agent/.gemini/antigravity-cli/cache/onboarding.json");
        assertThat(Json.parse(files.get(2).content()))
                .as("all first-run flows are completed")
                .isEqualTo(
                        Map.of(
                                "consumerOnboardingComplete",
                                true,
                                "enterpriseOnboardingComplete",
                                true,
                                "onboardingComplete",
                                true));
        final ContainerFile state = files.get(3);
        assertThat(state.path())
                .as("post-login state uses the CLI's profile path")
                .isEqualTo("/home/agent/.gemini/antigravity-cli/jetski_state.pbtxt");
        assertThat(state.ownerOnly()).as("prompt completion contains no credential").isFalse();
        assertThat(state.content())
                .as(
                        "welcome, usage, agent configuration, workspace, and migrations cannot block startup")
                .contains(
                        "POST_ONBOARDING_STEP_TYPE_MANAGER_WELCOME",
                        "POST_ONBOARDING_STEP_TYPE_USAGE_MODE",
                        "POST_ONBOARDING_STEP_TYPE_AGENT_CONFIGURATION",
                        "POST_ONBOARDING_STEP_TYPE_ADD_WORKSPACE",
                        "key: 3",
                        "key: 4",
                        "key: 5");
        assertThat(state.content().split("MIGRATION_STATUS_COMPLETED", -1))
                .as("all three migrations are complete")
                .hasSize(4);
        final ContainerFile session = files.get(4);
        assertThat(session.path())
                .as("without its session file the CLI is not signed in with the unified sign-in")
                .isEqualTo(
                        "/home/agent/.gemini/antigravity-cli/antigravity-oauth-token-unified-session");
        assertThat(session.content()).as("the session file is empty, as the CLI's own").isEmpty();
    }

    @Test
    void unsupportedCredentialTypesCannotSelectAnAuthenticationPath() {
        for (final String type : java.util.Arrays.asList(null, "", " ", "access-secret-marker")) {
            assertThatThrownBy(
                            () ->
                                    new AgyContainerSetup()
                                            .files(
                                                    new SetupContext(
                                                            "access-secret-marker",
                                                            type,
                                                            "/workspace",
                                                            "http://10.0.2.2:43123",
                                                            "google-sign-in")))
                    .as("unknown credential types fail closed without exposing input")
                    .isInstanceOf(AgentException.class)
                    .hasNoCause()
                    .hasMessageNotContaining("access-secret-marker")
                    .satisfies(
                            error ->
                                    assertThat(stackTrace(error))
                                            .as("the full diagnostic is safe")
                                            .doesNotContain("access-secret-marker"));
        }
    }

    @Test
    void signedInTasksRejectUnsafeInputsBeforeWritingAnyFile() {
        for (final SetupContext context :
                List.of(
                        new SetupContext(
                                "access-secret-marker",
                                "oauth",
                                "/workspace",
                                "file:///refresh-secret-marker",
                                "google-sign-in"),
                        new SetupContext(
                                "access-secret-marker\n",
                                "oauth",
                                "/workspace",
                                "http://10.0.2.2:43123",
                                "google-sign-in"),
                        new SetupContext(
                                "access-secret-marker",
                                "oauth",
                                "/work/../refresh-secret-marker",
                                "http://10.0.2.2:43123",
                                "google-sign-in"))) {
            assertThatThrownBy(() -> agent.containerSetup().files(context))
                    .as("OAuth shares the API-key input guards")
                    .isInstanceOf(AgentException.class)
                    .hasNoCause()
                    .satisfies(
                            error ->
                                    assertThat(stackTrace(error))
                                            .as("the diagnostic does not echo token or path input")
                                            .doesNotContain(
                                                    "access-secret-marker",
                                                    "refresh-secret-marker"));
        }
    }

    private static String stackTrace(Throwable error) {
        final java.io.StringWriter output = new java.io.StringWriter();
        error.printStackTrace(new java.io.PrintWriter(output));
        return output.toString();
    }

    private List<ContainerFile> files(String token, String endpoint) {
        return files(token, endpoint, "/workspace");
    }

    private List<ContainerFile> files(String token, String endpoint, String workspace) {
        return new AgyContainerSetup()
                .files(new SetupContext(token, "api-key", workspace, endpoint, "google"));
    }

    private static final String GATEWAY = "http://127.0.0.1:9420/mcp";

    private static final List<McpServer> SERVERS =
            List.of(
                    new McpServer("tickets", GATEWAY, "porelo_pt_tickets"),
                    new McpServer("wiki", GATEWAY, "porelo_pt_wiki"));

    private static List<ContainerFile> withServers(
            String token, String endpoint, List<McpServer> servers) {
        return new AgyContainerSetup()
                .files(
                        new SetupContext(
                                token, "api-key", "/workspace", endpoint, "google", 0, servers));
    }

    // Harm: a server the task may use is missing, or one is asked with the other's token.
    @Test
    void namesEachServerWithItsOwnTokenWhateverModelProviderTheTaskHas() {
        for (final List<ContainerFile> files :
                List.of(
                        withServers("", "", SERVERS),
                        withServers("porelo_pt_model", "http://127.0.0.1:9419/v1", SERVERS),
                        new AgyContainerSetup()
                                .files(
                                        new SetupContext(
                                                "porelo_pt_model",
                                                "oauth",
                                                "/workspace",
                                                "http://127.0.0.1:9419/v1",
                                                "google",
                                                0,
                                                SERVERS)))) {
            final ContainerFile file =
                    files.stream()
                            .filter(
                                    f ->
                                            f.path()
                                                    .equals(
                                                            "/home/agent/.gemini/config/mcp_config.json"))
                            .findFirst()
                            .orElseThrow();
            assertThat(file.ownerOnly()).as("it holds the task's tokens").isTrue();
            final Map<?, ?> servers =
                    (Map<?, ?>) ((Map<?, ?>) Json.parse(file.content())).get("mcpServers");
            assertThat(servers).hasSize(2);
            assertServer(servers.get("tickets"), "porelo_pt_tickets");
            assertServer(servers.get("wiki"), "porelo_pt_wiki");
        }
    }

    private static void assertServer(Object entry, String token) {
        final Map<?, ?> server = (Map<?, ?>) entry;
        assertThat(server.get("serverUrl")).isEqualTo(GATEWAY);
        assertThat(((Map<?, ?>) server.get("headers")).get("Authorization"))
                .isEqualTo("Bearer " + token);
    }

    @Test
    void writesNoServerFileForATaskWithoutServers() {
        assertThat(withServers("", "", List.of()))
                .extracting(ContainerFile::path)
                .doesNotContain("/home/agent/.gemini/config/mcp_config.json");
    }

    // Harm: a value that leaves its place in the file, or a token repeated in an error.
    @Test
    void refusesAServersBadAddressOrTokenWithoutRepeatingIt() {
        for (final McpServer bad :
                List.of(
                        new McpServer("tickets", "ftp://marker.example/mcp", "porelo_pt_x"),
                        new McpServer("tickets", GATEWAY, "marker\"\nx"))) {
            assertThatThrownBy(() -> withServers("", "", List.of(bad)))
                    .as("the refused value must not be in the message")
                    .isInstanceOf(AgentException.class)
                    .hasMessageNotContaining("marker");
        }
    }
}
