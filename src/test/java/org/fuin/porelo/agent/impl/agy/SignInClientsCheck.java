package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Whether an Antigravity CLI binary still holds the OAuth clients a sign-in collects.
 *
 * <p>A release that moved or dropped them signs nobody in, and no acceptance leg sees it, since the
 * legs use an API key. The binaries are named by {@code agy.cli}, separated by commas, and are only
 * read, never started. Run by the update job, never by the build. It names how many clients it
 * found, never a value.
 */
class SignInClientsCheck {

    @Test
    void everyBinaryHoldsTheClientsASignInCollects(@TempDir final Path noneCollected) {
        final String named = System.getProperty("agy.cli", "");
        assertThat(named).as("-Dagy.cli names the binaries to check").isNotBlank();
        for (final String name : List.of(named.split(",", -1))) {
            final Path cli = Path.of(name);
            assertThat(Files.isRegularFile(cli)).as("%s is a file", cli).isTrue();
            // Its refusal says which kind is missing, and holds no value.
            final AgyOAuthClientScanner.Clients clients =
                    new AgyOAuthClientScanner(cli).scan(noneCollected);
            System.out.printf(
                    "%s: %d client IDs, %d client secrets%n",
                    cli, clients.ids().lines().count(), clients.secrets().lines().count());
        }
    }
}
