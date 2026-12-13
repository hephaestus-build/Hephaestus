package de.tum.cit.aet.hephaestus.integration.scm.gitlab.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class GitLabNotesApiTest extends BaseUnitTest {
    @Test
    void shouldRequireARefusalOfOnlyThePosition() {
        String refusal = """
                {"message":{"position":["is invalid"]}}
                """;
        assertThat(new GitLabNotesApi.Answer(400, null, refusal).refusedPosition())
                .isTrue();
        assertThat(new GitLabNotesApi.Answer(422, null, refusal).refusedPosition())
                .isTrue();
        assertThat(new GitLabNotesApi.Answer(429, null, refusal).refusedPosition())
                .isFalse();
        assertThat(new GitLabNotesApi.Answer(504, null, refusal).refusedPosition())
                .isFalse();
        assertThat(new GitLabNotesApi.Answer(400, null, "invalid position").refusedPosition())
                .isFalse();
        assertThat(new GitLabNotesApi.Answer(400, null, """
                {"message":{"position":["is invalid"],"note":["is too long"]}}
                """).refusedPosition()).isFalse();
        assertThat(new GitLabNotesApi.Answer(422, null, """
                {"message":{"position":["is invalid",null]}}
                """).refusedPosition()).isFalse();
    }
}
