package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.Observation;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.ObservationHistory;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.StoredWorkVersion;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.Work;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class MentorResultsTest extends BaseUnitTest {
    private static final long WORKSPACE = 4;
    private static final long PERSON = 9;
    private static final UUID RESULT = UUID.fromString("26ca21eb-34b3-4668-9816-edc4de0b0dde");
    private static final Instant SINCE = Instant.parse("2026-01-31T00:00:00Z");

    private final JsonMapper json = new JsonMapper();
    private final AssessmentPort assessments = mock(AssessmentPort.class);
    private final MentorResults results = new MentorResults(assessments);

    private JsonNode read(String request) {
        return results.read(WORKSPACE, PERSON, json.readTree(request));
    }

    @Test
    void shouldListWhatThePersonMayReadAndSayHowMuchItLeavesOut() {
        when(assessments.observations(WORKSPACE, PERSON, SINCE, 2))
                .thenReturn(new ObservationHistory(
                        List.of(
                                observation(new Work("Retry the upload", 12, null), null, null),
                                observation(null, NoLongerHolds.NEWER_RESULT, null)),
                        3,
                        true));

        var answer = read("{\"op\":\"list\",\"since\":\"2026-01-31T00:00:00Z\",\"limit\":2}");

        assertThat(answer.required("found").asBoolean()).isTrue();
        assertThat(answer.required("items")).isEqualTo(json.readTree("[\"42\"]"));
        assertThat(answer.required("text").asString().lines())
                .containsExactly(
                        "- " + RESULT + ": \"Tests cover the change\" NOT_MET, 1970-01-01T00:00:00Z,"
                                + " on Retry the upload #12: No test fails without the change.",
                        "- " + RESULT + ": \"Tests cover the change\" NOT_MET, 1970-01-01T00:00:00Z,"
                                + " on work that the person cannot open now (no longer holds):"
                                + " No test fails without the change.",
                        "3 more cannot be read now.",
                        "There are older ones. Ask with a larger limit.");
    }

    @Test
    void shouldAskForEverythingWithoutASinceAndKeepTheLimitInsideTheRangeOfTheHistory() {
        when(assessments.observations(WORKSPACE, PERSON, Instant.EPOCH, 20))
                .thenReturn(new ObservationHistory(List.of(), 0, false));
        when(assessments.observations(WORKSPACE, PERSON, Instant.EPOCH, ResultHistoryQuery.MAX_LIMIT - 1))
                .thenReturn(new ObservationHistory(List.of(), 0, false));
        when(assessments.observations(WORKSPACE, PERSON, Instant.EPOCH, 1))
                .thenReturn(new ObservationHistory(List.of(), 0, false));

        assertThat(read("{\"op\":\"list\"}").required("text").asString())
                .isEqualTo("No observation that this person may read.");
        read("{\"op\":\"list\",\"limit\":100000}");
        read("{\"op\":\"list\",\"limit\":0}");

        verify(assessments).observations(WORKSPACE, PERSON, Instant.EPOCH, ResultHistoryQuery.MAX_LIMIT - 1);
        verify(assessments).observations(WORKSPACE, PERSON, Instant.EPOCH, 1);
    }

    @Test
    void shouldRefuseASinceThatIsNoTime() {
        var answer = read("{\"op\":\"list\",\"since\":\"last week\"}");

        assertThat(answer.required("found").asBoolean()).isFalse();
        assertThat(answer.required("text").asString()).startsWith("Give since as a time");
        verifyNoInteractions(assessments);
    }

    @Test
    void shouldGiveOneObservationWithTheEvidenceThatTheToolsOfTheWorkLeftInIt() {
        when(assessments.quotedObservation(WORKSPACE, PERSON, RESULT))
                .thenReturn(Optional.of(observation(null, null, json.readTree("{\"quote\":\"retry()\"}"))));

        var answer = read("{\"op\":\"one\",\"id\":\"" + RESULT + "\"}");

        assertThat(answer.required("found").asBoolean()).isTrue();
        assertThat(answer.required("text").asString())
                .contains("Tests cover the change", "NOT_MET", "Evidence: {\"quote\":\"retry()\"}");
    }

    @Test
    void shouldGiveOneAnswerForAnObservationThatIsGoneOrNotThisPersonsOrNoId() {
        when(assessments.quotedObservation(WORKSPACE, PERSON, RESULT)).thenReturn(Optional.empty());

        var gone = read("{\"op\":\"one\",\"id\":\"" + RESULT + "\"}");

        assertThat(gone).isEqualTo(json.readTree("{\"found\":false,\"text\":\"No observation has this id.\"}"));
        assertThat(read("{\"op\":\"one\",\"id\":\"r9\"}")).isEqualTo(gone);
    }

    private static Observation observation(
            @Nullable Work work, @Nullable NoLongerHolds lapsed, @Nullable JsonNode evidence) {
        return new Observation(
                RESULT,
                UUID.randomUUID(),
                "tests",
                "Tests cover the change",
                1,
                42L,
                "code.change",
                "r1",
                ResultOutcome.NOT_MET,
                "No test fails without the change.",
                Instant.EPOCH,
                lapsed,
                null,
                StoredWorkVersion.SAME,
                List.of(),
                List.of(),
                List.of(),
                null,
                work,
                null,
                evidence,
                null,
                null,
                null,
                new HistoryCustody(true, false, List.of(), List.of(), List.of()));
    }
}
