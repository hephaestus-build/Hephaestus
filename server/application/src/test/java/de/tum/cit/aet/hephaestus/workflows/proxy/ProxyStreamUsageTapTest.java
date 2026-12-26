package de.tum.cit.aet.hephaestus.workflows.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workflows.catalog.LlmApiProtocol;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/**
 * A streamed response reports its usage totals inside the SSE body rather than in a header, so a
 * streamed call is billed only if something reads the bytes on their way through.
 */
class ProxyStreamUsageTapTest extends BaseUnitTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ProxyStreamUsageTap completionsTap() {
        return new ProxyStreamUsageTap(MAPPER, false);
    }

    private static void feed(ProxyStreamUsageTap tap, String text) {
        tap.accept(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void shouldRequireTheFinalAnthropicUsageBeforeMeasuringTheWholeCall() {
        var tap = new ProxyStreamUsageTap(MAPPER, LlmApiProtocol.ANTHROPIC_MESSAGES);
        feed(
                tap,
                "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":13,\"output_tokens\":1}}}\n\n");
        assertThat(tap.observed()).isNotNull();
        assertThat(tap.finalUsage()).isNull();
        feed(tap, "data: {\"type\":\"message_delta\",\"usage\":{\"output_tokens\":4}}\n\n");
        assertThat(tap.finalUsage()).isNull();
        feed(tap, """
                data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":null}}

                """);
        assertThat(tap.finalUsage()).isNull();
        feed(
                tap,
                "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":9}}\n\n");
        assertThat(tap.finalUsage()).isEqualTo(new ProxyTokenUsage(13, 9, 0, 0, 0));
    }

    @Test
    void shouldKeepTheStopReasonThatTheStreamReported() {
        var anthropic = new ProxyStreamUsageTap(MAPPER, LlmApiProtocol.ANTHROPIC_MESSAGES);
        feed(
                anthropic,
                "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"refusal\"},"
                        + "\"usage\":{\"output_tokens\":3}}\n\n");
        var completions = completionsTap();
        // The final chunk names its finish reason without usage; the usage chunk follows.
        feed(completions, "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}\n\n");
        feed(completions, "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":7}}\n\n");
        var responses = new ProxyStreamUsageTap(MAPPER, true);
        feed(responses, "data: {\"type\":\"response.output_text.delta\",\"delta\":\"Hi\"}\n\n");
        var failed = new ProxyStreamUsageTap(MAPPER, true);
        // A failed answer's terminal event names neither usage nor a reason.
        feed(failed, "data: {\"type\":\"response.failed\",\"response\":{\"status\":\"failed\"}}\n\n");

        assertThat(anthropic.stopReason()).isEqualTo("refusal");
        assertThat(completions.stopReason()).isEqualTo("length");
        assertThat(completions.observed()).isNotNull();
        assertThat(responses.stopReason()).isNull();
        assertThat(failed.stopReason()).isEqualTo("failed");
        var incomplete = new ProxyStreamUsageTap(MAPPER, true);
        // An incomplete answer's terminal event can name its reason without usage.
        feed(
                incomplete,
                "data: {\"type\":\"response.incomplete\",\"response\":"
                        + "{\"incomplete_details\":{\"reason\":\"max_output_tokens\"}}}\n\n");
        assertThat(incomplete.stopReason()).isEqualTo("max_output_tokens");
    }

    @Test
    void shouldReportTheFirstContentOnceAndOnlyForAServedStream() {
        List<Long> served = new ArrayList<>();
        var tap = completionsTap();
        tap.onFirstContent(served::add);
        tap.sending();
        tap.answered(true);
        feed(
                tap,
                ": logos-schedule x-logos-ettft-ms=51\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":\"\"}}]}\n\n");
        assertThat(served).isEmpty();
        assertThat(tap.hasContent()).isFalse();

        feed(
                tap,
                "data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"!\"}}]}\n\n");

        assertThat(served).hasSize(1);
        assertThat(served.getFirst()).isNotNegative();
        assertThat(tap.hasContent()).isTrue();

        List<Long> refused = new ArrayList<>();
        var failed = completionsTap();
        failed.onFirstContent(refused::add);
        failed.sending();
        failed.answered(false);
        feed(failed, "data: {\"error\":{\"message\":\"busy\"}}\n\n");

        assertThat(refused).isEmpty();
    }

    @Test
    void shouldTakeNoErrorOrRoleForContentInAnyProtocol() {
        var completions = completionsTap();
        completions.sending();
        feed(completions, "data: {\"error\":{\"message\":\"overloaded\"}}\n\ndata: [DONE]\n\n");
        assertThat(completions.hasContent()).isFalse();
        feed(completions, "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"Let me\"}}]}\n\n");
        assertThat(completions.hasContent()).isTrue();

        var tools = completionsTap();
        feed(tools, "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0}]}}]}\n\n");
        assertThat(tools.hasContent()).isTrue();

        var responses = new ProxyStreamUsageTap(MAPPER, LlmApiProtocol.OPENAI_RESPONSES);
        feed(responses, "data: {\"type\":\"response.created\"}\n\ndata: {\"type\":\"error\"}\n\n");
        assertThat(responses.hasContent()).isFalse();
        feed(responses, "data: {\"type\":\"response.output_text.delta\",\"delta\":\"Hi\"}\n\n");
        assertThat(responses.hasContent()).isTrue();

        var anthropic = new ProxyStreamUsageTap(MAPPER, LlmApiProtocol.ANTHROPIC_MESSAGES);
        feed(
                anthropic,
                "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{}}\n\n"
                        + "event: error\ndata: {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\"}}\n\n");
        assertThat(anthropic.hasContent()).isFalse();
        feed(anthropic, "data: {\"type\":\"content_block_delta\",\"delta\":{\"text\":\"Hi\"}}\n\n");
        assertThat(anthropic.hasContent()).isTrue();
    }

    @Test
    void shouldMergeNativeAnthropicCumulativeUsageAcrossFragmentedEvents() {
        var tap = new ProxyStreamUsageTap(MAPPER, LlmApiProtocol.ANTHROPIC_MESSAGES);
        String start =
                "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":13,\"output_tokens\":0,\"cache_read_input_tokens\":1200,\"cache_creation_input_tokens\":300}}}\n\n";
        for (byte value : start.getBytes(StandardCharsets.UTF_8)) tap.accept(new byte[] {value});
        assertThat(tap.observed()).isEqualTo(new ProxyTokenUsage(13, 0, 0, 1200, 300));
        feed(tap, "data: {\"type\":\"message_delta\",\"usage\":{\"output_tokens\":5}}\n\n");
        feed(tap, "data: {\"type\":\"message_delta\",\"usage\":{\"output_tokens\":7}}\n\n");
        assertThat(tap.observed()).isEqualTo(new ProxyTokenUsage(13, 7, 0, 1200, 300));
        feed(tap, "data: {\"type\":\"message_delta\",\"usage\":{\"output_tokens\":-1}}\n\n");
        assertThat(tap.observed()).isEqualTo(new ProxyTokenUsage(13, 7, 0, 1200, 300));
        assertThat(tap.hasMalformedUsage()).isTrue();
    }

    @Test
    void shouldKeepKnownNativeBucketsWhenCumulativeDeltasContainNulls() {
        var tap = new ProxyStreamUsageTap(MAPPER, LlmApiProtocol.ANTHROPIC_MESSAGES);
        feed(tap, """
                data: {"type":"message_start","message":{"usage":{"input_tokens":13,"output_tokens":2,"cache_read_input_tokens":1200,"cache_creation_input_tokens":300}}}

                """);
        feed(tap, """
                data: {"type":"message_delta","usage":{"output_tokens":5,"cache_read_input_tokens":null,"cache_creation_input_tokens":null}}

                """);
        assertThat(tap.observed()).isEqualTo(new ProxyTokenUsage(13, 5, 0, 1200, 300));
        feed(tap, """
                data: {"type":"message_delta","usage":{"input_tokens":null,"output_tokens":7,"cache_read_input_tokens":null,"cache_creation_input_tokens":null}}

                data: {"type":"message_delta","usage":{"input_tokens":null,"output_tokens":null,"cache_read_input_tokens":null,"cache_creation_input_tokens":null}}

                """);
        assertThat(tap.observed()).isEqualTo(new ProxyTokenUsage(13, 7, 0, 1200, 300));
        assertThat(tap.hasMalformedUsage()).isFalse();
    }

    @Nested
    class ChatCompletions {

        @ParameterizedTest
        @ValueSource(strings = {"stop", "tool_calls"})
        void shouldAcceptUsageWhenTheSameChunkHasAFinishReason(String reason) {
            var tap = completionsTap();
            feed(tap, """
                    data: {"choices":[{"index":0,"delta":{},"finish_reason":"%s"}],"usage":{"prompt_tokens":7,"completion_tokens":3}}

                    """.formatted(reason));
            assertThat(tap.finalUsage()).isEqualTo(new ProxyTokenUsage(7, 3, 0, 0, 0));
        }

        @Test
        void shouldAcceptUsageAfterAFinishReasonWithoutPromotingEarlierCounts() {
            var tap = completionsTap();
            feed(tap, """
                    data: {"choices":[{"delta":{"content":"hi"}}],"usage":{"prompt_tokens":7,"completion_tokens":1}}

                    data: {"choices":[{"finish_reason":"stop"}],"usage":null}

                    """);
            assertThat(tap.observed()).isEqualTo(new ProxyTokenUsage(7, 1, 0, 0, 0));
            assertThat(tap.finalUsage()).isNull();

            feed(tap, "data: {\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":3}}\n\n");
            assertThat(tap.finalUsage()).isEqualTo(new ProxyTokenUsage(7, 3, 0, 0, 0));
        }

        @Test
        void shouldRequireAnEmptyChoicesArrayWhenNoFinishReasonArrived() {
            var tap = completionsTap();
            feed(tap, """
                    data: {"usage":{"prompt_tokens":7,"completion_tokens":1}}

                    data: {"choices":null,"usage":{"prompt_tokens":7,"completion_tokens":2}}

                    data: [DONE]

                    """);
            assertThat(tap.finalUsage()).isNull();
        }

        /**
         * The shape a chat-completions stream actually has with {@code stream_options.include_usage}:
         * many delta frames carrying {@code "usage": null}, then one final frame carrying the totals.
         */
        @Test
        @DisplayName("reads the totals off the final frame, ignoring the null-usage deltas before it")
        void readsUsageFromTheFinalFrame() {
            ProxyStreamUsageTap tap = completionsTap();

            feed(tap, "data: {\"choices\":[{\"delta\":{\"content\":\"He\"}}],\"usage\":null}\n\n");
            feed(tap, "data: {\"choices\":[{\"delta\":{\"content\":\"llo\"}}],\"usage\":null}\n\n");
            feed(
                    tap,
                    "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":50,"
                            + "\"prompt_tokens_details\":{\"cached_tokens\":20},"
                            + "\"completion_tokens_details\":{\"reasoning_tokens\":10}}}\n\n");
            feed(tap, "data: [DONE]\n\n");

            ProxyTokenUsage observed = tap.observed();
            assertThat(observed).isNotNull();
            // 100 prompt tokens of which 20 were cache reads: the input bucket is the remainder.
            assertThat(observed.billableInputTokens()).isEqualTo(80);
            assertThat(observed.cacheReadTokens()).isEqualTo(20);
            assertThat(observed.outputTokens()).isEqualTo(50);
            assertThat(observed.reasoningTokens()).isEqualTo(10);
            assertThat(observed.cacheWriteTokens()).isZero();
        }

        @Test
        @DisplayName("reassembles a usage frame split across chunk boundaries")
        void reassemblesAFrameSplitAcrossChunks() {
            ProxyStreamUsageTap tap = completionsTap();

            feed(tap, "data: {\"choices\":[],\"usa");
            feed(tap, "ge\":{\"prompt_tokens\":7,\"comple");
            assertThat(tap.finalUsage()).isNull();
            feed(tap, "tion_tokens\":3}}\n");

            assertThat(tap.finalUsage()).isEqualTo(new ProxyTokenUsage(7, 3, 0, 0, 0));
        }

        /** The reported figure is cumulative for the whole response, so a repeat must not be billed twice. */
        @Test
        @DisplayName("a repeated usage block replaces the earlier one rather than adding to it")
        void laterUsageReplacesEarlier() {
            ProxyStreamUsageTap tap = completionsTap();

            feed(tap, "data: {\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":1}}\n");
            feed(tap, "data: {\"usage\":{\"prompt_tokens\":9,\"completion_tokens\":4}}\n");

            var observed = tap.observed();
            assertThat(observed).isNotNull();
            assertThat(observed.billableInputTokens()).isEqualTo(9);
            assertThat(observed.outputTokens()).isEqualTo(4);
        }

        @Test
        @DisplayName("a stream cut off before the usage frame reports nothing rather than a guess")
        void aTruncatedStreamReportsNothing() {
            ProxyStreamUsageTap tap = completionsTap();

            feed(tap, "data: {\"choices\":[{\"delta\":{\"content\":\"partial answ\"}}],\"usage\":null}\n\n");

            assertThat(tap.observed()).isNull();
        }

        @Test
        void marksInvalidUsage() {
            ProxyStreamUsageTap tap = completionsTap();

            feed(tap, "data: {\"usage\":{\"prompt_tokens\":1,\"prompt_tokens_details\":{\"cached_tokens\":2}}}\n");

            assertThat(tap.observed()).isNull();
            assertThat(tap.hasMalformedUsage()).isTrue();
        }

        @Test
        @DisplayName("non-data lines are not parsed as frames")
        void ignoresNonDataLines() {
            ProxyStreamUsageTap tap = completionsTap();

            feed(tap, ": keep-alive with the word usage in it\n");
            feed(tap, "event: {\"usage\":{\"prompt_tokens\":999}}\n");

            assertThat(tap.observed()).isNull();
        }

        @Test
        @DisplayName("an unterminated frame is abandoned, and the next frame is still read")
        void abandonsAnOversizedFrameAndResynchronises() {
            ProxyStreamUsageTap tap = completionsTap();

            String filler = "x".repeat(64 * 1024);
            for (int i = 0; i < 20; i++) {
                feed(tap, filler);
            }
            feed(tap, "\ndata: {\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":2}}\n");

            assertThat(tap.observed()).isNotNull();
            assertThat(tap.observed().billableInputTokens()).isEqualTo(5);
        }
    }

    @Nested
    class ResponsesProtocol {

        @ParameterizedTest
        @ValueSource(strings = {"response.completed", "response.incomplete", "response.failed"})
        void shouldRequireUsageOnTheTerminalEvent(String type) {
            var tap = new ProxyStreamUsageTap(MAPPER, true);
            feed(tap, """
                    data: {"type":"response.in_progress","response":{"usage":{"input_tokens":11,"output_tokens":1}}}

                    data: {"type":"%s","response":{"usage":null}}

                    """.formatted(type));
            assertThat(tap.observed()).isEqualTo(new ProxyTokenUsage(11, 1, 0, 0, 0));
            assertThat(tap.finalUsage()).isNull();
        }

        @Test
        void shouldKeepFinalUsageWhenAFailedResponseReportsItsTotals() {
            var tap = new ProxyStreamUsageTap(MAPPER, true);
            feed(tap, """
                    data: {"type":"response.failed","response":{"status":"failed","usage":{"input_tokens":11,"output_tokens":4}}}

                    """);
            assertThat(tap.finalUsage()).isEqualTo(new ProxyTokenUsage(11, 4, 0, 0, 0));
            assertThat(tap.stopReason()).isEqualTo("failed");
        }

        /**
         * The responses API nests usage under the terminal event's {@code response} envelope, which is
         * why the tap tries both placements.
         */
        @Test
        @DisplayName("reads usage from the response.completed envelope")
        void readsUsageFromTheCompletedEvent() {
            ProxyStreamUsageTap tap = new ProxyStreamUsageTap(MAPPER, true);

            feed(tap, "data: {\"type\":\"response.output_text.delta\",\"delta\":\"hi\"}\n\n");
            feed(
                    tap,
                    "data: {\"type\":\"response.completed\",\"response\":{\"usage\":{\"input_tokens\":200,"
                            + "\"output_tokens\":70,\"input_tokens_details\":{\"cached_tokens\":50},"
                            + "\"output_tokens_details\":{\"reasoning_tokens\":25}}}}\n\n");

            ProxyTokenUsage observed = tap.observed();
            assertThat(observed).isNotNull();
            assertThat(observed.billableInputTokens()).isEqualTo(150);
            assertThat(observed.cacheReadTokens()).isEqualTo(50);
            assertThat(observed.outputTokens()).isEqualTo(70);
            assertThat(observed.reasoningTokens()).isEqualTo(25);
        }

        @Test
        @DisplayName("an incomplete response is billed for the tokens it did burn")
        void billsAnIncompleteResponse() {
            ProxyStreamUsageTap tap = new ProxyStreamUsageTap(MAPPER, true);

            feed(
                    tap,
                    "data: {\"type\":\"response.incomplete\",\"response\":{\"usage\":{\"input_tokens\":11,"
                            + "\"output_tokens\":4}}}\n\n");

            assertThat(tap.finalUsage()).isEqualTo(new ProxyTokenUsage(11, 4, 0, 0, 0));
        }
    }
}
