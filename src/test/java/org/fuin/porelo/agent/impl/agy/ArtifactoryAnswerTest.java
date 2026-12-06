package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs {@code artifactory.sh}'s calls with the real {@code curl} against a stand-in Artifactory on
 * a loopback port: what a refusal prints, which answers are tried again and how long each attempt
 * may take. Self-contained, so the same test can stand beside every copy of the helper.
 */
class ArtifactoryAnswerTest {

    private static final String TOKEN = "tok-5b1d2e9f-never-printed";

    private static final String REFUSAL =
            "{\"errors\":[{\"status\":403,\"message\":\"marker-forbidden\"}]}";

    private record Answer(int status, Map<String, String> headers, String body, long delayMs) {}

    private final Deque<Answer> answers = new ArrayDeque<>();

    private final AtomicInteger requests = new AtomicInteger();

    private HttpServer server;

    @BeforeEach
    void startTheStandIn() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext(
                "/",
                exchange -> {
                    requests.incrementAndGet();
                    final Answer answer;
                    synchronized (answers) {
                        answer =
                                answers.isEmpty()
                                        ? new Answer(500, Map.of(), "", 0)
                                        : answers.poll();
                    }
                    // A positive delay comes before the headers, a negative one after part of the
                    // body.
                    pause(answer.delayMs());
                    exchange.getRequestBody().readAllBytes();
                    answer.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
                    final byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
                    final long length = answer.delayMs() < 0 ? body.length + 1000 : body.length;
                    exchange.sendResponseHeaders(answer.status(), length == 0 ? -1 : length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(body);
                        out.flush();
                        pause(-answer.delayMs());
                    } catch (IOException ex) {
                        // The client gave up on a stalled answer; nothing is left to send.
                    }
                });
        server.start();
    }

    @AfterEach
    void stopTheStandIn() {
        server.stop(0);
    }

    private static void pause(final long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void theTokenInArtifactorysAnswerIsPrintedAsStars(@TempDir final Path dir) throws Exception {
        answers.add(
                new Answer(
                        403,
                        Map.of(),
                        "{\"errors\":[{\"status\":403,\"message\":\"bad token " + TOKEN + "\"}]}",
                        0));

        final Result run = run(dir, "art_api GET /api/storage/porelo-dist-deb", Map.of());

        assertThat(run.exit()).as("exit after a 403:%n%s", run.output()).isNotZero();
        assertThat(run.output())
                .as("Artifactory's message with the token it echoed replaced")
                .contains("bad token ***")
                .doesNotContain(TOKEN);
    }

    @Test
    void aTokenWhereTheAnswerIsCutIsNotPrintedInPart(@TempDir final Path dir) throws Exception {
        answers.add(new Answer(403, Map.of(), "x".repeat(290) + TOKEN, 0));

        final Result run = run(dir, "art_api GET /api/storage/porelo-dist-deb", Map.of());

        assertThat(run.exit()).as("exit after a 403:%n%s", run.output()).isNotZero();
        assertThat(run.output())
                .as("the body cut to its first 300 characters, the token replaced before the cut")
                .contains("x***")
                .doesNotContain(TOKEN.substring(0, 8));
    }

    @Test
    void aRefusedReadUnderATraceNeverShowsTheToken(@TempDir final Path dir) throws Exception {
        answers.add(new Answer(403, Map.of("Retry-After", "30"), REFUSAL, 0));

        final Result run =
                run(
                        dir,
                        """
                        set -x
                        art_read "$JF_URL/artifactory/porelo-dist-deb/dists/releases/Packages" index || echo refused
                        """,
                        Map.of());

        assertThat(run.output())
                .as("the traced step, the token in its environment")
                .contains("HTTP 403: marker-forbidden", "refused")
                .doesNotContain(TOKEN);
    }

    @Test
    void anAnswerCutAfterItsHeadersIsTriedAgain(@TempDir final Path dir) throws Exception {
        answers.add(new Answer(200, Map.of(), "part", -20_000));
        answers.add(new Answer(200, Map.of(), "OK", 0));

        final Result run = run(dir, "art_api GET /api/system/ping", Map.of("ART_ATTEMPT", "2"));

        assertThat(run.exit()).as("exit after a cut answer then 200:%n%s", run.output()).isZero();
        assertThat(run.output())
                .as("the cut answer was no answer, the second one counted")
                .contains("did not take", "OK")
                .doesNotContain("refused");
        assertThat(requests.get()).as("requests").isEqualTo(2);
    }

    @Test
    void aMissingPathIsARefusalForACallWithTheToken(@TempDir final Path dir) throws Exception {
        answers.add(new Answer(404, Map.of(), "", 0));

        final Result run = run(dir, "art_api GET /api/storage/no-such-repository", Map.of());

        assertThat(run.exit()).as("exit after a 404:%n%s", run.output()).isNotZero();
        assertThat(run.output())
                .as("a 404 of a call with the token is an error, not a wait")
                .contains("::error::Artifactory has no", "HTTP 404");
    }

    @Test
    void aRefusalIsNotTriedAgainAndSaysWhatArtifactoryAnswered(@TempDir final Path dir)
            throws Exception {
        answers.add(new Answer(403, Map.of("Retry-After", "30"), REFUSAL, 0));

        final Result run = run(dir, "art_api GET /api/storage/porelo-dist-deb", Map.of());

        assertThat(run.exit()).as("exit after a 403:%n%s", run.output()).isNotZero();
        assertThat(run.output())
                .as("the step's output names Artifactory's status, message and Retry-After")
                .contains("HTTP 403", "marker-forbidden", "Retry-After 30 s")
                .doesNotContain(TOKEN);
        assertThat(requests.get())
                .as("requests after a 403, which is not tried again")
                .isEqualTo(1);
    }

    @Test
    void anUnavailableServiceIsTriedAgainAndItsNextAnswerTaken(@TempDir final Path dir)
            throws Exception {
        answers.add(new Answer(503, Map.of(), "down for marker-maintenance", 0));
        answers.add(new Answer(200, Map.of(), "OK", 0));

        final Result run = run(dir, "art_api GET /api/system/ping", Map.of());

        assertThat(run.exit()).as("exit after 503 then 200:%n%s", run.output()).isZero();
        assertThat(run.output())
                .as("the warning on the first attempt, then the second answer's body")
                .contains("HTTP 503: down for marker-maintenance", "OK")
                .doesNotContain(TOKEN);
        assertThat(requests.get()).as("requests").isEqualTo(2);
    }

    @Test
    void aRetryAfterIsWaitedBeforeTheNextAttempt(@TempDir final Path dir) throws Exception {
        answers.add(new Answer(429, Map.of("Retry-After", "2"), REFUSAL, 0));
        answers.add(new Answer(200, Map.of(), "OK", 0));

        final long begun = System.nanoTime();
        final Result run = run(dir, "art_api GET /api/system/ping", Map.of());
        final long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - begun);

        assertThat(run.exit()).as("exit after 429 then 200:%n%s", run.output()).isZero();
        assertThat(run.output())
                .as("the warning names the wait Artifactory asked for")
                .contains("Retry-After 2 s", "trying again in 2 s");
        assertThat(seconds)
                .as("seconds the call took, the Retry-After waited")
                .isGreaterThanOrEqualTo(2);
    }

    @Test
    void aStalledAnswerIsCutAtTheAttemptLimitAndTriedAgain(@TempDir final Path dir)
            throws Exception {
        answers.add(new Answer(200, Map.of(), "late", 20_000));
        answers.add(new Answer(200, Map.of(), "OK", 0));

        final Result run = run(dir, "art_api GET /api/system/ping", Map.of("ART_ATTEMPT", "2"));

        assertThat(run.exit()).as("exit after a stall then 200:%n%s", run.output()).isZero();
        assertThat(run.output())
                .as("the first attempt ended without an answer, the second answered")
                .contains("no answer", "OK")
                .doesNotContain("late");
        assertThat(requests.get()).as("requests").isEqualTo(2);
    }

    @Test
    void anUploadThatIsRefusedFailsTheStepWithArtifactorysWords(@TempDir final Path dir)
            throws Exception {
        Files.writeString(dir.resolve("package.deb"), "bytes");
        answers.add(new Answer(403, Map.of(), REFUSAL, 0));

        final Result run =
                run(
                        dir,
                        """
                        art_put package.deb porelo-dist-deb/pool/ "deb.distribution=snapshots"
                        echo went-on
                        """,
                        Map.of());

        assertThat(run.exit()).as("exit of the refused upload:%n%s", run.output()).isNotZero();
        assertThat(run.output())
                .as("the step ended with Artifactory's answer")
                .contains("HTTP 403: marker-forbidden")
                .doesNotContain("went-on", TOKEN);
    }

    @Test
    void anIndexNotThereYetIsTold(@TempDir final Path dir) throws Exception {
        answers.add(new Answer(404, Map.of(), "", 0));

        final Result run =
                run(
                        dir,
                        """
                        status=0
                        art_read "$JF_URL/artifactory/porelo-dist-deb/dists/x/Packages" index || status=$?
                        echo "status=$status"
                        """,
                        Map.of());

        assertThat(run.exit()).as("exit of the step:%n%s", run.output()).isZero();
        assertThat(run.output()).as("art_read's answer to a 404").contains("status=3", "HTTP 404");
    }

    private record Result(int exit, String output) {}

    private Result run(final Path dir, final String calls, final Map<String, String> env)
            throws IOException, InterruptedException {
        final Path scripts = Files.createDirectories(dir.resolve(".github/scripts"));
        Files.copy(Path.of(".github/scripts/artifactory.sh"), scripts.resolve("artifactory.sh"));
        final Path fetch = Files.createDirectories(dir.resolve(".github/actions/porelo-fetch"));
        Files.copy(Path.of(".github/actions/porelo-fetch/pinned.sh"), fetch.resolve("pinned.sh"));
        final Path step = dir.resolve("step.sh");
        Files.writeString(
                step,
                String.join(
                        "\n",
                        List.of(
                                ". .github/scripts/artifactory.sh",
                                "pinned_pause() { [ \"$1\" -lt 3 ] && echo 0; }",
                                "art_login",
                                calls)));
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
        builder.environment().put("JF_URL", "http://127.0.0.1:" + server.getAddress().getPort());
        builder.environment().put("JF_ACCESS_TOKEN", TOKEN);
        builder.environment().putAll(env);
        final Process process = builder.start();
        final String output =
                new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).as("the step ended within 60 s").isTrue();
        return new Result(process.exitValue(), output);
    }
}
