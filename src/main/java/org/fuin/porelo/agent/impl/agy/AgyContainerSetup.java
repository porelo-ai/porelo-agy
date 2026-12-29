package org.fuin.porelo.agent.impl.agy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.fuin.porelo.agent.api.AgentException;
import org.fuin.porelo.agent.api.ContainerFile;
import org.fuin.porelo.agent.api.ContainerSetup;
import org.fuin.porelo.agent.api.McpServer;
import org.fuin.porelo.agent.api.SetupContext;
import org.fuin.porelo.agent.support.ContainerSetupChecks;
import org.fuin.porelo.contracts.base.Json;
import org.fuin.porelo.wire.LimitFactors;
import org.jspecify.annotations.Nullable;

/**
 * Writes Antigravity CLI's container settings and onboarding state so brokered tasks start without
 * interactive setup prompts or telemetry.
 */
public final class AgyContainerSetup implements ContainerSetup {

    private static final String POST_ONBOARDING =
            """
            post_onboarding: {
              completed_steps: POST_ONBOARDING_STEP_TYPE_MANAGER_WELCOME
              completed_steps: POST_ONBOARDING_STEP_TYPE_USAGE_MODE
              completed_steps: POST_ONBOARDING_STEP_TYPE_AGENT_CONFIGURATION
              completed_steps: POST_ONBOARDING_STEP_TYPE_ADD_WORKSPACE
            }
            migrations: {
              key: 3
              value: MIGRATION_STATUS_COMPLETED
            }
            migrations: {
              key: 4
              value: MIGRATION_STATUS_COMPLETED
            }
            migrations: {
              key: 5
              value: MIGRATION_STATUS_COMPLETED
            }
            """;

    /** Where the CLI reads the hooks of the account it runs in. */
    static final String HOOKS = "/home/agent/.gemini/config/hooks.json";

    /** Where the CLI reads its MCP servers. */
    static final String MCP_SERVERS = "/home/agent/.gemini/config/mcp_config.json";

    /**
     * The answer of the hook that keeps a subagent from starting. No CLI setting turns them off or
     * counts them, measured on 1.4.5; a {@code PreToolUse} hook answering deny holds.
     */
    private static final String DENY_COMMAND = deny("this task allows no subagents");

    /** Names the way that is open: an agent told that the task allows none starts none. */
    private static final String DENY_UNCOUNTED_COMMAND =
            deny("this tool is not allowed in this task; invoke_subagent starts a subagent");

    /**
     * All five tools are named, though headless only {@code invoke_subagent} starts one, so a
     * version that offers the others is covered.
     */
    private static final String SUBAGENT_TOOLS =
            "invoke_subagent|run_workflow|browser_subagent|define_subagent|manage_subagents";

    /** Not measured, so denied at every number. */
    private static final String UNCOUNTED_TOOLS = "run_workflow|browser_subagent|define_subagent";

    /** The script that counts the subagents of a task that allows some. */
    static final String COUNT_SCRIPT = "/home/agent/.gemini/config/porelo-subagents.sh";

    /** The script that hands the CLI Porelo's wake line; {@code agy.yaml} names it. */
    static final String WAKE_SCRIPT = "/home/agent/.gemini/config/porelo-wake.py";

    /** The hook that has the model start the script's waiter, and notes the conversation. */
    private static final String WAKE_HOOK = "exec python3 -I " + WAKE_SCRIPT + " hook";

    private static final ContainerSetupChecks CHECKS = new ContainerSetupChecks("Antigravity CLI");

    private final Map<String, Object> noSubagents;

    private final long hookTimeoutSeconds;

    /** Creates a container setup with every time limit at its default. */
    public AgyContainerSetup() {
        this(LimitFactors.DEFAULT);
    }

    /**
     * Creates a container setup whose time limits follow the factors Porelo gave.
     *
     * @param limits The factors; the deny hook's timeout follows {@code machines}.
     */
    public AgyContainerSetup(LimitFactors limits) {
        hookTimeoutSeconds = ContainerSetupChecks.hookTimeoutSeconds(limits);
        noSubagents = noSubagents(hookTimeoutSeconds);
    }

    private static String deny(String reason) {
        return "cat >/dev/null; printf '%s' '{\"decision\":\"deny\",\"reason\":\""
                + reason
                + "\"}'";
    }

    // Inline, since a ContainerFile carries no executable bit.
    private static Map<String, Object> noSubagents(long timeoutSeconds) {
        return Map.of(
                "no-subagents",
                Map.of(
                        "PreToolUse",
                        List.of(on(SUBAGENT_TOOLS, handler(DENY_COMMAND, timeoutSeconds)))));
    }

    private static Map<String, Object> countedSubagents(int limit, long timeoutSeconds) {
        final Map<String, Object> events = new LinkedHashMap<>();
        events.put(
                "PreToolUse",
                List.of(
                        on(UNCOUNTED_TOOLS, handler(DENY_UNCOUNTED_COMMAND, timeoutSeconds)),
                        on("invoke_subagent", count("start", limit, timeoutSeconds)),
                        on("manage_subagents", count("manage", limit, timeoutSeconds)),
                        on("send_message", count("message", limit, timeoutSeconds))));
        events.put(
                "PostToolUse",
                List.of(
                        on("invoke_subagent", count("started", limit, timeoutSeconds)),
                        on("manage_subagents", count("managed", limit, timeoutSeconds)),
                        on("send_message", count("messaged", limit, timeoutSeconds))));
        events.put("Stop", List.of(count("stopped", limit, timeoutSeconds)));
        return Map.of("counted-subagents", events);
    }

    // exec keeps the CLI the script's parent in every shell; the script counts per start of the
    // CLI.
    private static Map<String, Object> count(String event, int limit, long timeoutSeconds) {
        return handler("exec sh " + COUNT_SCRIPT + " " + event + " " + limit, timeoutSeconds);
    }

    private static Map<String, Object> on(String tools, Map<String, Object> handler) {
        final Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("matcher", tools);
        entry.put("hooks", List.of(handler));
        return entry;
    }

    private static Map<String, Object> handler(String command, long timeoutSeconds) {
        final Map<String, Object> handler = new LinkedHashMap<>();
        handler.put("type", "command");
        handler.put("command", command);
        handler.put("timeout", timeoutSeconds);
        return handler;
    }

    private List<ContainerFile> hooks(int subagents) {
        final ContainerFile wake =
                ContainerFile.of(WAKE_SCRIPT, script("agent/agy/porelo-wake.py"));
        return subagents == 0
                ? List.of(withWake(noSubagents), wake)
                : List.of(
                        withWake(countedSubagents(subagents, hookTimeoutSeconds)),
                        wake,
                        ContainerFile.of(COUNT_SCRIPT, script("agent/agy/porelo-subagents.sh")));
    }

    private ContainerFile withWake(Map<String, Object> hooks) {
        final List<Map<String, Object>> wake = List.of(handler(WAKE_HOOK, hookTimeoutSeconds));
        final Map<String, Object> events = new LinkedHashMap<>();
        events.put("SessionStart", wake);
        events.put("PreInvocation", wake);
        events.put("Stop", wake);
        final Map<String, Object> all = new LinkedHashMap<>(hooks);
        all.put("wake", events);
        return ContainerFile.of(HOOKS, json(all));
    }

    private static String script(String resource) {
        try (final InputStream stream =
                AgyContainerSetup.class.getClassLoader().getResourceAsStream(resource)) {
            if (stream == null) {
                throw new AgentException("Missing Antigravity CLI resource: " + resource);
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new AgentException("Cannot read Antigravity CLI resource: " + resource, ex);
        }
    }

    private static Map<String, Object> onboarding() {
        final Map<String, Object> flags = new LinkedHashMap<>();
        flags.put("consumerOnboardingComplete", true);
        flags.put("enterpriseOnboardingComplete", true);
        flags.put("onboardingComplete", true);
        return flags;
    }

    private static Map<String, Object> settings(
            @Nullable String modelProvider, @Nullable String model, String workspace) {
        final Map<String, Object> settings = new LinkedHashMap<>();
        if (modelProvider != null && model != null) {
            settings.put("modelProvider", modelProvider);
            settings.put("model", model);
        }
        settings.put("toolPermission", "always-proceed");
        settings.put("artifactReviewPolicy", "always-proceed");
        settings.put("enableTelemetry", false);
        settings.put("trustedWorkspaces", List.of(workspace));
        return settings;
    }

    private static final String CLI_DIRECTORY = "/home/agent/.gemini/antigravity-cli/";

    private static Map<String, Object> phantomCredential(String token) {
        final Map<String, Object> access = new LinkedHashMap<>();
        access.put("access_token", token);
        access.put("token_type", "Bearer");
        access.put("expiry", "2099-01-01T00:00:00Z");
        final Map<String, Object> credential = new LinkedHashMap<>();
        credential.put("auth_method", "consumer");
        credential.put("unified", true);
        credential.put("token", access);
        return credential;
    }

    // The writer escapes every string, so no value can leave its quotes.
    private static String json(Map<String, Object> document) {
        return Json.write(document) + "\n";
    }

    /** {@inheritDoc} */
    @Override
    public List<ContainerFile> files(SetupContext context) {
        final List<McpServer> servers = CHECKS.mcpServers(context.mcpServers());
        final List<ContainerFile> files = filesWithoutServers(context);
        return servers.isEmpty() ? files : with(files, mcpServers(servers));
    }

    private static ContainerFile mcpServers(List<McpServer> servers) {
        final Map<String, Object> entries = new LinkedHashMap<>();
        for (final McpServer server : servers) {
            final Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("serverUrl", server.address());
            entry.put("headers", Map.of("Authorization", "Bearer " + server.token()));
            entries.put(server.name(), entry);
        }
        return ContainerFile.secret(MCP_SERVERS, json(Map.of("mcpServers", entries)));
    }

    private List<ContainerFile> filesWithoutServers(SetupContext context) {
        final List<ContainerFile> hooks = hooks(context.subagents());
        if (context.endpoint().isEmpty() && context.token().isEmpty()) {
            return hooks;
        }
        CHECKS.endpoint(context.endpoint());
        CHECKS.token(context.token());
        final String workspace = CHECKS.trustedWorkspace(context.workspace());
        if (!"api-key".equals(context.credentialType())
                && !"oauth".equals(context.credentialType())) {
            throw new AgentException("Antigravity CLI needs an API-key or OAuth credential type");
        }
        if ("oauth".equals(context.credentialType())) {
            return signedInFiles(context.token(), workspace, hooks);
        }
        final String settings = json(settings("gemini", "Gemini 3.6 Flash (Low)", workspace));
        return with(
                hooks,
                ContainerFile.secret("/home/agent/.gemini/antigravity-cli/settings.json", settings),
                ContainerFile.of(
                        "/home/agent/.gemini/antigravity-cli/cache/onboarding.json",
                        json(onboarding())));
    }

    private static List<ContainerFile> signedInFiles(
            String token, String workspace, List<ContainerFile> hooks) {
        final String settings = json(settings(null, null, workspace));
        final String credential = json(phantomCredential(token));
        return with(
                hooks,
                ContainerFile.secret("/home/agent/.gemini/antigravity-cli/settings.json", settings),
                ContainerFile.secret(
                        CLI_DIRECTORY + AgyConsumerSignIn.UNIFIED_TOKEN_FILE, credential),
                ContainerFile.of(
                        "/home/agent/.gemini/antigravity-cli/cache/onboarding.json",
                        json(onboarding())),
                ContainerFile.of(
                        "/home/agent/.gemini/antigravity-cli/jetski_state.pbtxt", POST_ONBOARDING),
                ContainerFile.secret(CLI_DIRECTORY + AgyConsumerSignIn.UNIFIED_SESSION_FILE, ""));
    }

    private static List<ContainerFile> with(List<ContainerFile> hooks, ContainerFile... files) {
        return Stream.concat(Stream.of(files), hooks.stream()).toList();
    }
}
