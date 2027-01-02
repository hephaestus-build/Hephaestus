package de.tum.cit.aet.hephaestus.reviews.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence.Spot;
import de.tum.cit.aet.hephaestus.reviews.checks.Admission.Decision;
import de.tum.cit.aet.hephaestus.reviews.checks.Admission.End;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Coverage;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Gap;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Left;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Requirement;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Standing;
import de.tum.cit.aet.hephaestus.reviews.evidence.ReviewEvidence.Proof;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class AdmissionTest {
    private static final long ITEM = 7;
    private static final long CLARITY = 1;
    private static final Instant BEFORE = Instant.parse("2026-01-01T10:00:00Z");
    private static final Instant ORDERED = Instant.parse("2026-01-01T11:00:00Z");

    private final Map<Spot, String> digests = new HashMap<>(Map.of(spot("a"), "text a", spot("b"), "text b"));
    private final Set<UUID> told = new HashSet<>();
    private boolean later;

    private static Spot spot(String key) {
        return new Spot(ITEM, "comment", key);
    }

    private static Place at(String key) {
        return new Place("comment", key);
    }

    private static Answer answer(String key, String option, String... cited) {
        return answer(key, null, option, cited);
    }

    private static Answer answer(String key, @Nullable Requirement requirement, String option, String... cited) {
        return new Answer(
                UUID.randomUUID(),
                CLARITY,
                10,
                "RUBRIC",
                at(key),
                requirement,
                "ANSWERED",
                null,
                option,
                null,
                null,
                null,
                BEFORE,
                List.of(),
                List.of(),
                Stream.of(cited).map(AdmissionTest::proof).toList(),
                List.of());
    }

    private static Proof proof(String key) {
        return new Proof(
                "LOCATION",
                false,
                ITEM,
                9L,
                "v2",
                "comment",
                key,
                null,
                1,
                1,
                "words",
                null,
                null,
                null,
                null,
                null,
                null,
                List.of());
    }

    private static Standing check(String key, String option) {
        return standing(key, option, false, Map.of());
    }

    /** What a person answered, going by the comment {@code b}. */
    private Standing correction(String key, String option) {
        var correction = standing(key, option, true, Map.of(spot("b"), "text b"));
        told.add(correction.id());
        return correction;
    }

    private static Standing standing(String key, String option, boolean corrected, Map<Spot, String> evidence) {
        return standing(key, null, option, corrected, evidence);
    }

    private static Standing standing(
            String key,
            @Nullable Requirement requirement,
            String option,
            boolean corrected,
            Map<Spot, String> evidence) {
        return new Standing(
                UUID.randomUUID(),
                CLARITY,
                at(key),
                requirement == null ? null : requirement.item(),
                requirement == null ? null : requirement.key(),
                "text " + key,
                "ANSWERED",
                option,
                null,
                null,
                BEFORE,
                corrected,
                evidence.keySet(),
                evidence);
    }

    private static Coverage all(String... keys) {
        return new Coverage(
                CLARITY, 10, true, Stream.of(keys).map(AdmissionTest::at).toList(), List.of());
    }

    private static Coverage without(String key, Gap reason) {
        return new Coverage(CLARITY, 10, true, List.of(at(key)), List.of(new Left(at(key), reason)));
    }

    private Decision decide(Coverage coverage, @Nullable Answer answer, Standing... standing) {
        return new Admission(
                        new RunAnswers(
                                List.of(coverage), answer == null ? List.of() : List.of(answer), List.of(), digests),
                        ITEM,
                        ORDERED,
                        told,
                        List.of(standing),
                        (_, _) -> later)
                .decide();
    }

    private static void stands(Decision decision, Standing correction) {
        assertThat(decision.admitted()).isEmpty();
        assertThat(decision.ended()).isEmpty();
        assertThat(decision.unchecked()).singleElement().satisfies(one -> {
            assertThat(one.reason()).isEqualTo("CORRECTION_STANDS");
            assertThat(one.correctedCheckId()).isEqualTo(correction.id());
        });
    }

    private static void replaces(Decision decision, Standing old) {
        assertThat(decision.ended()).containsExactly(new End(old.id(), "REPLACED"));
        assertThat(decision.admitted()).singleElement().satisfies(one -> {
            assertThat(one.replaces()).isEqualTo(old.id());
            assertThat(one.history()).isFalse();
        });
    }

    @Test
    void shouldReplaceTheEarlierAnswerAboutTheSamePlace() {
        var old = check("a", "unclear");
        replaces(decide(all("a", "b"), answer("a", "clear"), old), old);
    }

    @Test
    void shouldKeepTheAnswerOfAPersonWhenTheRunBringsNothingNew() {
        var old = correction("a", "clear");
        stands(decide(all("a", "b"), answer("a", "unclear"), old), old);
        // The place itself and what the person went by are known to them.
        stands(decide(all("a", "b"), answer("a", "unclear", "a", "b"), old), old);
        stands(decide(all("a", "b"), answer("a", "clear", "c"), old), old);
    }

    @Test
    void shouldReplaceTheAnswerOfAPersonWhenTheRunCitesAnotherPlace() {
        var old = correction("a", "clear");
        replaces(decide(all("a", "b"), answer("a", "unclear", "c"), old), old);
    }

    @Test
    void shouldReplaceTheAnswerOfAPersonWhenItsPlaceOrItsEvidenceChanged() {
        var old = correction("a", "clear");
        digests.put(spot("a"), "other text");
        replaces(decide(all("a", "b"), answer("a", "unclear"), old), old);
        digests.put(spot("a"), "text a");
        digests.put(spot("b"), "other text");
        replaces(decide(all("a", "b"), answer("a", "unclear"), old), old);
    }

    @Test
    void shouldDropTheAnswerAndAskAgainOnlyForChangedWorkWhenThePersonAnsweredDuringTheRun() {
        var old = correction("a", "clear");
        told.clear();
        var unchanged = decide(all("a", "b"), answer("a", "unclear", "c"), old);
        stands(unchanged, old);
        assertThat(unchanged.askAgain()).isFalse();
        digests.put(spot("a"), "other text");
        var changed = decide(all("a", "b"), answer("a", "unclear", "c"), old);
        stands(changed, old);
        assertThat(changed.askAgain()).isTrue();
    }

    @Test
    void shouldKeepALateAnswerAsHistoryOnly() {
        later = true;
        var newer = check("a", "clear");
        var decision = decide(all("a"), answer("a", "unclear"), newer);
        assertThat(decision.ended()).isEmpty();
        assertThat(decision.admitted()).singleElement().satisfies(one -> {
            assertThat(one.history()).isTrue();
            assertThat(one.replaces()).isNull();
        });
        assertThat(decide(all(), null, newer).ended()).isEmpty();
    }

    @Test
    void shouldKeepTheEarlierAnswerAboutAPlaceThatCouldNotBeRead() {
        var old = check("a", "clear");
        digests.remove(spot("a"));
        var decision = decide(without("a", Gap.UNREADABLE), null, old);
        assertThat(decision.ended()).isEmpty();
        assertThat(decision.unchecked())
                .singleElement()
                .satisfies(one -> assertThat(one.reason()).isEqualTo("UNREADABLE"));
    }

    @Test
    void shouldEndTheEarlierAnswerAboutAPlaceWithOtherWordsWithoutANewOne() {
        var old = check("a", "clear");
        digests.put(spot("a"), "other text");
        assertThat(decide(without("a", Gap.LIMIT), null, old).ended())
                .containsExactly(new End(old.id(), "SUBJECT_CHANGED"));
    }

    @Test
    void shouldEndTheAnswerAboutAPlaceThatIsGoneOnlyWithACompleteListing() {
        var old = check("gone", "clear");
        assertThat(decide(all("a", "b"), null, old).ended()).containsExactly(new End(old.id(), "SUBJECT_CHANGED"));
        assertThat(decide(new Coverage(CLARITY, 10, false, List.of(at("a")), List.of()), null, old)
                        .ended())
                .isEmpty();
    }

    @Test
    void shouldFollowTheOnePlaceThatHasTheTextOfTheOneThatIsGone() {
        var old = check("gone", "clear");
        digests.put(spot("new"), "text gone");
        var decision = decide(all("a", "new"), null, old);
        assertThat(decision.ended()).containsExactly(new End(old.id(), "REPLACED"));
        assertThat(decision.moved()).singleElement().satisfies(one -> {
            assertThat(one.from()).isEqualTo(old.id());
            assertThat(one.place()).isEqualTo(at("new"));
        });
        // Two places with the same text leave open which one it is.
        digests.put(spot("twin"), "text gone");
        var unsure = decide(all("a", "new", "twin"), null, old);
        assertThat(unsure.moved()).isEmpty();
        assertThat(unsure.ended()).containsExactly(new End(old.id(), "SUBJECT_CHANGED"));
    }

    @Test
    void shouldNamePlacesThatWereNotSelectedOnlyWhenTheyHaveAnAnswer() {
        var never = decide(without("a", Gap.NOT_SELECTED), null);
        assertThat(never.unchecked()).isEmpty();
        assertThat(never.notSelected()).containsExactly(Map.entry(CLARITY, 1));
        var answered = decide(without("a", Gap.NOT_SELECTED), null, check("a", "clear"));
        assertThat(answered.ended()).isEmpty();
        assertThat(answered.notSelected()).isEmpty();
        assertThat(answered.unchecked()).hasSize(1);
    }

    private static Requirement requirement(String key, String words) {
        return new Requirement(
                key,
                new Proof(
                        "LOCATION",
                        false,
                        8,
                        9L,
                        "v1",
                        "body",
                        null,
                        null,
                        null,
                        null,
                        words,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        List.of()));
    }

    @Test
    void shouldEndTheAnswerAboutARequirementThatTheWorkNoLongerStates() {
        var kept = requirement("kept", "It retries.");
        var gone = requirement("gone", "It is fast.");
        var old = standing("a", gone, "met", false, Map.of());
        var same = standing("a", kept, "met", false, Map.of());
        var person = standing("a", requirement("person", "It logs."), "met", true, Map.of());
        told.add(person.id());
        var decision = decide(all("a"), answer("a", kept, "not_met"), old, same, person);
        assertThat(decision.ended())
                .containsExactlyInAnyOrder(new End(same.id(), "REPLACED"), new End(old.id(), "SUBJECT_CHANGED"));
    }

    @Test
    void shouldEndTheAnswersToAQuestionThatTheWorkflowNoLongerAsks() {
        var old = check("a", "clear");
        var other = new Coverage(2, 20, true, List.of(at("a")), List.of(new Left(at("a"), Gap.LIMIT)));
        assertThat(decide(other, null, old).ended()).containsExactly(new End(old.id(), "NO_LONGER_ASKED"));
    }
}
