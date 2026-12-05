package org.fuin.porelo.agent.impl.agy;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.fuin.porelo.agent.api.Credential;
import org.fuin.porelo.agent.api.CredentialExtractor;
import org.jspecify.annotations.Nullable;

/**
 * Collects Antigravity's consumer sign-in and every OAuth client of the installed CLI, so the login
 * on the host can pick the client the sign-in was granted to.
 */
public final class AgyCredentialExtractor implements CredentialExtractor {
    /** The credential kind yielded by the consumer sign-in import. */
    static final String OAUTH = "oauth";

    // Agreed with porelo's login, which tries each id with each secret; local until agents/api has
    // them.
    static final String CLIENT_ID_CANDIDATES = "clientIdCandidates";
    static final String CLIENT_SECRET_CANDIDATES = "clientSecretCandidates";

    /** Where the task image installs the CLI, root's. */
    static final String INSTALLED_CLI = "/usr/local/lib/agy/antigravity";

    private final AgyOAuthClientScanner scanner;

    /** Creates an extractor using the installed container CLI. */
    public AgyCredentialExtractor() {
        this(Path.of(INSTALLED_CLI));
    }

    /**
     * Creates an extractor with an explicit fallback CLI binary.
     *
     * @param cliBinary Regular binary to scan when the configuration directory holds none.
     */
    public AgyCredentialExtractor(Path cliBinary) {
        this.scanner = new AgyOAuthClientScanner(cliBinary);
    }

    AgyCredentialExtractor(Path cliBinary, Pattern binaryClientId, Pattern binaryClientSecret) {
        this.scanner = new AgyOAuthClientScanner(cliBinary, binaryClientId, binaryClientSecret);
    }

    /**
     * Reads the sign-in for one provider: the one sign-in this file holds is {@code
     * google-sign-in}'s, and named so, since Porelo asks per provider and refuses an answer that
     * names none; any other provider is answered with nothing. Asked for none, it answers as {@link
     * #extract(Path)}.
     */
    @Override
    public Optional<Credential> extract(
            final Path configDirectory, final @Nullable String provider) {
        if (provider == null) {
            return extract(configDirectory);
        }
        return AgyFindings.PROVIDER.equals(provider)
                ? extract(configDirectory).map(found -> found.forProvider(AgyFindings.PROVIDER))
                : Optional.empty();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Credential> extract(Path configDirectory) {
        // Resolved and checked once, so the sign-in and the clients come from the same directory.
        final Path directory = AgyOAuthClientScanner.realDirectory(configDirectory);
        final Optional<AgyConsumerSignIn> found = AgyConsumerSignIn.readIn(directory);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        final AgyConsumerSignIn signIn = found.orElseThrow();
        final AgyOAuthClientScanner.Clients clients = scanner.scanIn(directory);
        return Optional.of(
                new Credential(
                        OAUTH,
                        signIn.access(),
                        Map.of(
                                Credential.REFRESH_TOKEN,
                                signIn.refresh(),
                                Credential.EXPIRES_AT,
                                signIn.expiresAt(),
                                Credential.TOKEN_URL,
                                "https://oauth2.googleapis.com/token",
                                CLIENT_ID_CANDIDATES,
                                clients.ids(),
                                CLIENT_SECRET_CANDIDATES,
                                clients.secrets())));
    }
}
