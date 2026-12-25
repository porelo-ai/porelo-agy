package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.fuin.porelo.agent.impl.agy.AgyConsumerSignInTest.login;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;
import org.fuin.porelo.agent.api.AgentException;
import org.fuin.porelo.agent.api.Credential;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Guards credential disclosure, unsafe file reads, and lost host renewal metadata. */
class AgyCredentialExtractorTest {
    static final String CLIENT_ID = "test-client-id";
    static final String CLIENT_SECRET = "test-client-secret";
    private static final Pattern BINARY_ID = Pattern.compile("test-client-id(-[0-9]+)?");
    private static final Pattern BINARY_SECRET = Pattern.compile("test-client-secret(-[0-9]+)?");
    private static final String ACCESS = "access-secret-marker";
    private static final String REFRESH = "refresh-secret-marker";
    private static final String EXPIRY = "2026-10-22T09:58:00Z";
    @TempDir Path directory;

    @Test
    void everyWholeClientIdAndEverySecretOfTheInstalledCliReachesTheLoginsPick()
            throws IOException {
        writeLogin();
        // A stale pair from an older image's wrapper must not stand in for the CLI's clients.
        Files.writeString(directory.resolve(".client-id"), CLIENT_ID);
        Files.writeString(directory.resolve(".client-secret"), CLIENT_SECRET);
        final String gcpId = "123456789012-" + "a".repeat(32) + ".apps.googleusercontent.com";
        final String consumerId = "1987654321098-" + "b".repeat(32) + ".apps.googleusercontent.com";
        final String consumerSecret = "GOC" + "SPX-" + "c".repeat(28);
        final String gcpSecret = "GOC" + "SPX-" + "d".repeat(28);
        final Path binary =
                Files.writeString(
                        directory.resolve("installed-cli"),
                        consumerSecret
                                + gcpSecret
                                + "\0text"
                                + gcpId
                                + "\0%v"
                                + consumerId
                                + consumerId
                                + "\0"
                                + gcpSecret);
        final Credential credential =
                new AgyCredentialExtractor(binary).extract(directory).orElseThrow();
        assertThat(credential.attributes())
                .as("the login tries each whole id with each secret, in the binary's order")
                .containsEntry(
                        AgyCredentialExtractor.CLIENT_ID_CANDIDATES, gcpId + "\n" + consumerId)
                .containsEntry(
                        AgyCredentialExtractor.CLIENT_SECRET_CANDIDATES,
                        consumerSecret + "\n" + gcpSecret)
                .doesNotContainKeys(Credential.CLIENT_ID, Credential.CLIENT_SECRET);
    }

    @Test
    void aConsumerSignInRetainsEveryHostRenewalAttribute() throws IOException {
        writeLogin();
        Files.writeString(directory.resolve(".client-ids"), "\n" + CLIENT_ID + "\n");
        Files.writeString(directory.resolve(".client-secrets"), "\n" + CLIENT_SECRET + "\n");
        assertCredential(extractor().extract(directory).orElseThrow(), EXPIRY);
    }

    // Prevents Porelo's listing of what can be carried from missing the sign-in: it asks per
    // provider and refuses an answer that names none.
    @Test
    void askedForGoogleSignInTheSignInNamesIt() throws IOException {
        writeLogin();
        Files.writeString(directory.resolve(".client-ids"), "\n" + CLIENT_ID + "\n");
        Files.writeString(directory.resolve(".client-secrets"), "\n" + CLIENT_SECRET + "\n");

        assertThat(extractor().extract(directory, "google-sign-in"))
                .map(Credential::provider)
                .contains("google-sign-in");
        assertThat(extractor().extract(directory, "anthropic"))
                .as("another provider is answered with nothing")
                .isEmpty();
        assertThat(extractor().extract(directory, null))
                .as("asked for none, as before")
                .map(Credential::provider)
                .isEmpty();
    }

    @Test
    void theDefaultExtractorScansTheBinaryTheImageInstalls() {
        // A sign-in whose wrapper left no collected values falls back to the installed CLI; a path
        // the image no longer writes fails that sign-in.
        assertThat(new AgyAgent().imageLayer().asRoot())
                .as("the image installs the CLI where the extractor looks")
                .anyMatch(
                        line ->
                                line.contains(
                                        "\"$staging/antigravity\" "
                                                + AgyCredentialExtractor.INSTALLED_CLI
                                                + ";"));
    }

    @Test
    void theDefaultExtractorDoesNotUseOrEchoUnsafeUserHomeProperties() throws IOException {
        writeLogin();
        final String originalHome = System.getProperty("user.home");
        try {
            System.setProperty("user.home", "access-secret-marker\0/invalid");
            refuses(new AgyCredentialExtractor());
        } finally {
            if (originalHome == null) {
                System.clearProperty("user.home");
            } else {
                System.setProperty("user.home", originalHome);
            }
        }
    }

    private AgyCredentialExtractor extractor() {
        return extractor(directory.resolve("missing-cli"));
    }

    private AgyCredentialExtractor extractor(Path binary) {
        return new AgyCredentialExtractor(binary, BINARY_ID, BINARY_SECRET);
    }

    private void refuses(AgyCredentialExtractor extractor) {
        assertThatThrownBy(() -> extractor.extract(directory))
                .as("unusable sign-in input fails closed")
                .isInstanceOf(AgentException.class)
                .hasNoCause()
                .satisfies(
                        error -> {
                            final StringWriter trace = new StringWriter();
                            error.printStackTrace(new PrintWriter(trace));
                            assertThat(trace.toString())
                                    .as(
                                            "messages, causes, and suppressed errors never repeat credential bytes")
                                    .doesNotContain(
                                            ACCESS, REFRESH, "too-short", CLIENT_ID, CLIENT_SECRET);
                        });
    }

    private void writeLogin() throws IOException {
        write(login(ACCESS, REFRESH, EXPIRY));
    }

    private void writeClientMetadata() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        Files.writeString(directory.resolve(".client-secrets"), CLIENT_SECRET);
    }

    private void write(String json) throws IOException {
        Files.writeString(directory.resolve("antigravity-oauth-token-unified"), json);
        Files.writeString(directory.resolve("antigravity-oauth-token-unified-session"), "");
    }

    private static void assertCredential(Credential credential, String expiry) {
        assertThat(credential.type()).as("a consumer sign-in is OAuth").isEqualTo("oauth");
        assertThat(credential.secret())
                .as("the broker receives the access token")
                .isEqualTo(ACCESS);
        assertThat(credential.attributes())
                .as("the host receives the renewal attributes and every client to pick from")
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of(
                                Credential.REFRESH_TOKEN,
                                REFRESH,
                                Credential.EXPIRES_AT,
                                Long.toString(Instant.parse(expiry).toEpochMilli()),
                                Credential.TOKEN_URL,
                                "https://oauth2.googleapis.com/token",
                                AgyCredentialExtractor.CLIENT_ID_CANDIDATES,
                                CLIENT_ID,
                                AgyCredentialExtractor.CLIENT_SECRET_CANDIDATES,
                                CLIENT_SECRET));
        assertThat(credential.toString())
                .as("credential diagnostics remain redacted")
                .doesNotContain(ACCESS, REFRESH, CLIENT_SECRET);
    }
}
