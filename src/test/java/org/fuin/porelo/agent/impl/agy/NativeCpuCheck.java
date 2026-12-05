package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Whether the native binary starts on any x86-64 CPU.
 *
 * <p>porelo-release's {@code check-linkage} holds the binary's libraries and symbol versions to
 * what the packages declare; it does not read the CPU features the image was built for, so this
 * stays until it does.
 *
 * <p>Not a unit test: the binary exists only after native-image, which runs at {@code package}. The
 * {@code dist} profile runs this class through failsafe, by name, so neither the unit tests nor the
 * acceptance suite pick it up.
 */
class NativeCpuCheck {

    /** What native-image prints when a CPU lacks a feature the image was built for. */
    private static final Pattern REQUIRED =
            Pattern.compile("required by the image: \\[([A-Z0-9_, ]+)\\]");

    /**
     * The x86-64 baseline, and the whole of what the binary may need: every native image runs on
     * any x86-64 CPU. native-image's default is v3, and a pre-Haswell CPU or a VM with a
     * conservative CPU model would install the package and then not start it.
     */
    static final Set<String> BASELINE = Set.of("CMOV", "CX8", "FXSR", "MMX", "SSE", "SSE2");

    @Test
    void theBinaryStartsOnAnyX8664Cpu() throws IOException {

        final Path binary = Path.of(System.getProperty("porelo.native.binary", ""));
        assertThat(Files.isRegularFile(binary)).as("%s - built by -Pnative", binary).isTrue();

        assertThat(cpuProblems(new String(Files.readAllBytes(binary), StandardCharsets.ISO_8859_1)))
                .isEmpty();
    }

    /**
     * Returns the CPU features the binary requires beyond the x86-64 baseline.
     *
     * @param binary The binary's bytes, as text.
     * @return One sentence per feature; empty when any x86-64 CPU runs it.
     */
    static List<String> cpuProblems(final String binary) {
        final Matcher required = REQUIRED.matcher(binary);
        if (!required.find()) {
            return List.of(
                    "the binary names no CPU requirement - native-image's message was not found");
        }
        final List<String> problems = new ArrayList<>();
        for (final String feature : required.group(1).split(",\\s*")) {
            if (!BASELINE.contains(feature.strip())) {
                problems.add(
                        feature.strip()
                                + " is required, so a CPU without it cannot start the agent");
            }
        }
        return problems;
    }
}
