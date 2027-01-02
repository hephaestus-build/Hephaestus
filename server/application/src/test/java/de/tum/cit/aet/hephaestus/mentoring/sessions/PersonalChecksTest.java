package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Ended;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Newest;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Opened;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Outcome;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.OwnCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Quote;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Said;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks.Work;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PersonalChecksTest extends BaseUnitTest {
    private static final long WORKSPACE = 4;
    private static final long PERSON = 9;
    private static final UUID CHECK = UUID.fromString("26ca21eb-34b3-4668-9816-edc4de0b0dde");
    private static final Instant SINCE = Instant.parse("2026-01-31T00:00:00Z");

    private final JsonMapper json = new JsonMapper();
    private final OwnChecks own = mock(OwnChecks.class);
    private final PersonalChecks checks = new PersonalChecks(own);

    private JsonNode read(String request) {
        return checks.read(WORKSPACE, PERSON, json.readTree(request));
    }

    @Test
    void shouldListWhatThePersonMayReadAndSayHowMuchItLeavesOut() {
        when(own.newest(WORKSPACE, PERSON, SINCE, 2))
                .thenReturn(new Newest(
                        List.of(check(new Work(42, "#12", 12, null), null), check(null, Ended.WORK_CHANGED)), 3, true));

        var answer = read("{\"op\":\"list\",\"since\":\"2026-01-31T00:00:00Z\",\"limit\":2}");

        assertThat(answer.required("found").asBoolean()).isTrue();
        assertThat(answer.required("items")).isEqualTo(json.readTree("[\"42\"]"));
        assertThat(answer.required("text").asString().lines())
                .containsExactly(
                        "- " + CHECK + ": \"Does a test fail without the change?\" NOT_MET (No), 1970-01-01T00:00:00Z,"
                                + " on #12: No test fails without the change.",
                        "- " + CHECK + ": \"Does a test fail without the change?\" NOT_MET (No), 1970-01-01T00:00:00Z,"
                                + " on work that the person cannot open now (no longer holds):"
                                + " No test fails without the change.",
                        "3 more cannot be read now.",
                        "There are older ones. Ask with a larger limit.");
    }

    @Test
    void shouldAskForEverythingWithoutASinceAndKeepTheLimitInsideTheRangeOfTheHistory() {
        when(own.newest(WORKSPACE, PERSON, Instant.EPOCH, 20)).thenReturn(new Newest(List.of(), 0, false));
        when(own.newest(WORKSPACE, PERSON, Instant.EPOCH, OwnChecks.MAX)).thenReturn(new Newest(List.of(), 0, false));
        when(own.newest(WORKSPACE, PERSON, Instant.EPOCH, 1)).thenReturn(new Newest(List.of(), 0, false));

        assertThat(read("{\"op\":\"list\"}").required("text").asString())
                .isEqualTo("No check that this person may read.");
        read("{\"op\":\"list\",\"limit\":100000}");
        read("{\"op\":\"list\",\"limit\":0}");

        verify(own).newest(WORKSPACE, PERSON, Instant.EPOCH, OwnChecks.MAX);
        verify(own).newest(WORKSPACE, PERSON, Instant.EPOCH, 1);
    }

    @Test
    void shouldRefuseASinceThatIsNoTime() {
        var answer = read("{\"op\":\"list\",\"since\":\"last week\"}");

        assertThat(answer.required("found").asBoolean()).isFalse();
        assertThat(answer.required("text").asString()).startsWith("Give since as a time");
        verifyNoInteractions(own);
    }

    @Test
    void shouldGiveOneCheckWithWhatExplainsItAndTheWordsThatThePersonMayOpen() {
        when(own.oneForConversation(WORKSPACE, PERSON, CHECK))
                .thenReturn(Optional.of(new Opened(
                        check(new Work(42, "#12", 12, null), null),
                        true,
                        List.of(new Said(UUID.randomUUID(), UUID.randomUUID(), "No test calls it.", "A fault stays.")),
                        List.of(new Quote("file", "upload.ts", 7, 7, "retry()")))))
                .thenReturn(Optional.of(new Opened(check(null, Ended.CORRECTED), false, List.of(), List.of())));

        var answer = read("{\"op\":\"one\",\"id\":\"" + CHECK + "\"}");

        assertThat(answer.required("found").asBoolean()).isTrue();
        assertThat(answer.required("items")).isEqualTo(json.readTree("[\"42\"]"));
        assertThat(answer.required("text").asString().lines())
                .containsExactly(
                        "Check: \"Does a test fail without the change?\" NOT_MET (No)",
                        "Practices: tests",
                        "The work changed after this check.",
                        "No test fails without the change.",
                        "Finding: No test calls it. A fault stays.",
                        "Quote (upload.ts:7): retry()");
        assertThat(read("{\"op\":\"one\",\"id\":\"" + CHECK + "\"}")
                        .required("text")
                        .asString())
                .contains("A person corrected this check.")
                .doesNotContain("changed after");
    }

    @Test
    void shouldGiveOneAnswerForAnCheckThatIsGoneOrNotThisPersonsOrNoId() {
        when(own.oneForConversation(WORKSPACE, PERSON, CHECK)).thenReturn(Optional.empty());

        var gone = read("{\"op\":\"one\",\"id\":\"" + CHECK + "\"}");

        assertThat(gone).isEqualTo(json.readTree("{\"found\":false,\"text\":\"No check has this id.\"}"));
        assertThat(read("{\"op\":\"one\",\"id\":\"r9\"}")).isEqualTo(gone);
    }

    private static OwnCheck check(@Nullable Work work, @Nullable Ended ended) {
        return new OwnCheck(
                CHECK,
                UUID.randomUUID(),
                42,
                "Does a test fail without the change?",
                Outcome.NOT_MET,
                "No",
                "No test fails without the change.",
                Instant.EPOCH,
                ended,
                List.of("tests"),
                work);
    }
}
