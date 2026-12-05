package org.fuin.porelo.agent.impl.agy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.SequencedSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.fuin.porelo.agent.api.AgentException;

/** Finds the installed CLI's OAuth clients without following links or retaining the binary. */
final class AgyOAuthClientScanner {
    private static final int MAX_CANDIDATES = 8;
    private static final int MAX_CANDIDATE_FILE_BYTES = 4096;
    // The CLI's clients differ in the number of leading digits, so none may be cut.
    private static final Pattern BINARY_CLIENT_ID =
            Pattern.compile("[0-9]{1,20}-[0-9a-z]{16,64}\\.apps\\." + "googleusercontent\\.com");
    private static final Pattern BINARY_CLIENT_SECRET =
            Pattern.compile("GOC" + "SPX-[A-Za-z0-9_-]{28}");
    private static final String NO_CLIENT_ID =
            "Antigravity CLI OAuth client ID could not be read from the installed CLI";
    private static final String NO_CLIENT_SECRET =
            "Antigravity CLI OAuth client secret could not be read from the installed CLI";

    private final Path cliBinary;
    private final Pattern binaryClientId;
    private final Pattern binaryClientSecret;

    AgyOAuthClientScanner(Path cliBinary) {
        this(cliBinary, BINARY_CLIENT_ID, BINARY_CLIENT_SECRET);
    }

    AgyOAuthClientScanner(Path cliBinary, Pattern binaryClientId, Pattern binaryClientSecret) {
        this.cliBinary = cliBinary;
        this.binaryClientId = binaryClientId;
        this.binaryClientSecret = binaryClientSecret;
    }

    Clients scan(Path configDirectory) {
        return scanIn(realDirectory(configDirectory));
    }

    /**
     * Finds the OAuth clients for a directory already resolved and checked by {@link
     * #realDirectory}.
     *
     * @param directory The real configuration directory.
     * @return The client candidates.
     */
    Clients scanIn(Path directory) {
        final String clientIds =
                candidates(directory, ".client-ids", binaryClientId, 112, NO_CLIENT_ID);
        final String clientSecrets =
                candidates(directory, ".client-secrets", binaryClientSecret, 35, NO_CLIENT_SECRET);
        return new Clients(clientIds, clientSecrets);
    }

    record Clients(String ids, String secrets) {
        @Override
        public String toString() {
            return "Clients[redacted]";
        }
    }

    private String candidates(
            Path configDirectory,
            String fileName,
            Pattern pattern,
            int overlap,
            String missingMessage) {
        final String label = "Antigravity CLI collected OAuth client values (" + fileName + ")";
        final Optional<byte[]> collected =
                readSmallFile(configDirectory.resolve(fileName), MAX_CANDIDATE_FILE_BYTES, label);
        SequencedSet<String> found;
        if (collected.isPresent()) {
            found = collectedCandidates(collected.orElseThrow(), pattern, label);
            if (found.isEmpty()) {
                throw new AgentException(label + " is malformed");
            }
        } else {
            found =
                    scanBinary(
                            configDirectory.resolve("antigravity"),
                            pattern,
                            overlap,
                            missingMessage);
            if (found.isEmpty()) {
                found = scanBinary(cliBinary, pattern, overlap, missingMessage);
            }
        }
        if (found.isEmpty()) {
            throw new AgentException(missingMessage);
        }
        return String.join("\n", found);
    }

    private static SequencedSet<String> collectedCandidates(
            byte[] bytes, Pattern pattern, String label) {
        final SequencedSet<String> found = new LinkedHashSet<>();
        for (final String line : new String(bytes, StandardCharsets.US_ASCII).split("\n", -1)) {
            if (line.isEmpty()) {
                continue;
            }
            if (!pattern.matcher(line).matches()) {
                throw new AgentException(label + " is malformed");
            }
            found.add(line);
            refuseTooMany(found);
        }
        return found;
    }

    private static void refuseTooMany(SequencedSet<String> found) {
        if (found.size() > MAX_CANDIDATES) {
            throw new AgentException(
                    "Antigravity CLI holds more than "
                            + MAX_CANDIDATES
                            + " OAuth client values of one kind");
        }
    }

    static Optional<byte[]> readSmallFile(Path file, int limit, String label) {
        try {
            if (!regularFile(file, label)) {
                return Optional.empty();
            }
            try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                final byte[] bytes = input.readNBytes(limit + 1);
                if (bytes.length > limit) {
                    throw new AgentException(label + " exceeds the collection size limit");
                }
                return Optional.of(bytes);
            }
        } catch (IOException | SecurityException exception) {
            throw new AgentException(label + " could not be read");
        }
    }

    private static boolean regularFile(Path file, String label) throws IOException {
        final BasicFileAttributes attributes;
        try {
            attributes =
                    Files.readAttributes(
                            file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException exception) {
            return false;
        }
        if (!attributes.isRegularFile()) {
            throw new AgentException(label + " must be a regular file, not a link");
        }
        file.toRealPath(LinkOption.NOFOLLOW_LINKS);
        return true;
    }

    static Path realDirectory(Path configDirectory) {
        try {
            final BasicFileAttributes attributes =
                    Files.readAttributes(
                            configDirectory, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory()) {
                throw new AgentException(
                        "Antigravity CLI configuration directory must be a directory, not a link");
            }
            return configDirectory.toRealPath(LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | SecurityException exception) {
            throw new AgentException(
                    "Antigravity CLI configuration directory could not be verified");
        }
    }

    private static SequencedSet<String> scanBinary(
            Path file, Pattern pattern, int overlap, String missingMessage) {
        try {
            final SequencedSet<String> found = new LinkedHashSet<>();
            if (!regularFile(file, "Antigravity CLI binary")) {
                return found;
            }
            try (InputStream input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
                final byte[] buffer = new byte[8192];
                String tail = "";
                int count;
                while ((count = input.read(buffer)) != -1) {
                    final String chunk =
                            tail + new String(buffer, 0, count, StandardCharsets.ISO_8859_1);
                    final Matcher match = pattern.matcher(chunk);
                    while (match.find()) {
                        // A match lying wholly in the retained tail was taken from the read before.
                        if (match.end() > tail.length()) {
                            found.add(match.group());
                        }
                        refuseTooMany(found);
                    }
                    // Retain a whole value's length, so one split across reads is seen whole and
                    // once.
                    tail = chunk.substring(Math.max(0, chunk.length() - overlap));
                }
                return found;
            }
        } catch (IOException | SecurityException exception) {
            throw new AgentException(missingMessage);
        }
    }
}
