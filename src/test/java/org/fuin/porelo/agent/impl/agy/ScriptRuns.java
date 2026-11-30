package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Runs a script with bash as the runner does, so a test proves what the script does rather than
 * that its text is there.
 */
final class ScriptRuns {

    /** Long enough for any step script run against stubs, short enough to fail a hang quickly. */
    static final Duration LIMIT = Duration.ofSeconds(30);

    private ScriptRuns() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * How a step's script ended.
     *
     * @param exit Its exit code.
     * @param output What it wrote to standard output and standard error, together.
     */
    record Run(int exit, String output) {}

    /**
     * Runs a script with bash in a directory, with the given variables added to the environment,
     * and fails when it has not ended within the limit.
     *
     * @param script The step's script.
     * @param dir Its working directory, which also holds the script and its output.
     * @param env Variables added to the environment, replacing one of the same name.
     * @param limit How long it may run.
     * @return How it ended.
     * @throws IOException The script cannot be written or started.
     * @throws InterruptedException Interrupted while waiting.
     */
    static Run run(
            final String script,
            final Path dir,
            final Map<String, String> env,
            final Duration limit)
            throws IOException, InterruptedException {
        final Path file = dir.resolve("step.sh");
        Files.writeString(file, script);
        // To a file, not a pipe: reading a pipe to its end would wait out a hang before the limit.
        final Path log = dir.resolve("step.log");
        final ProcessBuilder builder =
                new ProcessBuilder("bash", file.toString())
                        .directory(dir.toFile())
                        .redirectErrorStream(true)
                        .redirectOutput(log.toFile());
        builder.environment().putAll(env);
        final Process process = builder.start();
        final boolean ended = process.waitFor(limit.toMillis(), TimeUnit.MILLISECONDS);
        if (!ended) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            process.waitFor();
        }
        final String output = Files.readString(log, StandardCharsets.UTF_8);
        assertThat(ended).as("the step ends within %s; it wrote:%n%s", limit, output).isTrue();
        return new Run(process.exitValue(), output);
    }
}
