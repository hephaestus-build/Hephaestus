package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Opened;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.OwnCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PersonalSubjectsTest extends BaseUnitTest {
    private static final long WORKSPACE = 4;
    private static final long READER = 9;
    private static final UUID CHECK = UUID.fromString("26ca21eb-34b3-4668-9816-edc4de0b0dde");

    private final JsonMapper json = new JsonMapper();
    private final OpenableItems work = mock(OpenableItems.class);
    private final OwnChecks own = mock(OwnChecks.class);
    private final PersonalSubjects subjects = new PersonalSubjects(work, own);

    private OpenableItems.Opening open(Set<Long> items) {
        var opening = mock(OpenableItems.Opening.class);
        when(opening.items()).thenReturn(items);
        when(work.open(WORKSPACE, READER, List.of(42L))).thenReturn(opening);
        return opening;
    }

    private JsonNode now(String subject) {
        return subjects.now(WORKSPACE, READER, json.readTree(subject));
    }

    private String state(String subject) {
        return now(subject).required("state").asString();
    }

    private static String check(String id) {
        return "{\"item\":\"42\",\"part\":{\"kind\":\"check\",\"id\":\"" + id + "\"}}";
    }

    @Test
    void shouldTellAChangeOnlyWhenThePersonSawAnotherRevision() {
        when(open(Set.of(42L)).revisions()).thenReturn(Map.of(42L, "r2"));
        assertThat(state("{\"item\":\"42\",\"revision\":\"r2\"}")).isEqualTo("open");
        assertThat(state("{\"item\":\"42\",\"part\":{\"kind\":\"file\",\"id\":\"a.ts:NEW:9\"},\"revision\":\"r1\"}"))
                .isEqualTo("changed");
        assertThat(state("{\"item\":\"42\"}")).isEqualTo("open");
        verifyNoInteractions(own);
    }

    @Test
    void shouldTellAChangeWhenTheToolNamesNoRevisionAnyMore() {
        when(open(Set.of(42L)).revisions()).thenReturn(Map.of());
        assertThat(state("{\"item\":\"42\",\"revision\":\"r1\"}")).isEqualTo("changed");
    }

    @Test
    void shouldGiveNoWordsOfWorkThatClosedAfterTheQuestion() {
        open(Set.of());
        assertThat(now(check(CHECK.toString()))).isEqualTo(json.readTree("{\"state\":\"unavailable\"}"));
        verifyNoInteractions(own);
    }

    @Test
    void shouldGiveTheWordsOfAnCheckThatThisPersonMayReadOnThisItem() {
        open(Set.of(42L));
        when(own.oneForConversation(WORKSPACE, READER, CHECK))
                .thenReturn(Optional.of(opened(42L, false)))
                .thenReturn(Optional.of(opened(42L, true)))
                .thenReturn(Optional.of(opened(43L, false)))
                .thenReturn(Optional.empty());
        assertThat(now(check(CHECK.toString())).required("words").asString())
                .contains("Does a test fail without the change?", "NOT_MET", "No test fails without the change.")
                .doesNotContain("changed after");
        assertThat(now(check(CHECK.toString())).required("words").asString())
                .contains("The work changed after this check.");
        for (var id : List.of(CHECK.toString(), CHECK.toString(), "no-uuid"))
            assertThat(now(check(id))).isEqualTo(json.readTree("{\"state\":\"unavailable\"}"));
    }

    private static Opened opened(long item, boolean workChanged) {
        var check = new OwnCheck(
                CHECK,
                UUID.randomUUID(),
                item,
                "Does a test fail without the change?",
                Outcome.NOT_MET,
                "No",
                "No test fails without the change.",
                Instant.EPOCH,
                null,
                List.of("tests"),
                null);
        return new Opened(check, workChanged, List.of(), List.of());
    }
}
