package de.tum.cit.aet.hephaestus.mentor.agent.composer;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.aimodels.agent.proxy.ComposerStreamAnswer;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class ComposerRequestsTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The transcript compares replies by digest, so a streamed answer must give the digest of the unstreamed one. */
    @Test
    void shouldReadAStreamedAnswerAsTheReplyItAnswersWithoutStreaming() throws Exception {
        var streamed = new ComposerStreamAnswer(LlmApiProtocol.OPENAI_COMPLETIONS, MAPPER);
        streamed.accept("""
                data: {"choices":[{"index":0,"delta":{"role":"assistant","reasoning_content":"Look at the catch."}}]}

                data: {"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call-1","type":"function","function":{"name":"check_package","arguments":"{\\"pieces\\":[]}"}}]}}]}

                data: {"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

                data: [DONE]

                """.getBytes(StandardCharsets.UTF_8));
        var unstreamed = MAPPER.readTree("""
                {"choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant","content":null,
                 "tool_calls":[{"id":"call-1","type":"function","function":{"name":"check_package","arguments":"{\\"pieces\\":[]}"}}],
                 "reasoning_content":"Look at the catch."}}]}""");

        var requests = new ComposerRequests(MAPPER);
        assertThat(requests.reply(LlmApiProtocol.OPENAI_COMPLETIONS, Objects.requireNonNull(streamed.answer())))
                .isEqualTo(requests.reply(LlmApiProtocol.OPENAI_COMPLETIONS, unstreamed));
    }
}
