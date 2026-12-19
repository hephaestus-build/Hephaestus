package de.tum.cit.aet.hephaestus.mentor.agent.composer;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class AdmissionTest {
    @Test
    void shouldOweAWithholdingForAnAnsweredPracticeBesideAnOpenPrivatePractice() {
        var answered = UUID.randomUUID();
        var offered = UUID.randomUUID();
        var problem = UUID.randomUUID();
        var projected = FeedbackPackageFixtures.mixedPrivate(answered, "answered", offered, problem);

        assertThat(projected.nothingNew())
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        FeedbackDestination.PRACTICE_PAGE, List.of(List.of(answered)),
                        FeedbackDestination.CONVERSATION, List.of(List.of(answered))));
        assertThat(projected.results())
                .singleElement()
                .satisfies(row -> assertThat(row.path("resultId").asString()).isEqualTo(offered.toString()));
        assertThat(projected.routedTo("PRACTICE_PAGE", "offered")).isTrue();
        assertThat(projected.routedTo("CONVERSATION", "offered")).isTrue();
    }

    @Test
    void shouldOweTheSameUnavailableRoutingWithAndWithoutAnAnswer() {
        var result = UUID.randomUUID();
        var problem = UUID.randomUUID();
        var response = new JsonMapper().readTree("""
            {
              "admitted": [
                {"resultId":"%1$s","practiceSlug":"unavailable","outcome":"NOT_MET","problems":[{"id":"%2$s"}]}
              ],
              "practicePageSupport": {"state":"UNAVAILABLE","readAt":"2026-10-14T00:00:00Z"},
              "conversationEligibility": {"state":"REFUSED","readAt":"2026-10-14T00:00:00Z"}
            }
            """.formatted(result, problem));
        var admitted = Admission.of(response, Map.of());
        var projected = admitted.forComposition(Set.of(problem), Map.of());

        assertThat(projected.results()).isEmpty();
        assertThat(projected.nothingNew()).isEmpty();
        assertThat(projected.unavailablePrivate())
                .isEqualTo(admitted.unavailablePrivate())
                .containsOnlyKeys(FeedbackDestination.PRACTICE_PAGE)
                .containsEntry(FeedbackDestination.PRACTICE_PAGE, List.of(List.of(result)));
    }
}
