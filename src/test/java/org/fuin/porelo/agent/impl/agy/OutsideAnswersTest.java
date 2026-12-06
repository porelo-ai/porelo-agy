package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Reader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

/**
 * Runs workflow steps that call an outside service against a stand-in that refuses, and holds that
 * the step's output carries the service's own answer: its status, message and Retry-After.
 */
class OutsideAnswersTest {

    private static final String INDEXED = "The package is indexed, not merely stored";

    private static final String TOKEN = "tok-8c2a4f1d-never-printed";

    @Test
    void aRefusedIndexReadEndsWithArtifactorysAnswer(@TempDir final Path dir) throws Exception {
        final HttpServer server =
                HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    final byte[] body =
                            "{\"errors\":[{\"status\":403,\"message\":\"marker-revoked\"}]}"
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Retry-After", "30");
                    exchange.sendResponseHeaders(403, body.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
        server.start();
        try {
            final List<String> steps = runs(".github/workflows/build.yml", INDEXED);
            assertThat(steps).as("the index check in the build and the release job").hasSize(2);
            assertThat(steps.get(1))
                    .as("the release job's check, the same as the build job's")
                    .isEqualTo(steps.get(0));
            copyScripts(dir);
            Files.createDirectories(dir.resolve("target"));

            final Result run =
                    run(
                            dir,
                            steps.get(0),
                            Map.of(
                                    "JF_URL",
                                    "http://127.0.0.1:" + server.getAddress().getPort(),
                                    "CHANNEL",
                                    "snapshots"));

            assertThat(run.exit()).as("exit of the step:%n%s", run.output()).isNotZero();
            assertThat(run.output())
                    .as(
                            "the step's output names Artifactory's answer, not a package missing from the index")
                    .contains("HTTP 403", "marker-revoked", "Retry-After 30 s")
                    .doesNotContain("never appeared");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aRefusedReleaseIndexStopsTheReleaseWithArtifactorysAnswer(@TempDir final Path dir)
            throws Exception {
        final HttpServer server = refusing();
        try {
            final List<String> steps = runs(".github/workflows/build.yml", "Publish the packages");
            assertThat(steps).as("the publish step of the build and the release job").hasSize(2);
            copyScripts(dir);
            Files.createDirectories(dir.resolve("target"));

            final Result run =
                    run(
                            dir,
                            steps.get(1),
                            Map.of(
                                    "JF_URL",
                                    "http://127.0.0.1:" + server.getAddress().getPort(),
                                    "CHANNEL",
                                    "releases",
                                    "JF_ACCESS_TOKEN",
                                    TOKEN));

            assertThat(run.exit()).as("exit of the step:%n%s", run.output()).isNotZero();
            assertThat(run.output())
                    .as("the traced step stops with Artifactory's answer and never shows the token")
                    .contains("HTTP 403", "marker-revoked", "Retry-After 30 s")
                    .doesNotContain(TOKEN, "put   ");
        } finally {
            server.stop(0);
        }
    }

    /**
     * A stand-in Artifactory that refuses every request with a 403, a JSON error and a Retry-After.
     */
    private static HttpServer refusing() throws IOException {
        final HttpServer server =
                HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    final byte[] body =
                            "{\"errors\":[{\"status\":403,\"message\":\"marker-revoked\"}]}"
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Retry-After", "30");
                    exchange.sendResponseHeaders(403, body.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
        server.start();
        return server;
    }

    @Test
    void anUpdateRunSaysWhetherTheBillChangedOrCouldNotBeCompared(@TempDir final Path dir)
            throws Exception {
        final List<String> steps =
                runs(".github/workflows/update.yml", "What else changed in the shipped tree");
        assertThat(steps).as("the bill step of the update run").hasSize(1);
        final Path bin = Files.createDirectories(dir.resolve("bin"));
        Files.createDirectories(dir.resolve("target"));
        Files.writeString(dir.resolve("target/cp.txt"), "stand-in.jar");
        final Map<Integer, String> stops = new LinkedHashMap<>();
        stops.put(0, "");
        stops.put(1, "STOP=third-party components or licenses changed\n");
        stops.put(2, "STOP=the published bill could not be compared\n");
        for (final Map.Entry<Integer, String> expected : stops.entrySet()) {
            final int code = expected.getKey();
            final Path java = bin.resolve("java");
            Files.writeString(
                    java, "#!/bin/bash\necho 'marker-bill-said " + code + "'\nexit " + code + "\n");
            Files.setPosixFilePermissions(java, PosixFilePermissions.fromString("rwx------"));
            final Path env = dir.resolve("env-" + code);
            Files.writeString(env, "");

            final Result run =
                    run(
                            dir,
                            steps.get(0),
                            Map.of(
                                    "PATH",
                                    bin
                                            + ":"
                                            + System.getenv().getOrDefault("PATH", "/usr/bin:/bin"),
                                    "GITHUB_ENV",
                                    env.toString(),
                                    "COMPONENTS",
                                    "marker-component"));

            assertThat(run.exit())
                    .as("exit of the step after compare-bills exited %d:%n%s", code, run.output())
                    .isZero();
            assertThat(run.output())
                    .as("compare-bills' own words in the log")
                    .contains("marker-bill-said " + code);
            assertThat(Files.readString(env))
                    .as(
                            "what the step tells the rest of the run after compare-bills exited %d",
                            code)
                    .isEqualTo(expected.getValue());
        }
    }

    @Test
    void aRunThatPublishesNothingSaysOnlyWhatItDid(@TempDir final Path dir) throws Exception {
        final List<String> steps = runs(".github/workflows/build.yml", "Not publishing");
        assertThat(steps).as("the step that says nothing was published").hasSize(1);
        final Map<String, String> env =
                Map.of("EVENT", "workflow_dispatch", "REF", "refs/heads/main");

        final Map<String, String> publishOnly = new LinkedHashMap<>(env);
        publishOnly.put("PUBLISH_ONLY", "true");
        final Result manual = run(dir, steps.get(0), publishOnly);
        assertThat(manual.exit()).as("exit on publish_only:%n%s", manual.output()).isZero();
        assertThat(manual.output())
                .as("what a publish_only run says it did")
                .contains("built here without tests (publish_only)", "kept for no acceptance leg")
                .doesNotContain("tested here", "kept with this run");

        final Map<String, String> ordinary = new LinkedHashMap<>(env);
        ordinary.put("PUBLISH_ONLY", "false");
        final Result built = run(dir, steps.get(0), ordinary);
        assertThat(built.exit()).as("exit on an ordinary run:%n%s", built.output()).isZero();
        assertThat(built.output())
                .as("what an ordinary run says it did")
                .contains(
                        "built and tested here",
                        "kept with this run for any acceptance leg it runs")
                .doesNotContain("without tests");
    }

    private record Result(int exit, String output) {}

    /** The {@code run} text of every step of that name in the workflow, in the file's order. */
    @SuppressWarnings("unchecked")
    private static List<String> runs(final String workflow, final String name) throws IOException {
        final Map<String, Object> root;
        try (Reader reader = Files.newBufferedReader(Path.of(workflow))) {
            root = new Yaml().load(reader);
        }
        final List<String> found = new ArrayList<>();
        final Map<String, Object> jobs = (Map<String, Object>) root.get("jobs");
        for (final Object job : jobs.values()) {
            final Object steps = ((Map<String, Object>) job).get("steps");
            if (steps == null) {
                continue;
            }
            for (final Object step : (List<Object>) steps) {
                final Map<String, Object> s = (Map<String, Object>) step;
                if (name.equals(s.get("name"))) {
                    found.add((String) s.get("run"));
                }
            }
        }
        return found;
    }

    /**
     * The helpers a step sources, with pinned_pause cut to one try again so a refusal ends quickly.
     */
    private static void copyScripts(final Path dir) throws IOException {
        final Path scripts = Files.createDirectories(dir.resolve(".github/scripts"));
        Files.copy(Path.of(".github/scripts/artifactory.sh"), scripts.resolve("artifactory.sh"));
        final Path fetch = Files.createDirectories(dir.resolve(".github/actions/porelo-fetch"));
        Files.writeString(
                fetch.resolve("pinned.sh"),
                Files.readString(Path.of(".github/actions/porelo-fetch/pinned.sh"))
                        + "\npinned_pause() { [ \"$1\" -lt 2 ] && echo 0; }\n");
    }

    private static Result run(final Path dir, final String script, final Map<String, String> env)
            throws IOException, InterruptedException {
        final Path step = dir.resolve("step.sh");
        Files.writeString(step, script);
        final Path tmp = Files.createDirectories(dir.resolve("tmp"));
        final ProcessBuilder builder =
                new ProcessBuilder("bash", "--noprofile", "--norc", "-e", step.toString())
                        .directory(dir.toFile())
                        .redirectErrorStream(true);
        builder.environment().clear();
        builder.environment().put("PATH", System.getenv().getOrDefault("PATH", "/usr/bin:/bin"));
        builder.environment().put("HOME", dir.toString());
        builder.environment().put("TMPDIR", tmp.toString());
        builder.environment().put("LC_ALL", "C");
        builder.environment().putAll(env);
        final Process process = builder.start();
        final String output =
                new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("the step ended within 60 s").isTrue();
        return new Result(process.exitValue(), output);
    }
}
