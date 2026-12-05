package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.regex.Pattern;
import org.fuin.porelo.agent.api.AgentException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Guards client discovery against unsafe reads, missing candidates, and partial matches. */
class AgyOAuthClientScannerTest {
    static final String CLIENT_ID = "test-client-id";
    static final String CLIENT_SECRET = "test-client-secret";
    private static final Pattern BINARY_ID = Pattern.compile("test-client-id(-[0-9]+)?");
    private static final Pattern BINARY_SECRET = Pattern.compile("test-client-secret(-[0-9]+)?");
    private static final String ACCESS = "access-secret-marker";
    private static final String REFRESH = "refresh-secret-marker";
    @TempDir Path directory;

    @Test
    void theWrappersCollectedListsReachTheLoginDistinctAndInOrder() throws IOException {
        Files.writeString(
                directory.resolve(".client-ids"),
                CLIENT_ID + "-2\n" + CLIENT_ID + "\n" + CLIENT_ID + "-2\n");
        Files.writeString(directory.resolve(".client-secrets"), CLIENT_SECRET + "\n");
        Files.writeString(directory.resolve("antigravity"), CLIENT_ID + "-3\0" + CLIENT_SECRET);
        assertThat(scanner().scan(directory))
                .as("the collected lists stand for the CLI, without repeats, in their order")
                .isEqualTo(
                        new AgyOAuthClientScanner.Clients(
                                CLIENT_ID + "-2\n" + CLIENT_ID, CLIENT_SECRET));
    }

    @Test
    void moreThanEightClientsOfOneKindAreRefusedRatherThanTriedAgainstGoogle() throws IOException {
        final StringBuilder ids = new StringBuilder();
        for (int i = 1; i <= 9; i++) {
            ids.append(CLIENT_ID).append('-').append(i).append('\n');
        }
        Files.writeString(directory.resolve(".client-ids"), ids);
        Files.writeString(directory.resolve(".client-secrets"), CLIENT_SECRET);
        refuses(scanner());
        Files.delete(directory.resolve(".client-ids"));
        Files.delete(directory.resolve(".client-secrets"));
        Files.writeString(directory.resolve("antigravity"), ids.toString().replace('\n', '\0'));
        refuses(scanner());
    }

    @Test
    void anIdCutByTheRetainedTailIsNotTakenForAnotherClient() throws IOException {
        final String id = "1987654321098-" + "b".repeat(32) + ".apps.googleusercontent.com";
        final String secret = "GOC" + "SPX-" + "c".repeat(28);
        // The id ends inside the first read, but starts before the 112 bytes kept for the next one.
        final Path binary = directory.resolve("installed-cli");
        Files.write(binary, new byte[8075]);
        Files.writeString(binary, id + "\0" + secret + "\0".repeat(50), StandardOpenOption.APPEND);
        assertThat(new AgyOAuthClientScanner(binary).scan(directory).ids())
                .as("the login is offered the whole id once, never its cut tail as a second client")
                .isEqualTo(id);
    }

    @Test
    void anEmptyCollectedListIsRefusedAsMalformedNotAsAMissingCli() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        Files.writeString(directory.resolve(".client-secrets"), "\n");
        refuses(scanner());
        assertThatThrownBy(() -> scanner().scan(directory))
                .as("the collected file is named, not the CLI it came from")
                .hasMessageContaining(".client-secrets")
                .hasMessageEndingWith("is malformed");
    }

    @Test
    void aLocalBinarySuppliesItsClientsWholeAcrossAChunkBoundary() throws IOException {
        final byte[] prefix = new byte[8190];
        Files.write(directory.resolve("antigravity"), prefix);
        Files.writeString(
                directory.resolve("antigravity"),
                CLIENT_ID + "\0" + CLIENT_SECRET + "\0" + CLIENT_SECRET,
                StandardOpenOption.APPEND);
        assertClients(scanner().scan(directory));
    }

    @Test
    void anExplicitInstalledBinaryCanSupplyTheClientSecret() throws IOException {
        final Path binary =
                Files.writeString(
                        directory.resolve("installed-cli"),
                        "binary\0" + CLIENT_ID + "\0" + CLIENT_SECRET);
        assertClients(scanner(binary).scan(directory));
    }

    @Test
    void anUnmatchedLocalBinaryFallsBackToTheInstalledBinary() throws IOException {
        Files.writeString(directory.resolve("antigravity"), "no OAuth constant here");
        final Path binary =
                Files.writeString(
                        directory.resolve("installed-cli"), CLIENT_ID + "\0" + CLIENT_SECRET);
        assertClients(scanner(binary).scan(directory));
    }

    @Test
    void theCollectedSecretTakesPrecedenceOverAnyBinary() throws IOException {
        writeClientMetadata();
        Files.createDirectory(directory.resolve("antigravity"));
        assertClients(scanner().scan(directory));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "too-short",
                "test-client-secret-that-exceeds-the-sixty-four-character-limit-1234567890",
                "test-client-secret-é",
                "test-client-secret\0",
                "test-client-secret extra"
            })
    void aMalformedCollectedClientSecretCannotFallBackToABinary(String secret) throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        Files.writeString(directory.resolve(".client-secrets"), secret);
        Files.writeString(directory.resolve("antigravity"), CLIENT_ID + "\0" + CLIENT_SECRET);
        refuses(scanner());
    }

    @Test
    void aClientSecretSymlinkCannotReadAnotherFile() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        final Path other = Files.writeString(directory.resolve("other"), CLIENT_SECRET);
        Files.createSymbolicLink(directory.resolve(".client-secrets"), other);
        refuses(scanner());
    }

    @Test
    void aSymlinkedConfigDirectoryCannotRedirectTheScan() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        Files.writeString(directory.resolve(".client-secrets"), CLIENT_SECRET);
        final Path parent = Files.createTempDirectory("agy-link-parent");
        try {
            final Path linked = Files.createSymbolicLink(parent.resolve("linked"), directory);
            assertThatThrownBy(() -> scanner().scan(linked))
                    .as("a linked configuration directory fails closed")
                    .isInstanceOf(AgentException.class);
        } finally {
            Files.deleteIfExists(parent.resolve("linked"));
            Files.deleteIfExists(parent);
        }
    }

    @Test
    void aClientSecretDirectoryIsRefused() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        Files.createDirectory(directory.resolve(".client-secrets"));
        refuses(scanner());
    }

    @Test
    void anOversizedClientSecretIsRefused() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        Files.writeString(directory.resolve(".client-secrets"), CLIENT_SECRET + " ".repeat(4096));
        refuses(scanner());
    }

    @Test
    void anUnreadableClientSecretCannotFallBackToABinary() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        final Path file = Files.writeString(directory.resolve(".client-secrets"), CLIENT_SECRET);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        try {
            // The forge's runner is root, which reads through any mode.
            assumeFalse(Files.isReadable(file), "this account reads through a mode");
            refuses(scanner());
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
    }

    @Test
    void aMissingClientSecretFailsWithTheSafeInstalledCliDiagnostic() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        refuses(scanner());
        assertThatThrownBy(() -> scanner().scan(directory))
                .as("absence names the missing runtime source")
                .hasMessage(
                        "Antigravity CLI OAuth client secret could not be read from the installed CLI");
    }

    @Test
    void aLocalBinarySymlinkOrDirectoryCannotSupplyASecret() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        final Path other = Files.writeString(directory.resolve("other"), CLIENT_SECRET);
        final Path binary = directory.resolve("antigravity");
        Files.createSymbolicLink(binary, other);
        refuses(scanner());
        Files.delete(binary);
        Files.createDirectory(binary);
        refuses(scanner());
    }

    @Test
    void aFallbackBinarySymlinkCannotRedirectTheRead() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        final Path other = Files.writeString(directory.resolve("other"), CLIENT_SECRET);
        final Path link = Files.createSymbolicLink(directory.resolve("fallback"), other);
        refuses(scanner(link));
    }

    @Test
    void aBinaryOfAnySizeSuppliesItsClients() throws IOException {
        // A CLI that grows past any fixed size must still sign in; the scan holds one buffer.
        final Path binary = directory.resolve("antigravity");
        try (var channel =
                Files.newByteChannel(
                        binary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.position(512L * 1024 * 1024 + 1);
            channel.write(
                    java.nio.ByteBuffer.wrap(
                            (CLIENT_ID + "\0" + CLIENT_SECRET)
                                    .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)));
        }
        assertClients(scanner().scan(directory));
    }

    private AgyOAuthClientScanner scanner() {
        return scanner(directory.resolve("missing-cli"));
    }

    private AgyOAuthClientScanner scanner(Path binary) {
        return new AgyOAuthClientScanner(binary, BINARY_ID, BINARY_SECRET);
    }

    private void refuses(AgyOAuthClientScanner scanner) {
        refuses(scanner, directory);
    }

    private void refuses(AgyOAuthClientScanner scanner, Path config) {
        assertThatThrownBy(() -> scanner.scan(config))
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

    private void writeClientMetadata() throws IOException {
        Files.writeString(directory.resolve(".client-ids"), CLIENT_ID);
        Files.writeString(directory.resolve(".client-secrets"), CLIENT_SECRET);
    }

    private static void assertClients(AgyOAuthClientScanner.Clients clients) {
        assertThat(clients)
                .as("both complete client lists reach the login")
                .isEqualTo(new AgyOAuthClientScanner.Clients(CLIENT_ID, CLIENT_SECRET));
    }
}
