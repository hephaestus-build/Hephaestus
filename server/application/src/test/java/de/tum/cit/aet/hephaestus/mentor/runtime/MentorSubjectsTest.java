package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.Observation;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort.StoredWorkVersion;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.contract.OpenableItems;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class MentorSubjectsTest extends BaseUnitTest {
    private static final long WORKSPACE = 4;
    private static final long READER = 9;
    private static final UUID RESULT = UUID.fromString("26ca21eb-34b3-4668-9816-edc4de0b0dde");

    private final JsonMapper json = new JsonMapper();
    private final OpenableItems work = mock(OpenableItems.class);
    private final AssessmentPort assessments = mock(AssessmentPort.class);
    private final MentorSubjects subjects = new MentorSubjects(work, assessments);

    private void open(Set<Long> items, Map<Long, String> revisions) {
        var opening = mock(OpenableItems.Opening.class);
        when(opening.items()).thenReturn(items);
        when(opening.revisions()).thenReturn(revisions);
        when(work.open(WORKSPACE, READER, List.of(42L))).thenReturn(opening);
    }

    private JsonNode now(String subject) {
        return subjects.now(WORKSPACE, READER, json.readTree(subject));
    }

    private String state(String subject) {
        return now(subject).required("state").asString();
    }

    private static String result(String id) {
        return "{\"item\":\"42\",\"part\":{\"kind\":\"result\",\"id\":\"" + id + "\"}}";
    }

    @Test
    void shouldTellAChangeOnlyWhenThePersonSawAnotherRevision() {
        open(Set.of(42L), Map.of(42L, "r2"));
        assertThat(state("{\"item\":\"42\",\"revision\":\"r2\"}")).isEqualTo("open");
        assertThat(state("{\"item\":\"42\",\"part\":{\"kind\":\"file\",\"id\":\"a.ts:NEW:9\"},\"revision\":\"r1\"}"))
                .isEqualTo("changed");
        assertThat(state("{\"item\":\"42\"}")).isEqualTo("open");
        verifyNoInteractions(assessments);
    }

    @Test
    void shouldTellAChangeWhenTheToolNamesNoRevisionAnyMore() {
        open(Set.of(42L), Map.of());
        assertThat(state("{\"item\":\"42\",\"revision\":\"r1\"}")).isEqualTo("changed");
    }

    @Test
    void shouldGiveNoWordsOfWorkThatClosedAfterTheQuestion() {
        open(Set.of(), Map.of());
        assertThat(now(result(RESULT.toString()))).isEqualTo(json.readTree("{\"state\":\"unavailable\"}"));
        verifyNoInteractions(assessments);
    }

    @Test
    void shouldGiveTheWordsOfAnObservationThatThisPersonMayReadOnThisItem() {
        open(Set.of(42L), Map.of());
        when(assessments.quotedObservation(WORKSPACE, READER, RESULT))
                .thenReturn(Optional.of(observation(42L, null)))
                .thenReturn(Optional.of(observation(42L, NoLongerHolds.WORK_CHANGED)))
                .thenReturn(Optional.of(observation(43L, null)))
                .thenReturn(Optional.empty());
        assertThat(now(result(RESULT.toString())).required("words").asString())
                .contains("Tests cover the change", "NOT_MET", "No test fails without the change.")
                .doesNotContain("changed after");
        assertThat(now(result(RESULT.toString())).required("words").asString())
                .contains("The work changed after this observation.");
        for (var id : List.of(RESULT.toString(), RESULT.toString(), "no-uuid"))
            assertThat(now(result(id))).isEqualTo(json.readTree("{\"state\":\"unavailable\"}"));
    }

    private static Observation observation(long item, @Nullable NoLongerHolds lapsed) {
        return new Observation(
                RESULT,
                UUID.randomUUID(),
                "tests",
                "Tests cover the change",
                1,
                item,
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
                null,
                null,
                null,
                null,
                null,
                null,
                new HistoryCustody(true, false, List.of(), List.of(), List.of()));
    }
}
