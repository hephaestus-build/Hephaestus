package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class GitLabNotesApiTest extends BaseUnitTest {
    @Test
    void shouldRequireARefusalOfOnlyThePosition() {
        String refusal = """
                {"message":{"position":["is invalid"]}}
                """;
        assertThat(answer(400, refusal).refusedPosition()).isTrue();
        assertThat(answer(422, refusal).refusedPosition()).isTrue();
        assertThat(answer(429, refusal).refusedPosition()).isFalse();
        assertThat(answer(504, refusal).refusedPosition()).isFalse();
        assertThat(answer(400, "invalid position").refusedPosition()).isFalse();
        assertThat(answer(400, """
                {"message":{"position":["is invalid"],"note":["is too long"]}}
                """).refusedPosition()).isFalse();
        assertThat(answer(422, """
                {"message":{"position":["is invalid",null]}}
                """).refusedPosition()).isFalse();
    }

    private static GitLabNotesApi.Answer answer(int status, String body) {
        var signal = new ProviderReply.Signal(status, Map.of(), List.of(), null, null);
        return new GitLabNotesApi.Answer(ProviderReply.classify(signal, Instant.now()), null, body);
    }
}
