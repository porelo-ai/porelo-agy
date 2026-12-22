package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.fuin.porelo.agent.api.Agent;
import org.fuin.porelo.agent.api.AgentContracts;
import org.fuin.porelo.agent.api.RunRequest;
import org.fuin.porelo.contracts.base.Function;
import org.fuin.porelo.wire.LimitFactors;
import org.fuin.porelo.wire.adapter.AdapterDescription;
import org.fuin.porelo.wire.adapter.FunctionNotSupported;
import org.junit.jupiter.api.Test;

/**
 * What the agent describes agrees with what it serves.
 *
 * <p>Porelo calls only the functions a describe names: one served but not named is never asked for,
 * so the sign-in import or the log reading silently stops working; one named but not served fails
 * in the middle of a task.
 */
class AgyAgentDescribeTest {

    private final Agent agent = new AgyAgent();

    /** One call per function of the agent contract, with harmless input. */
    private static final Map<String, Consumer<Agent>> CALLS =
            Map.ofEntries(
                    Map.entry("definition", Agent::definition),
                    Map.entry(
                            "build-command", a -> a.headlessCommand(RunRequest.of("echo marker"))),
                    Map.entry("extract-credential", Agent::credentialExtractor),
                    Map.entry("find", Agent::finder),
                    Map.entry("container-setup", Agent::containerSetup),
                    Map.entry("format-log", Agent::logFormatter),
                    Map.entry("ended", a -> a.ended("{}")),
                    Map.entry("tool-events", a -> a.toolEvents("{}")),
                    Map.entry("image-layer", Agent::imageLayer),
                    Map.entry("headless", Agent::headless),
                    Map.entry(
                            "read-usage",
                            a ->
                                    a.readUsage(
                                            "/v1/messages",
                                            "{}",
                                            false,
                                            List.of("{}"),
                                            200,
                                            Map.of())));

    @Test
    void describesItsAgentServiceUnderAContractPoreloKnows() {

        final AdapterDescription description = agent.describe();

        assertThatCode(() -> description.checked(AgentContracts.KNOWN))
                .as("Porelo refuses a describe its known contracts do not accept")
                .doesNotThrowAnyException();
        assertThat(description.adapter())
                .as("the program's name, the one its definition answers")
                .isEqualTo("agy")
                .isEqualTo(agent.definition().name());
        assertThat(description.services())
                .as("one service, the agent")
                .singleElement()
                .satisfies(
                        service -> {
                            assertThat(service.name()).isEqualTo(AgentContracts.AGENT.service());
                            assertThat(service.version()).isEqualTo(AgentContracts.AGENT.major());
                            assertThat(service.minor()).isEqualTo(AgentContracts.AGENT.minor());
                        });
    }

    @Test
    void takesAStoredKeyAndItsImportedSignIn() {

        // Porelo refuses to lend a credential of a kind not named here, so a key a person stored in
        // the vault, or an imported sign-in, would be kept and never usable.
        assertThat(service().credentialKinds())
                .as("credential kinds the agent takes: a stored API key and its imported sign-in")
                .containsExactlyInAnyOrder("api-key", AgyCredentialExtractor.OAUTH);
    }

    @Test
    void servesEveryFunctionItNames() {

        for (final String function : service().functions()) {
            assertThatCode(() -> call(function).accept(agent))
                    .as("function %s is named in the describe, so it must answer", function)
                    .doesNotThrowAnyException();
        }
    }

    @Test
    void namesEveryFunctionItServes() {

        for (final Function function : AgentContracts.AGENT.functions()) {
            if (service().functions().contains(function.name())) {
                continue;
            }
            assertThatExceptionOfType(FunctionNotSupported.class)
                    .as("function %s answers, so the describe must name it", function.name())
                    .isThrownBy(() -> call(function.name()).accept(agent));
        }
    }

    @Test
    void anAgentWithLimitsDescribesAndServesTheSameFunctionsAndKinds() {
        final Agent limited = agent.withLimits(LimitFactors.DEFAULT);
        final AdapterDescription.Service service = limited.describe().services().get(0);

        assertThat(service.functions())
                .as("applying limits preserves the functions Porelo may call")
                .containsExactlyElementsOf(service().functions());
        assertThat(service.credentialKinds())
                .as("applying limits preserves the credentials Porelo may lend")
                .containsExactlyElementsOf(service().credentialKinds());
        for (final String function : service.functions()) {
            assertThatCode(() -> call(function).accept(limited))
                    .as("function %s still answers after applying limits", function)
                    .doesNotThrowAnyException();
        }
    }

    private AdapterDescription.Service service() {
        return agent.describe().services().get(0);
    }

    private static Consumer<Agent> call(final String function) {
        final Consumer<Agent> call = CALLS.get(function);
        assertThat(call)
                .as("this test knows how to call the contract's function %s", function)
                .isNotNull();
        return call;
    }
}
