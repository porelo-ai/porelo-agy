package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Guards the fetched CLI archive against partial or unfiltered pin updates. */
class PinAgreementTest {

    /** The pom's name of each build, by what the JVM calls the processor it runs on. */
    private static final Map<String, String> PLATFORMS =
            Map.of("amd64", "linux-x64", "aarch64", "linux-arm64");

    private static final Pattern URL = Pattern.compile("^\\s*- url:\\s*(\\S+)$", Pattern.MULTILINE);

    private static final Pattern SHA256 =
            Pattern.compile("^\\s*sha256:\\s*\"([^\"]+)\"$", Pattern.MULTILINE);

    @Test
    void builtArtifactAgreesWithThePom() throws Exception {
        final var definition = new AgyAgent().definition();

        assertThat(definition.version())
                .as("the version actually described by the adapter")
                .isEqualTo(property(pom(), "agent.cli.version"));
        assertThat(definition.artifacts()).as("the complete installation reference set").hasSize(1);
        assertThat(definition.artifacts().getFirst().fileName())
                .as("downloaded archive file name")
                .isEqualTo("agy.tar.gz");
    }

    @Test
    void thePomPinsAnotherDigestForEachArchitecture() throws IOException {

        final String pom = pom();

        assertThat(PLATFORMS.values().stream().map(platform -> digest(pom, platform)).toList())
                .as("the digests of %s", PLATFORMS.values())
                .doesNotHaveDuplicates();
    }

    @Test
    void theBuiltDefinitionInstallsTheBuildOfThisArchitecture() throws IOException {

        assertThat(architectureProblems(filtered(), pom(), platform())).isEmpty();
    }

    @Test
    void refusesTheDigestOfTheOtherArchitecture() throws IOException {

        final String pom = pom();
        final String definition =
                filtered().replace(digest(pom, platform()), digest(pom, otherPlatform()));

        assertThat(architectureProblems(definition, pom, platform()))
                .singleElement()
                .asString()
                .contains("the digest is not the one pinned for " + platform());
    }

    @Test
    void refusesTheDownloadOfTheOtherArchitecture() throws IOException {

        final String definition = filtered().replace(archive(platform()), archive(otherPlatform()));

        assertThat(architectureProblems(definition, pom(), platform()))
                .singleElement()
                .asString()
                .contains("the download is not the one for " + platform());
    }

    @Test
    void refusesADefinitionThatWasNeverFiltered() throws IOException {

        final String template =
                Files.readString(Path.of("src", "main", "resources", "agent", "agy.yaml"));

        assertThat(architectureProblems(template, pom(), platform()))
                .singleElement()
                .asString()
                .contains("resource filtering did not run");
    }

    /**
     * Returns how the definition's download differs from the one pinned for an architecture.
     *
     * @param definition Definition text.
     * @param pom Content of {@code pom.xml}.
     * @param platform The pom's name of the architecture built for.
     * @return One sentence per difference; empty when it is that architecture's download.
     */
    static List<String> architectureProblems(
            final String definition, final String pom, final String platform) {
        final String url = first(URL, definition);
        final String digest = first(SHA256, definition);
        if (url.contains("${") || digest.contains("${")) {
            return List.of(
                    "resource filtering did not run - the definition still reads "
                            + url
                            + " and "
                            + digest);
        }
        final List<String> problems = new ArrayList<>();
        if (!url.endsWith("/" + property(pom, "agent.cli.version") + "/" + archive(platform))) {
            problems.add("the download is not the one for " + platform + ": " + url);
        }
        if (!digest.equals(digest(pom, platform))) {
            problems.add("the digest is not the one pinned for " + platform + ": " + digest);
        }
        return problems;
    }

    /** Upstream's file name of an architecture's build. */
    private static String archive(final String platform) {
        return "agy_cli_" + platform.replace('-', '_') + ".tar.gz";
    }

    private static String digest(final String pom, final String platform) {
        return property(pom, "agent.cli." + platform + ".sha256");
    }

    private static String platform() {
        final String platform = PLATFORMS.get(System.getProperty("os.arch"));
        assertThat(platform)
                .as("a build of the CLI for %s", System.getProperty("os.arch"))
                .isNotNull();
        return platform;
    }

    private static String otherPlatform() {
        return PLATFORMS.values().stream()
                .filter(other -> !other.equals(platform()))
                .findFirst()
                .orElseThrow();
    }

    private static String pom() throws IOException {
        return Files.readString(Path.of("pom.xml"));
    }

    /** The definition as the build filled it in, which is what the adapter answers with. */
    private static String filtered() throws IOException {
        try (InputStream in =
                PinAgreementTest.class.getClassLoader().getResourceAsStream("agent/agy.yaml")) {
            assertThat(in).as("agy.yaml on the classpath").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String first(final Pattern pattern, final String text) {
        final Matcher matcher = pattern.matcher(text);
        assertThat(matcher.find()).as("%s in the definition", pattern).isTrue();
        return matcher.group(1);
    }

    private static String property(String pom, String name) {
        final Matcher value =
                Pattern.compile(
                                "<"
                                        + Pattern.quote(name)
                                        + ">([^<]+)</"
                                        + Pattern.quote(name)
                                        + ">")
                        .matcher(pom);
        assertThat(value.find()).as("pom property %s", name).isTrue();
        return value.group(1);
    }
}
