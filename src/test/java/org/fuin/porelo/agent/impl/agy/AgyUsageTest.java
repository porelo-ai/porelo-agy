package org.fuin.porelo.agent.impl.agy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.fuin.porelo.agent.api.AnswerUsage;
import org.fuin.porelo.agent.wire.UsageReaders;
import org.junit.jupiter.api.Test;

/**
 * Porelo knows no provider's wire format: the usage of Antigravity's answers is read here, from
 * what Porelo's proxy saw. Antigravity speaks generateContent, to Google's API and to Code Assist
 * alike. The answers are written from the providers' documentation, with synthetic values.
 */
class AgyUsageTest {

    private final AgyAgent agent = new AgyAgent();

    @Test
    void readsACodeAssistStreamThroughItsWrapper() {

        final AnswerUsage usage =
                agent.readUsage(
                        "/v1internal:streamGenerateContent?alt=sse",
                        "{}",
                        true,
                        List.of(
                                "data: {\"response\":{\"modelVersion\":\"m\",\"candidates\":"
                                        + "[{\"content\":{\"parts\":[{\"functionCall\":"
                                        + "{\"name\":\"read\",\"args\":{}}}]}}]}}",
                                "data: {\"response\":{\"candidates\":[{\"finishReason\":\"STOP\"}],"
                                        + "\"usageMetadata\":{\"promptTokenCount\":100,"
                                        + "\"cachedContentTokenCount\":30,\"candidatesTokenCount\":15,"
                                        + "\"thoughtsTokenCount\":5}}}"),
                        200,
                        Map.of());

        assertThat(usage).as("a generating request is read").isNotNull();
        assertThat(usage.modelAnswered()).as("the model the answer names").isEqualTo("m");
        assertThat(
                        Arrays.asList(
                                usage.input(),
                                usage.cacheRead(),
                                usage.output(),
                                usage.reasoning()))
                .as("output holds the thoughts")
                .containsExactly(70L, 30L, 20L, 5L);
        assertThat(usage.tools()).as("the tools called").containsExactly(Map.entry("read", 1L));
        assertThat(usage.complete()).as("whether the answer ended").isTrue();
        assertThat(usage.limitReached())
                .as("a normal streamed answer gives no evidence of an exhausted quota")
                .isNull();
    }

    @Test
    void readsTheModelAskedFromAGenerateContentPath() {

        final AnswerUsage usage =
                agent.readUsage(
                        "/v1beta/models/flash-x:generateContent",
                        "{}",
                        false,
                        List.of("{\"usageMetadata\":{\"promptTokenCount\":4}}"),
                        200,
                        Map.of());

        assertThat(usage).as("a generating request is read").isNotNull();
        assertThat(usage.modelAsked()).as("the model the request asked for").isEqualTo("flash-x");
        assertThat(usage.input()).as("the input count").isEqualTo(4L);
        assertThat(usage.limitReached())
                .as("a normal answer gives no evidence of an exhausted quota")
                .isNull();
    }

    @Test
    void readsGooglesExhaustedQuotaAndItsResetTime() {

        // The ErrorInfo and RetryInfo shape is Google's documented one, not a recorded answer.
        final AnswerUsage usage =
                agent.readUsage(
                        "/v1beta/models/flash-x:generateContent",
                        "{}",
                        false,
                        List.of(
                                "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\","
                                        + "\"message\":\"You have exhausted your capacity on this model.\","
                                        + "\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.ErrorInfo\","
                                        + "\"reason\":\"QUOTA_EXHAUSTED\","
                                        + "\"domain\":\"cloudcode-pa.googleapis.com\","
                                        + "\"metadata\":{\"model\":\"m\",\"quotaResetDelay\":\"3600s\","
                                        + "\"quotaResetTimeStamp\":\"2025-12-11T09:00:00Z\"}},"
                                        + "{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\","
                                        + "\"retryDelay\":\"3600s\"}]}}"),
                        429,
                        Map.of());

        assertThat(usage).as("a generating request's quota error must reach Porelo").isNotNull();
        assertThat(usage.limitReached())
                .as("Google explicitly reports that the model's quota is exhausted")
                .isTrue();
        assertThat(usage.limitResets())
                .as("Porelo needs Google's explicit reset time to know when quota returns")
                .isEqualTo("2025-12-11T09:00:00Z");
    }

    @Test
    void doesNotTreatALongRateLimitAsAnExhaustedQuota() {

        final AnswerUsage usage =
                agent.readUsage(
                        "/v1beta/models/flash-x:generateContent",
                        "{}",
                        false,
                        List.of(
                                "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\","
                                        + "\"message\":\"You have exhausted your capacity on this model.\","
                                        + "\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.ErrorInfo\","
                                        + "\"reason\":\"RATE_LIMIT_EXCEEDED\","
                                        + "\"domain\":\"cloudcode-pa.googleapis.com\","
                                        + "\"metadata\":{\"model\":\"m\",\"quotaResetDelay\":\"3600s\","
                                        + "\"quotaResetTimeStamp\":\"2025-12-11T09:00:00Z\"}},"
                                        + "{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\","
                                        + "\"retryDelay\":\"86400s\"}]}}"),
                        429,
                        Map.of());

        assertThat(usage).as("a generating request's rate-limit answer is read").isNotNull();
        assertThat(usage.limitReached())
                .as("a rate limit is no evidence of an exhausted quota, however long its delay")
                .isNull();
        assertThat(usage.limitResets())
                .as("a rate limit must not give Porelo a quota reset time")
                .isNull();
    }

    @Test
    void readsNothingOfARequestThatGeneratesNothing() {

        assertThat(agent.readUsage("/v1/models", "{}", false, List.of("{}"), 200, Map.of()))
                .as("a request that generates nothing is not read")
                .isNull();
    }

    @Test
    void declaresTheRequestsPoreloObservesAsTheReadersKnowThem() {

        // Without the declaration Porelo observes no request, and every usage is unknown.
        assertThat(agent.definition().usage())
                .as("the declaration is the readers' own")
                .isEqualTo(UsageReaders.declaration());
        assertThat(agent.definition().usage().paths())
                .as("the requests this agent sends are observed")
                .contains(":generateContent", ":streamGenerateContent");
    }
}
