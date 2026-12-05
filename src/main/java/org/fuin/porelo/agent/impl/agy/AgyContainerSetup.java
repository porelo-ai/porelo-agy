package org.fuin.porelo.agent.impl.agy;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.fuin.porelo.agent.api.AgentException;
import org.fuin.porelo.agent.api.ContainerFile;
import org.fuin.porelo.agent.api.ContainerSetup;
import org.fuin.porelo.agent.api.SetupContext;
import org.fuin.porelo.wire.Json;
import org.fuin.porelo.wire.LimitFactors;
import org.jspecify.annotations.Nullable;

/**
 * Writes Antigravity CLI's container settings and onboarding state so brokered tasks start without
 * interactive setup prompts or telemetry.
 */
public final class AgyContainerSetup implements ContainerSetup {

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9._~+/-]+=*");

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

    /**
     * The answer of the hook that keeps a subagent from starting. No CLI setting turns them off or
     * counts them, measured on 1.4.5; a {@code PreToolUse} hook answering deny holds.
     */
    private static final String DENY_COMMAND =
            "cat >/dev/null; printf '%s' "
                    + "'{\"decision\":\"deny\",\"reason\":\"this task allows no subagents\"}'";

    /**
     * All five tools are named, though headless only {@code invoke_subagent} starts one, so a
     * version that offers the others is covered.
     */
    private static final String SUBAGENT_TOOLS =
            "invoke_subagent|run_workflow|browser_subagent|define_subagent|manage_subagents";

    /** How long the deny hook may take on a machine of ordinary speed. */
    private static final Duration HOOK_TIMEOUT = Duration.ofSeconds(10);

    private final String noSubagents;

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
        // The hook file takes whole seconds; rounded up, so a factor never shortens the default.
        final long millis = limits.machines(HOOK_TIMEOUT).toMillis();
        noSubagents = json(noSubagents(Math.ceilDiv(millis, 1000L)));
    }

    // Inline, since a ContainerFile carries no executable bit.
    private static Map<String, Object> noSubagents(long timeoutSeconds) {
        final Map<String, Object> hook = new LinkedHashMap<>();
        hook.put("type", "command");
        hook.put("command", DENY_COMMAND);
        hook.put("timeout", timeoutSeconds);
        final Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("matcher", SUBAGENT_TOOLS);
        entry.put("hooks", List.of(hook));
        final Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("PreToolUse", List.of(entry));
        final Map<String, Object> root = new LinkedHashMap<>();
        root.put("no-subagents", rule);
        return root;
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

    private static Map<String, Object> phantomCredential(String token) {
        final Map<String, Object> access = new LinkedHashMap<>();
        access.put("access_token", token);
        access.put("token_type", "Bearer");
        access.put("expiry", "2099-01-01T00:00:00Z");
        final Map<String, Object> credential = new LinkedHashMap<>();
        credential.put("auth_method", "consumer");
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
        final ContainerFile hooks = ContainerFile.of(HOOKS, noSubagents);
        if (context.endpoint().isEmpty() && context.token().isEmpty()) {
            return List.of(hooks);
        }
        validateEndpoint(context.endpoint());
        if (!TOKEN.matcher(context.token()).matches()) {
            throw new AgentException(
                    "Antigravity CLI needs a nonempty task token without unsafe characters");
        }
        final String workspace = trustedWorkspace(context.workspace());
        if (!"api-key".equals(context.credentialType())
                && !"oauth".equals(context.credentialType())) {
            throw new AgentException("Antigravity CLI needs an API-key or OAuth credential type");
        }
        if ("oauth".equals(context.credentialType())) {
            return signedInFiles(context.token(), workspace, hooks);
        }
        final String settings = json(settings("gemini", "Gemini 3.6 Flash (Low)", workspace));
        return List.of(
                ContainerFile.secret("/home/agent/.gemini/antigravity-cli/settings.json", settings),
                ContainerFile.of(
                        "/home/agent/.gemini/antigravity-cli/cache/onboarding.json",
                        json(onboarding())),
                hooks);
    }

    private static List<ContainerFile> signedInFiles(
            String token, String workspace, ContainerFile hooks) {
        final String settings = json(settings(null, null, workspace));
        final String credential = json(phantomCredential(token));
        return List.of(
                ContainerFile.secret("/home/agent/.gemini/antigravity-cli/settings.json", settings),
                ContainerFile.secret(
                        "/home/agent/.gemini/antigravity-cli/antigravity-oauth-token", credential),
                ContainerFile.of(
                        "/home/agent/.gemini/antigravity-cli/cache/onboarding.json",
                        json(onboarding())),
                ContainerFile.of(
                        "/home/agent/.gemini/antigravity-cli/jetski_state.pbtxt", POST_ONBOARDING),
                hooks);
    }

    private static String trustedWorkspace(String workspace) {
        if (!workspace.startsWith("/")
                || workspace.chars().anyMatch(Character::isISOControl)
                || List.of(workspace.substring(1).split("/", -1)).stream()
                        .anyMatch(
                                part -> part.isEmpty() || part.equals(".") || part.equals(".."))) {
            throw new AgentException(
                    "Antigravity CLI needs an absolute, normalized, non-root task workspace");
        }
        return workspace;
    }

    private static void validateEndpoint(String endpoint) {
        try {
            final URI uri = new URI(endpoint);
            if (!("http".equalsIgnoreCase(uri.getScheme())
                            || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null
                    || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null
                    || uri.getRawFragment() != null
                    || uri.getPort() == 0
                    || uri.getPort() > 65535
                    || endpoint.chars()
                            .anyMatch(c -> c < 0x21 || c > 0x7e || c == '"' || c == '\\')) {
                throw new AgentException(
                        "Antigravity CLI needs a plain HTTP or HTTPS broker endpoint");
            }
        } catch (URISyntaxException exception) {
            throw new AgentException("Antigravity CLI needs a plain HTTP or HTTPS broker endpoint");
        }
    }
}
