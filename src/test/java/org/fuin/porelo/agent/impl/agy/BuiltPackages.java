package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Finds the packages the {@code dist} profile built and reads them with the system's tools. */
final class BuiltPackages {

    private static final Path TARGET = Path.of(System.getProperty("porelo.target", "target"));

    private BuiltPackages() {}

    /**
     * The newest file in the target directory whose name starts and ends so - a build may leave
     * older ones.
     */
    static Path newest(final String prefix, final String suffix) throws IOException {
        try (Stream<Path> files = Files.list(TARGET)) {
            return files.filter(
                            f ->
                                    f.getFileName().toString().startsWith(prefix)
                                            && f.getFileName().toString().endsWith(suffix))
                    .max(
                            (a, b) ->
                                    Long.compare(
                                            a.toFile().lastModified(), b.toFile().lastModified()))
                    .orElseThrow(
                            () ->
                                    new AssertionError(
                                            "no "
                                                    + prefix
                                                    + "*"
                                                    + suffix
                                                    + " in "
                                                    + TARGET
                                                    + " - built by -Pnative,dist"));
        }
    }

    /**
     * Runs a command and returns what it printed; what it says on stderr only shows when it fails.
     */
    static String run(final String... command) throws IOException, InterruptedException {
        final ProcessBuilder builder = new ProcessBuilder(command);
        builder.environment().put("LC_ALL", "C");
        // To files rather than pipes: reading a pipe to its end would wait out a hang, not the
        // timeout.
        // rpm warns on stderr about a database a query of a package file does not need.
        final Path out = Files.createTempFile("built-package", ".out");
        final Path err = Files.createTempFile("built-package", ".err");
        try {
            final Process process =
                    builder.redirectOutput(out.toFile()).redirectError(err.toFile()).start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new AssertionError(List.of(command) + " did not finish within 30 seconds");
            }
            final String output = Files.readString(out, StandardCharsets.UTF_8);
            assertThat(process.exitValue())
                    .as(
                            "%s: %s%s",
                            List.of(command), output, Files.readString(err, StandardCharsets.UTF_8))
                    .isZero();
            return output;
        } finally {
            Files.deleteIfExists(out);
            Files.deleteIfExists(err);
        }
    }
}
