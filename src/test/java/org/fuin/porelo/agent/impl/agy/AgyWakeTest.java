package org.fuin.porelo.agent.impl.agy;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.fuin.porelo.agent.api.SetupContext;
import org.fuin.porelo.contracts.base.Json;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the wake script below a stand-in for the CLI: a program of its own that holds the presence
 * lock of the conversation it shows and starts the script as the CLI starts a hook or a command.
 * Harm throughout: a line reported as handed over that nobody reads, or one that never gets there.
 */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class AgyWakeTest {

    private static final String LINE = "A message waits - read it; \"now\" & $(echo x)";

    /** Reads one JSON command a line: show a conversation, or run the script below itself. */
    private static final String CLI =
            """
            import fcntl, json, os, subprocess, sys
            held = None
            for line in sys.stdin:
                asked = json.loads(line)
                if "show" in asked:
                    held = open(asked["show"], "w")
                    fcntl.flock(held, fcntl.LOCK_EX)
                    print("{}", flush=True)
                    continue
                ran = subprocess.run(["python3", "-I"] + asked["run"], input=asked["in"], text=True,
                                     stdout=subprocess.PIPE, stderr=subprocess.PIPE)
                print(json.dumps({"code": ran.returncode, "out": ran.stdout, "err": ran.stderr}), flush=True)
            """;

    @TempDir Path home;

    private Path script;

    private Path program;

    private final List<Process> clis = new ArrayList<>();

    @BeforeEach
    void writeTheScriptTheTaskGets() throws Exception {
        program = home.resolve("antigravity");
        final Process which =
                new ProcessBuilder("python3", "-c", "import sys; print(sys.executable)").start();
        Files.copy(
                Path.of(new String(which.getInputStream().readAllBytes(), UTF_8).strip())
                        .toRealPath(),
                program,
                StandardCopyOption.COPY_ATTRIBUTES);
        Files.createDirectories(home.resolve(".gemini/config"));
        Files.createDirectories(presence());
        script = home.resolve(".gemini/config/porelo-wake.py");
        final String real = "/usr/local/lib/agy/antigravity";
        final String content =
                new AgyContainerSetup()
                        .files(new SetupContext("", "", "", "", "")).stream()
                                .filter(f -> f.path().equals(AgyContainerSetup.WAKE_SCRIPT))
                                .findFirst()
                                .orElseThrow()
                                .content();
        assertThat(content).contains(real);
        Files.writeString(script, content.replace(real, program.toRealPath().toString()));
        final Path agy =
                Files.writeString(
                        Files.createDirectories(home.resolve("bin")).resolve("agy"),
                        "#!/bin/sh\n[ -e \"$HOME/refuse\" ] && exit 1\nprintf '[%s]' \"$@\" >> \"$HOME/sent\"\n"
                                + "while [ -e \"$HOME/hold\" ]; do sleep 0.05; done\n");
        assertThat(agy.toFile().setExecutable(true)).isTrue();
    }

    @AfterEach
    void endTheClis() {
        clis.forEach(Process::destroy);
    }

    @Test
    void theDefinitionNamesTheScriptTheSetupWrites() {
        assertThat(new AgyAgent().definition().wakeCommandFor(LINE))
                .as("the line as one argument")
                .containsExactly(
                        "/usr/bin/env",
                        "python3",
                        "-I",
                        AgyContainerSetup.WAKE_SCRIPT,
                        "hand",
                        LINE);
    }

    @Test
    void handsTheLineToTheConversationTheWindowShows() throws Exception {
        final Cli cli = new Cli();
        cli.show("one");
        assertThat(cli.hook("SessionStart", "one", "one"))
                .as("the model is asked to start the waiter")
                .contains("injectSteps", script + " wait");
        assertThat(cli.run("", "wait").code()).isZero();
        assertThat(cli.hook("SessionStart", "one", "one"))
                .as("and not a second time while it runs")
                .isEqualTo("{}");

        final Ended handed = hand();

        assertThat(handed.code()).as(handed.err()).isZero();
        assertThat(home.resolve("sent"))
                .as("one argument each, the line unchanged")
                .hasContent("[agentapi][send-message][one][" + LINE + "]");
    }

    @Test
    void takesNoLineForAConversationWithoutAPrompt() throws Exception {
        final Cli cli = new Cli();
        cli.show("one");
        assertThat(hand().code()).as("before the first prompt").isNotZero();
        cli.hook("SessionStart", "one", "one");
        cli.run("", "wait");

        cli.show("cleared");

        assertThat(hand().err()).contains("a conversation without a prompt yet");
        assertThat(home.resolve("sent")).as("nothing goes to the old one").doesNotExist();

        cli.hook("PreInvocation", "cleared", "cleared");
        assertThat(hand().code()).as("after its first prompt").isZero();
        assertThat(home.resolve("sent")).content().contains("[cleared]");
    }

    @Test
    void aLineOvertakenByAClearIsNotReportedAsHandedOver() throws Exception {
        final Cli cli = new Cli();
        cli.show("one");
        cli.hook("SessionStart", "one", "one");
        cli.run("", "wait");
        final Path hold = Files.writeString(home.resolve("hold"), "");

        final Process handing = handing();
        while (!Files.exists(home.resolve("sent"))) {
            Thread.sleep(20);
        }
        cli.show("cleared");
        Files.delete(hold);

        assertThat(ended(handing).code())
                .as("it went to a conversation the window no longer shows")
                .isNotZero();
    }

    @Test
    void theHooksCallTheScriptWhicheverSubagentsTheTaskAllows() {
        for (final int subagents : new int[] {0, 2}) {
            final Map<?, ?> hooks =
                    (Map<?, ?>)
                            Json.parse(
                                    new AgyContainerSetup()
                                                    .files(
                                                            new SetupContext(
                                                                    "", "", "", "", "", subagents))
                                                    .stream()
                                                    .filter(
                                                            f ->
                                                                    f.path()
                                                                            .equals(
                                                                                    AgyContainerSetup
                                                                                            .HOOKS))
                                                    .findFirst()
                                                    .orElseThrow()
                                                    .content());
            for (final String event : List.of("SessionStart", "PreInvocation", "Stop")) {
                assertThat(String.valueOf(((Map<?, ?>) hooks.get("wake")).get(event)))
                        .as("%s with %s subagents", event, subagents)
                        .contains("exec python3 -I " + AgyContainerSetup.WAKE_SCRIPT + " hook");
            }
        }
    }

    @Test
    void aSubagentsTurnDoesNotPassForTheWindows() throws Exception {
        final Cli cli = new Cli();
        cli.show("one");
        cli.hook("SessionStart", "one", "one");
        cli.run("", "wait");

        assertThat(cli.hook("SessionStart", "child", "one")).isEqualTo("{}");

        assertThat(hand().code()).isZero();
        assertThat(home.resolve("sent")).content().contains("[one]");
    }

    @Test
    void saysSoWhenTheCliRefusesTheLine() throws Exception {
        final Cli cli = new Cli();
        cli.show("one");
        cli.hook("SessionStart", "one", "one");
        cli.run("", "wait");
        Files.writeString(home.resolve("refuse"), "");

        final Ended handed = hand();

        assertThat(handed.code()).isNotZero();
        assertThat(handed.err()).contains("agy agentapi ended with 1");
    }

    @Test
    void anEndedCliLeavesNothingThatTakesTheLine() throws Exception {
        final Cli first = new Cli();
        first.show("one");
        first.hook("SessionStart", "one", "one");
        first.run("", "wait");
        first.process.destroy();
        first.process.waitFor();

        final Cli second = new Cli();
        second.show("two");
        assertThat(hand().code()).as("the new window has no prompt yet").isNotZero();
        assertThat(second.hook("SessionStart", "two", "two"))
                .as("the other's waiter does not count")
                .contains("injectSteps");
        second.run("", "wait");
        assertThat(hand().code()).isZero();
        assertThat(home.resolve("sent")).content().contains("[two]").doesNotContain("[one]");
    }

    @Test
    void asksAtATurnsEndOnlyOnce() throws Exception {
        final Cli cli = new Cli();
        cli.show("one");
        assertThat(cli.hook("Stop", "one", "one")).contains("\"continue\"");
        assertThat(cli.run(input("Stop", "one", "one", true), "hook").out().strip())
                .as("a model that did not start it is not asked in a loop")
                .isEqualTo("{\"decision\": \"\"}");
    }

    @Test
    void anUnattendedRunIsLeftAlone() throws Exception {
        final Cli cli = new Cli("-p");
        cli.show("one");

        assertThat(cli.hook("SessionStart", "one", "one")).isEqualTo("{}");
        assertThat(cli.hook("Stop", "one", "one")).isEqualTo("{\"decision\": \"\"}");
    }

    private Path presence() {
        return home.resolve(".gemini/antigravity-cli/presence");
    }

    private static String input(
            final String event, final String own, final String root, final boolean continued) {
        return Json.write(
                Map.of(
                        "hookEventName",
                        event,
                        "conversationId",
                        own,
                        "rootConversationId",
                        root,
                        "continuationActive",
                        continued));
    }

    private Ended hand() throws Exception {
        return ended(handing());
    }

    private Process handing() throws IOException {
        final ProcessBuilder builder =
                new ProcessBuilder("python3", "-I", script.toString(), "hand", LINE);
        environment(builder);
        return builder.start();
    }

    private static Ended ended(final Process process) throws Exception {
        final String out = new String(process.getInputStream().readAllBytes(), UTF_8);
        final String err = new String(process.getErrorStream().readAllBytes(), UTF_8);
        assertThat(process.waitFor(20, TimeUnit.SECONDS)).as("the command ends").isTrue();
        return new Ended(process.exitValue(), out, err);
    }

    private void environment(final ProcessBuilder builder) {
        builder.environment().put("HOME", home.toString());
        builder.environment().put("ANTIGRAVITY_LS_ADDRESS", "127.0.0.1:1");
        builder.environment()
                .merge("PATH", home.resolve("bin").toString(), (old, bin) -> bin + ":" + old);
    }

    private record Ended(int code, String out, String err) {}

    private final class Cli {

        private final Process process;

        private final BufferedReader answers;

        Cli(final String... more) throws IOException {
            final List<String> command =
                    new ArrayList<>(List.of(program.toString(), "-I", "-c", CLI));
            command.addAll(List.of(more));
            final ProcessBuilder builder = new ProcessBuilder(command);
            environment(builder);
            process = builder.redirectError(ProcessBuilder.Redirect.INHERIT).start();
            clis.add(process);
            answers = process.inputReader(UTF_8);
        }

        void show(final String conversation) throws IOException {
            ask(Map.of("show", presence().resolve(conversation + ".lock").toString()));
        }

        String hook(final String event, final String own, final String root) throws IOException {
            final Ended ended = run(input(event, own, root, false), "hook");
            assertThat(ended.code()).as(ended.err()).isZero();
            return ended.out().strip();
        }

        Ended run(final String input, final String call) throws IOException {
            final Map<?, ?> answer =
                    ask(Map.of("run", List.of(script.toString(), call), "in", input));
            return new Ended(
                    ((Number) answer.get("code")).intValue(),
                    (String) answer.get("out"),
                    (String) answer.get("err"));
        }

        private Map<?, ?> ask(final Map<String, Object> question) throws IOException {
            process.getOutputStream().write((Json.write(question) + "\n").getBytes(UTF_8));
            process.getOutputStream().flush();
            return (Map<?, ?>) Json.parse(answers.readLine());
        }
    }
}
