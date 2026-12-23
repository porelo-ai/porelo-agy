package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.fuin.porelo.agent.api.SetupContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the script that counts a task's subagents with hook inputs of the shape Antigravity CLI
 * sends. Harm throughout: more run at the same time than the task allows, or a place is lost and
 * none starts any more.
 */
class SubagentCountTest {

    private static final int LIMIT = 2;

    private static final String ROOT = "00000000-0000-0000-0000-000000000000";

    /** Text a person or the agent may write, holding the keys the script looks for. */
    private static final String KEYS =
            "say \\\"conversationId\\\": \\\"x\\\" \\\"error\\\": \\\"y\\\" \\\"result\\\": \\\"z\\\"";

    private static final String ALLOW =
            "{\"decision\":\"allow\",\"overwrite\":{\"Model\":\"inherit\"}}";

    @TempDir Path dir;

    private Path script;

    @BeforeEach
    void writeTheScriptTheTaskGets() throws IOException {
        script = dir.resolve("count.sh");
        Files.writeString(
                script,
                new AgyContainerSetup()
                        .files(new SetupContext("", "", "", "", "", LIMIT)).stream()
                                .filter(f -> f.path().equals(AgyContainerSetup.COUNT_SCRIPT))
                                .findFirst()
                                .orElseThrow()
                                .content());
    }

    @Test
    void aStartOverTheNumberIsDeniedUntilOneEnds() throws Exception {
        assertThat(start(1)).isEqualTo(ALLOW);
        started(1, "a");
        assertThat(start(2)).isEqualTo(ALLOW);
        started(2, "b");
        assertThat(start(3)).contains("\"deny\"", "wait for one to end");

        stopped("a", true);

        assertThat(start(4)).isEqualTo(ALLOW);
        assertThat(start(5)).contains("\"deny\"");
    }

    @Test
    void ofManyStartsAtTheSameMomentOnlyTheNumberIsAllowed() throws Exception {
        final List<Process> running = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            running.add(begin("start", startInput(ROOT, i)));
        }
        int allowed = 0;
        for (final Process process : running) {
            allowed += answer(process).equals(ALLOW) ? 1 : 0;
        }
        assertThat(allowed).isEqualTo(LIMIT);
    }

    @Test
    void aSubagentStartsNoneOfItsOwn() throws Exception {
        assertThat(run("start", startInput("a", 1))).contains("\"deny\"");
    }

    @Test
    void aSecondEndOfTheSameSubagentFreesNoOtherPlace() throws Exception {
        start(1);
        started(1, "a");
        start(2);
        started(2, "b");
        stopped("a", true);
        stopped("a", true);

        assertThat(start(3)).isEqualTo(ALLOW);
        assertThat(start(4)).contains("\"deny\"");
    }

    @Test
    void oneThatWaitsForItsBackgroundCommandKeepsItsPlace() throws Exception {
        start(1);
        started(1, "a");
        start(2);
        stopped("a", false);

        assertThat(start(3)).contains("\"deny\"");
    }

    @Test
    void aStartThatFailedGivesItsPlaceBack() throws Exception {
        start(1);
        start(2);
        run("started", result(2, "Prompt is required", ""));

        assertThat(start(3)).isEqualTo(ALLOW);
        assertThat(start(4)).contains("\"deny\"");
    }

    @Test
    void oneThatEndedBeforeItsStartWasReportedGivesItsPlaceBack() throws Exception {
        start(1);
        stopped("a", true);
        started(1, "a");
        start(2);

        assertThat(start(3)).isEqualTo(ALLOW);
    }

    @Test
    void aKilledOneGivesItsPlaceBack() throws Exception {
        start(1);
        started(1, "a");
        start(2);
        started(2, "b");
        run("managed", managed("\"Action\":\"kill\",\"ConversationIds\":[\"a\"]"));
        assertThat(start(3)).isEqualTo(ALLOW);
        assertThat(start(4)).contains("\"deny\"");

        run("managed", managed("\"Action\":\"kill_all\""));
        assertThat(start(5)).isEqualTo(ALLOW);
        assertThat(start(6)).isEqualTo(ALLOW);
    }

    @Test
    void aMessageThatWakesAnEndedOneTakesAPlace() throws Exception {
        start(1);
        started(1, "a");
        stopped("a", true);
        start(2);

        assertThat(message("a")).contains("\"allow\"");
        assertThat(message("a")).as("one that runs already holds its place").contains("\"allow\"");
        assertThat(start(3)).contains("\"deny\"");
    }

    @Test
    void aMessageThatWouldWakeOneOverTheNumberIsDenied() throws Exception {
        start(1);
        started(1, "a");
        stopped("a", true);
        start(2);
        start(3);

        assertThat(message("a")).contains("\"deny\"");
    }

    @Test
    void aMessageThatFailedGivesItsPlaceBack() throws Exception {
        start(1);
        started(1, "a");
        run("managed", managed("\"Action\":\"kill\",\"ConversationIds\":[\"a\"]"));
        message("a");
        run("messaged", after(input(ROOT, 9, "\"Recipient\":\"a\""), "subagent a not found", ""));

        assertThat(start(2)).isEqualTo(ALLOW);
        assertThat(start(3)).isEqualTo(ALLOW);
        assertThat(start(4)).contains("\"deny\"");
    }

    @Test
    void oneWhoseConversationCannotBeReadKeepsItsPlace() throws Exception {
        start(1);
        run("started", result(1, "", "Started it."));
        start(2);

        assertThat(start(3)).contains("\"deny\"");
    }

    @Test
    void aSubagentMayNotManageTheOthers() throws Exception {
        assertThat(run("manage", input("a", 1, "\"Action\":\"kill_all\""))).contains("\"deny\"");
        assertThat(run("manage", input(ROOT, 1, "\"Action\":\"kill_all\""))).contains("\"allow\"");
    }

    @Test
    void aStartIsDeniedWhereNothingCanBeCounted() throws Exception {
        Files.writeString(dir.resolve("porelo-subagents"), "in the way");

        assertThat(start(1)).contains("\"deny\"");
    }

    private String start(int step) throws Exception {
        return run("start", startInput(ROOT, step));
    }

    private void started(int step, String child) throws Exception {
        run(
                "started",
                result(
                        step,
                        "",
                        "Created:\\n{\\n  \\\"conversationId\\\": \\\"" + child + "\\\"}"));
    }

    private void stopped(String conversation, boolean idle) throws Exception {
        run(
                "stopped",
                "{\"conversationId\":\""
                        + conversation
                        + "\",\"error\":\"\",\"fullyIdle\":"
                        + idle
                        + ",\"rootConversationId\":\""
                        + ROOT
                        + "\"}");
    }

    private String message(String to) throws Exception {
        return run(
                "message",
                input(
                        ROOT,
                        9,
                        "\"Message\":\"\\\"Recipient\\\": \\\"b\\\"\",\"Recipient\":\""
                                + to
                                + "\""));
    }

    private static String managed(String args) {
        return after(input(ROOT, 9, args), "", "");
    }

    private static String result(int step, String error, String result) {
        return after(startInput(ROOT, step), error, result);
    }

    /** The input of a hook that runs after the tool, from that of the one before it. */
    private static String after(String before, String error, String result) {
        return before.replace("\"hookEventName\"", "\"error\":\"" + error + "\",\"hookEventName\"")
                .replace(
                        "\"rootConversationId\"",
                        "\"result\":\"" + result + "\",\"rootConversationId\"");
    }

    private static String startInput(String conversation, int step) {
        return input(conversation, step, "\"Prompt\":\"" + KEYS + "\",\"Role\":\"one\"");
    }

    /** As the CLI writes it: one line, its keys in the order of the alphabet. */
    private static String input(String conversation, int step, String args) {
        return "{\"conversationId\":\""
                + conversation
                + "\",\"hookEventName\":\"x\",\"lastUserInput\":\""
                + KEYS
                + "\",\"rootConversationId\":\""
                + ROOT
                + "\",\"stepIdx\":"
                + step
                + ",\"toolCall\":{\"args\":{"
                + args
                + "},\"id\":\"call_1\",\"name\":\"x\"}}";
    }

    private String run(String event, String input) throws IOException, InterruptedException {
        return answer(begin(event, input));
    }

    private Process begin(String event, String input) throws IOException {
        final ProcessBuilder builder =
                new ProcessBuilder("sh", script.toString(), event, String.valueOf(LIMIT))
                        .redirectErrorStream(true);
        builder.environment().put("TMPDIR", dir.toString());
        final Process process = builder.start();
        try (final var stdin = process.getOutputStream()) {
            stdin.write(input.getBytes(StandardCharsets.UTF_8));
        }
        return process;
    }

    private static String answer(Process process) throws IOException, InterruptedException {
        assertThat(process.waitFor(20, TimeUnit.SECONDS)).as("the script ends").isTrue();
        assertThat(process.exitValue()).isZero();
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}
