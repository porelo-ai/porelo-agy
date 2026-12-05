package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.fuin.porelo.agent.impl.agy.BuiltPackages.newest;
import static org.fuin.porelo.agent.impl.agy.BuiltPackages.run;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.fuin.porelo.agent.api.AgentContracts;
import org.junit.jupiter.api.Test;

/**
 * Whether the packages the build made depend on a Porelo that speaks the agent contract version
 * this adapter is built on, read from the packages.
 *
 * <p>Porelo's package provides {@code porelo-agent-protocol} at the agent contract version it
 * speaks and refuses an agent that describes another, older or newer, so the packages require
 * exactly the API's {@code AgentContracts.AGENT} version. A package that allows another installs
 * beside a Porelo that refuses it at the first task. Run by the {@code dist} profile after jdeb and
 * the rpm plugin.
 */
class PackageProtocolCheck {

    private static final String NAME = "porelo-agent-agy";

    private static final String PROTOCOL = "porelo-agent-protocol";

    @Test
    void theDebDependsOnExactlyTheProtocolVersionBesidePorelo()
            throws IOException, InterruptedException {

        final Path deb = newest(NAME + "_", ".deb");
        final List<String> depends =
                Arrays.stream(run("dpkg-deb", "-f", deb.toString(), "Depends").split(","))
                        .map(relation -> relation.strip().replaceAll("\\s+", " "))
                        .toList();

        assertThat(depends)
                .as("the Depends of %s", deb)
                .contains(PROTOCOL + " (= " + AgentContracts.AGENT.version() + ")");
        assertThat(depends)
                .as("porelo itself among the Depends of %s", deb)
                .anyMatch(relation -> relation.equals("porelo") || relation.startsWith("porelo ("));
        assertThat(depends.stream().filter(relation -> relation.startsWith(PROTOCOL)))
                .as("no other relation on %s in %s", PROTOCOL, deb)
                .hasSize(1);
        assertThat(depends)
                .as("older hosts lack the Google Gemini provider and broker path support")
                .contains("porelo (>= " + minimumPorelo() + ")");
    }

    @Test
    void theRpmRequiresExactlyTheProtocolVersionBesidePorelo()
            throws IOException, InterruptedException {

        final Path rpm = newest(NAME + "-", ".rpm");
        final List<String> requires =
                run("rpm", "-qp", "--requires", rpm.toString())
                        .lines()
                        .map(line -> line.strip().replaceAll("\\s+", " "))
                        .toList();

        assertThat(requires)
                .as("the requirements of %s", rpm)
                .contains(PROTOCOL + " = " + AgentContracts.AGENT.version());
        assertThat(requires)
                .as("porelo itself among the requirements of %s", rpm)
                .anyMatch(line -> line.equals("porelo") || line.startsWith("porelo "));
        assertThat(requires.stream().filter(line -> line.startsWith(PROTOCOL)))
                .as("no other requirement on %s in %s", PROTOCOL, rpm)
                .hasSize(1);
        assertThat(requires)
                .as("rpm must refuse a host that lacks the Google Gemini provider and broker path")
                .contains("porelo >= " + minimumPorelo());
    }

    private static String minimumPorelo() {
        final String version = System.getProperty("porelo.minimum.version", "");
        assertThat(version).as("the host compatibility floor is passed by the build").isNotBlank();
        return version;
    }
}
