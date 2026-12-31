package org.fuin.porelo.agent.impl.agy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.fuin.porelo.agent.api.AgentException;
import org.fuin.porelo.agent.support.BoundedFiles;
import org.fuin.porelo.contracts.base.Json;
import org.fuin.porelo.contracts.base.JsonException;

/** A validated consumer sign-in, read without exposing credential bytes in diagnostics. */
record AgyConsumerSignIn(String access, String refresh, String expiresAt) {
    /** The token file of an Antigravity CLI before 1.6.0; its sign-in is not taken. */
    static final String TOKEN_FILE = "antigravity-oauth-token";

    /** The token file of a sign-in made with Antigravity CLI 1.6.0; a brokered task gets it. */
    static final String UNIFIED_TOKEN_FILE = "antigravity-oauth-token-unified";

    /** Empty; while it is there, Antigravity CLI uses only the unified sign-in. */
    static final String UNIFIED_SESSION_FILE = "antigravity-oauth-token-unified-session";

    /** Longest token file read, in bytes; a larger one is refused. */
    static final int MAX_TOKEN_BYTES = 1024 * 1024;

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9._~+/-]+=*");

    static Optional<AgyConsumerSignIn> read(Path configDirectory) {
        return readIn(AgyOAuthClientScanner.realDirectory(configDirectory));
    }

    /**
     * Reads the sign-in from a directory already resolved and checked by {@link
     * AgyOAuthClientScanner#realDirectory}, so a caller that also scans reads both from one place.
     *
     * @param directory The real configuration directory.
     * @return The sign-in, or empty when the directory holds none.
     * @throws AgentException If the sign-in in use is an older CLI's: a task presents every sign-in
     *     as the present CLI's, which that one is not.
     */
    static Optional<AgyConsumerSignIn> readIn(Path directory) {
        final Path file = tokenFile(directory);
        if (isOlder(file)) {
            // Read rather than looked for: a file that cannot be reached is refused, never "none".
            if (BoundedFiles.requireRegular(
                            file, MAX_TOKEN_BYTES, "Antigravity CLI OAuth token file")
                    .isPresent()) {
                throw new AgentException(
                        "this Google sign-in comes from an older Antigravity CLI and is not taken;"
                                + " sign in again with 'porelo vault login agy --force'");
            }
            return Optional.empty();
        }
        return BoundedFiles.requireRegular(
                        file, MAX_TOKEN_BYTES, "Antigravity CLI OAuth token file")
                .map(AgyConsumerSignIn::parse);
    }

    /**
     * Returns the file that holds the sign-in Antigravity CLI uses, chosen as the CLI does: the
     * unified one while its session file is there, else the older one.
     *
     * @param directory The configuration directory.
     * @return The file, which may be missing.
     */
    static Path tokenFile(final Path directory) {
        return directory.resolve(
                Files.exists(directory.resolve(UNIFIED_SESSION_FILE), LinkOption.NOFOLLOW_LINKS)
                        ? UNIFIED_TOKEN_FILE
                        : TOKEN_FILE);
    }

    /**
     * Returns whether a token file is an older CLI's, whose sign-in is not taken.
     *
     * @param tokenFile What {@link #tokenFile} returned.
     * @return Whether it is.
     */
    static boolean isOlder(final Path tokenFile) {
        return tokenFile.endsWith(TOKEN_FILE);
    }

    /**
     * Returns the consumer sign-in a token file holds, exactly as the extractor reads it.
     *
     * @param bytes The token file's content.
     * @return The sign-in.
     * @throws AgentException If the file holds no sign-in of this form; never with its content.
     */
    static AgyConsumerSignIn parse(byte[] bytes) {
        final Map<?, ?> root = object(new String(bytes, StandardCharsets.UTF_8));
        if (!"consumer".equals(root.get("auth_method"))
                || !(root.get("token") instanceof Map<?, ?> token)) {
            throw new AgentException(
                    "Antigravity CLI credential must hold a consumer OAuth sign-in");
        }
        return new AgyConsumerSignIn(
                token(token, "access_token"), token(token, "refresh_token"), expiry(token));
    }

    @Override
    public String toString() {
        // A record's own text would name both tokens.
        return "AgyConsumerSignIn[expiresAt=" + expiresAt + "]";
    }

    private static Map<?, ?> object(String json) {
        final Object parsed;
        try {
            parsed = Json.parse(json);
        } catch (JsonException exception) {
            // Parser diagnostics can repeat credential-bearing input.
            throw new AgentException("Cannot parse Antigravity CLI OAuth credential JSON");
        }
        if (!(parsed instanceof Map<?, ?> fields)) {
            throw new AgentException("Antigravity CLI OAuth credential JSON must be an object");
        }
        return fields;
    }

    private static String required(Map<?, ?> fields, String key) {
        if (!(fields.get(key) instanceof String value) || value.isBlank()) {
            throw new AgentException(
                    "Antigravity CLI OAuth credential is missing a required field: " + key);
        }
        return value;
    }

    private static String token(Map<?, ?> fields, String key) {
        final String value = required(fields, key);
        if (!TOKEN.matcher(value).matches()) {
            throw new AgentException(
                    "Antigravity CLI OAuth credential has an unusable token field: " + key);
        }
        return value;
    }

    private static String expiry(Map<?, ?> token) {
        final String expiry = required(token, "expiry");
        try {
            final long milliseconds = Instant.parse(expiry).toEpochMilli();
            if (milliseconds <= 0 || milliseconds > 999_999_999_999_999L) {
                throw new ArithmeticException();
            }
            return Long.toString(milliseconds);
        } catch (DateTimeException | ArithmeticException exception) {
            throw new AgentException("Antigravity CLI OAuth credential has an unusable expiry");
        }
    }
}
