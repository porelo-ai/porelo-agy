package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.fuin.porelo.agent.impl.agy.AgyCredentialExtractorTest.CLIENT_ID;
import static org.fuin.porelo.agent.impl.agy.AgyCredentialExtractorTest.CLIENT_SECRET;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.fuin.porelo.agent.api.AgentException;
import org.fuin.porelo.contracts.base.Json;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Guards consumer sign-in validation, bounded reads, and safe credential diagnostics. */
class AgyConsumerSignInTest {
    private static final String ACCESS = "access-secret-marker";
    private static final String REFRESH = "refresh-secret-marker";
    private static final String EXPIRY = "2026-10-22T09:58:00Z";
    @TempDir Path directory;

    @BeforeEach
    void openTheSession() throws IOException {
        Files.createFile(directory.resolve("antigravity-oauth-token-unified-session"));
    }

    @Test
    void aMissingLoginLeavesNothingToImport() {
        assertThat(AgyConsumerSignIn.read(directory))
                .as("an unfinished login has no credential")
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "2026-10-22T11:58:00.123456789+02:00",
                "1970-01-01T00:00:00.001Z",
                "+33658-09-27T01:46:39.999Z"
            })
    void anOffsetOrFractionalExpiryIsConvertedToEpochMilliseconds(String expiry)
            throws IOException {
        write(login(ACCESS, REFRESH, expiry));
        final AgyConsumerSignIn signIn = AgyConsumerSignIn.read(directory).orElseThrow();
        assertThat(signIn.access()).as("the access token is retained").isEqualTo(ACCESS);
        assertThat(signIn.refresh()).as("the refresh token is retained").isEqualTo(REFRESH);
        assertThat(signIn.expiresAt())
                .as("expiry is converted to epoch milliseconds")
                .isEqualTo(Long.toString(Instant.parse(expiry).toEpochMilli()));
        assertThat(signIn.toString())
                .as("sign-in diagnostics remain redacted")
                .doesNotContain(ACCESS, REFRESH);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "[]",
                "null",
                "{\"auth_method\":\"enterprise\",\"token\":{}}",
                "{\"auth_method\":\"consumer\",\"token\":null}",
                "{\"auth_method\":\"consumer\",\"token\":[]}",
                "{\"access-secret-marker\":1,\"access-secret-marker\":2}",
                "{\"refresh-secret-marker\":"
            })
    void anInvalidRecordFailsWithoutLeakingParserInput(String json) throws IOException {
        write(json);
        refuses(directory);
    }

    @ParameterizedTest
    @ValueSource(strings = {"access_token", "refresh_token", "expiry"})
    void missingBlankOrNonStringFieldsCannotEnterTheVault(String field) throws IOException {
        for (final Object value : java.util.Arrays.asList(null, "", " ", 42, Map.of())) {
            final Map<String, Object> token = token(ACCESS, REFRESH, EXPIRY);
            if (value == null) {
                token.remove(field);
            } else {
                token.put(field, value);
            }
            write(Json.write(Map.of("auth_method", "consumer", "token", token)));
            refuses(directory);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"access_token", "refresh_token"})
    void unsafeTokensCannotReachTheBrokerOrRenewalRequest(String field) throws IOException {
        for (final String suffix :
                new String[] {" ", "\t", "\n", "\r", "\"", "\\", "\0", "é", ":header"}) {
            final Map<String, Object> token = token(ACCESS, REFRESH, EXPIRY);
            token.put(field, token.get(field) + suffix);
            write(Json.write(Map.of("auth_method", "consumer", "token", token)));
            refuses(directory);
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "access-secret-marker",
                "1970-01-01T00:00:00Z",
                "1969-12-31T23:59:59Z",
                "+33658-09-27T01:46:40Z",
                "+999999999-12-31T23:59:59Z"
            })
    void anUnparseableOrOutOfRangeExpiryCannotDisableRenewal(String expiry) throws IOException {
        write(login(ACCESS, REFRESH, expiry));
        refuses(directory);
    }

    // Prevents the older form from being stored: a task would present it to Google as the new one.
    @Test
    void aSignInOfAnOlderCliIsRefusedAndSaysToSignInAgain() throws IOException {
        Files.delete(directory.resolve("antigravity-oauth-token-unified-session"));
        Files.writeString(
                directory.resolve("antigravity-oauth-token"), login(ACCESS, REFRESH, EXPIRY));
        assertThatThrownBy(() -> AgyConsumerSignIn.read(directory))
                .as("the person learns why and what to do")
                .isInstanceOf(AgentException.class)
                .hasMessageContaining("older Antigravity CLI")
                .hasMessageContaining("porelo vault login agy --force");
        refuses(directory);
    }

    // Prevents a directory that cannot be searched from being said to hold no sign-in.
    @Test
    void aDirectoryThatCannotBeSearchedIsRefused() throws IOException {
        assumeFalse(
                "root".equals(System.getProperty("user.name")), "root searches every directory");
        writeLogin();
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rw-------"));
        try {
            refuses(directory);
        } finally {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        }
    }

    // Prevents an older file left behind from hiding the sign-in the CLI uses.
    @Test
    void anOlderFileBesideTheSignInInUseIsIgnored() throws IOException {
        Files.writeString(
                directory.resolve("antigravity-oauth-token"),
                login("older-access", "older", EXPIRY));
        writeLogin();
        assertThat(AgyConsumerSignIn.read(directory).orElseThrow().access())
                .as("the unified sign-in is the one in use")
                .isEqualTo(ACCESS);
    }

    // Without its session file the CLI is not signed in with it, so its tokens may be a signed-out
    // account's.
    @Test
    void aSignInWithoutItsSessionIsNotUsed() throws IOException {
        writeLogin();
        Files.delete(directory.resolve("antigravity-oauth-token-unified-session"));
        assertThat(AgyConsumerSignIn.read(directory)).as("no session, no sign-in").isEmpty();
    }

    @Test
    void aTokenSymlinkCannotReadAnotherCredential() throws IOException {
        final Path other =
                Files.writeString(directory.resolve("other"), login(ACCESS, REFRESH, EXPIRY));
        Files.createSymbolicLink(directory.resolve("antigravity-oauth-token-unified"), other);
        refuses(directory);
    }

    @Test
    void aDanglingTokenSymlinkIsNotAnUnfinishedLogin() throws IOException {
        Files.createSymbolicLink(
                directory.resolve("antigravity-oauth-token-unified"), directory.resolve("missing"));
        refuses(directory);
    }

    @Test
    void aTokenDirectoryIsNotARegularCredential() throws IOException {
        Files.createDirectory(directory.resolve("antigravity-oauth-token-unified"));
        refuses(directory);
    }

    @Test
    void anOversizedTokenFileCannotExhaustCollection() throws IOException {
        write(login(ACCESS, REFRESH, EXPIRY) + " ".repeat(1024 * 1024));
        refuses(directory);
    }

    @Test
    void unreadableCredentialFilesFailWithoutFilesystemDiagnostics() throws IOException {
        writeLogin();
        final Path file = directory.resolve("antigravity-oauth-token-unified");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        try {
            refuses(directory);
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
    }

    @Test
    void aSymlinkedConfigDirectoryCannotRedirectCredentialCollection() throws IOException {
        writeLogin();
        final Path parent = Files.createTempDirectory("agy-link-parent");
        try {
            final Path linked = Files.createSymbolicLink(parent.resolve("linked"), directory);
            refuses(linked);
        } finally {
            Files.deleteIfExists(parent.resolve("linked"));
            Files.deleteIfExists(parent);
        }
    }

    private void refuses(Path config) {
        assertThatThrownBy(() -> AgyConsumerSignIn.read(config))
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

    private void write(String json) throws IOException {
        Files.writeString(directory.resolve("antigravity-oauth-token-unified"), json);
    }

    static String login(String access, String refresh, String expiry) {
        return Json.write(
                Map.of("auth_method", "consumer", "token", token(access, refresh, expiry)));
    }

    private static Map<String, Object> token(String access, String refresh, String expiry) {
        final Map<String, Object> token = new LinkedHashMap<>();
        token.put("access_token", access);
        token.put("refresh_token", refresh);
        token.put("expiry", expiry);
        return token;
    }
}
