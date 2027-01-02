package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The stop reason of a review whose run ended with no reason of its own, from its withheld memberships' reasons. */
@Tag("unit")
class ReviewUnmeasuredReasonTest {

    /** Every reason that a run or admission writes on a membership for a fault, and the legacy history reasons. */
    static Stream<String> failures() {
        return Stream.of(
                        Arrays.stream(ReviewStopReason.values())
                                .map(Enum::name)
                                .filter(reason -> !ReviewWithholdings.DELIBERATE.contains(reason)),
                        Arrays.stream(CandidateRefusal.values()).map(CandidateRefusal::wireValue),
                        Stream.of("COPY_AUTHORITY_UNAVAILABLE", "inadmissible_checks"))
                .flatMap(reasons -> reasons);
    }

    @Test
    void unreadIssueIsFinal() {
        var reason = ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE.name();
        assertThat(ReviewTermination.unmeasuredReason(Set.of(reason)))
                .isEqualTo(ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE);
        assertThat(ReviewWithholdings.CARRIED).doesNotContain(reason);
        assertThat(ReviewWithholdings.FOLLOW_UP).doesNotContain(reason);
        assertThat(ReviewWithholdings.NOT_OWED_AFTER_HANDOVER).contains(reason);
    }

    @Test
    void shouldEndAsReplacedWhenTheWorkChangedForEveryWithheldPractice() {
        assertThat(ReviewTermination.unmeasuredReason(Set.of(ReviewStopReason.REPLACED.name())))
                .isEqualTo(ReviewStopReason.REPLACED);
    }

    @Test
    void shouldEndAsSourcesMovedWhenTheSourcesMovedForEveryWithheldPracticeAndNotEveryOneWasReplaced() {
        assertThat(ReviewTermination.unmeasuredReason(Set.of(ReviewStopReason.SOURCES_MOVED.name())))
                .isEqualTo(ReviewStopReason.SOURCES_MOVED);
        assertThat(ReviewTermination.unmeasuredReason(
                        Set.of(ReviewStopReason.REPLACED.name(), ReviewStopReason.SOURCES_MOVED.name())))
                .isEqualTo(ReviewStopReason.SOURCES_MOVED);
    }

    /** A practice that never ran is owed, not withheld on purpose: its review's execution did not finish. */
    @Test
    void shouldEndAsExecutionIncompleteWhenAPracticeNeverRan() {
        assertThat(ReviewTermination.unmeasuredReason(Set.of(ReviewStopReason.NOT_RUN.name())))
                .isEqualTo(ReviewStopReason.EXECUTION_INCOMPLETE);
        assertThat(ReviewWithholdings.CARRIED).contains(ReviewStopReason.NOT_RUN.name());
    }

    @Test
    void shouldEndAsStaleRolloutWhenTheReviewSettingsChangedForEveryWithheldPractice() {
        assertThat(ReviewTermination.unmeasuredReason(Set.of(ReviewWithholdings.STALE_ROLLOUT_REVISION)))
                .isEqualTo(ReviewStopReason.STALE_ROLLOUT_REVISION);
    }

    /** A refused board review withholds every practice it has left, whatever withheld others before. */
    @ParameterizedTest
    @ValueSource(strings = {ReviewWithholdings.ROLE_UNAVAILABLE, "COPY_AUTHORITY_UNAVAILABLE"})
    void shouldEndAsBoardReviewsOffWhenTheBoardSwitchWithheldAPractice(String earlier) {
        assertThat(ReviewTermination.unmeasuredReason(Set.of(ReviewStopReason.BOARD_REVIEWS_OFF.name(), earlier)))
                .isEqualTo(ReviewStopReason.BOARD_REVIEWS_OFF);
        assertThat(ReviewWithholdings.CARRIED).doesNotContain(ReviewStopReason.BOARD_REVIEWS_OFF.name());
        assertThat(ReviewWithholdings.FOLLOW_UP).doesNotContain(ReviewStopReason.BOARD_REVIEWS_OFF.name());
    }

    /** An admin turned Reviews off on purpose, so no practice of the review reads as a failure or as owed. */
    @Test
    void shouldKeepTheSwitchAsTheReasonOfEveryPracticeThatItLeftUnmeasured() {
        var off = ReviewStopReason.PRACTICES_DISABLED;
        assertThat(ReviewWithholdings.unmeasured(off)).isEqualTo(off);
        assertThat(ReviewWithholdings.DELIBERATE).contains(off.name());
        assertThat(ReviewWithholdings.CARRIED).doesNotContain(off.name());
        assertThat(ReviewWithholdings.FOLLOW_UP).doesNotContain(off.name());
    }

    @Test
    void shouldEndAsNotReadyForEachOtherReasonThatWithholdsAPracticeOnPurpose() {
        assertThat(ReviewWithholdings.DELIBERATE)
                .filteredOn(reason -> !reason.equals(ReviewStopReason.REPLACED.name())
                        && !reason.equals(ReviewStopReason.LINKED_WORK_NOT_ACCESSIBLE.name())
                        && !reason.equals(ReviewStopReason.SOURCES_MOVED.name())
                        && !reason.equals(ReviewWithholdings.STALE_ROLLOUT_REVISION)
                        && !reason.equals(ReviewStopReason.BOARD_REVIEWS_OFF.name()))
                .allSatisfy(reason -> assertThat(ReviewTermination.unmeasuredReason(Set.of(reason)))
                        .as(reason)
                        .isEqualTo(ReviewStopReason.READINESS_REFUSED));
    }

    /** Consent is not evidence: a person who opts in later is reviewed by a later event, so nothing carries it. */
    @Test
    void shouldEndAsNotReadyAndCarryNothingWhenConsentWithheldEveryPractice() {
        assertThat(ReviewTermination.unmeasuredReason(Set.of(ReviewWithholdings.CONSENT_WITHHELD)))
                .isEqualTo(ReviewStopReason.READINESS_REFUSED);
        assertThat(ReviewWithholdings.CARRIED).doesNotContain(ReviewWithholdings.CONSENT_WITHHELD);
        assertThat(ReviewWithholdings.FOLLOW_UP).doesNotContain(ReviewWithholdings.CONSENT_WITHHELD);
        assertThat(ReviewWithholdings.NOT_OWED_AFTER_HANDOVER).contains(ReviewWithholdings.CONSENT_WITHHELD);
    }

    @Test
    void shouldEndAsNotReadyForAMixOfASelectionReasonACaptureRefusalAndAReplacement() {
        assertThat(ReviewTermination.unmeasuredReason(
                        Set.of(ReviewWithholdings.ROLE_UNAVAILABLE, ReviewStopReason.READINESS_REFUSED.name())))
                .isEqualTo(ReviewStopReason.READINESS_REFUSED);
        assertThat(ReviewTermination.unmeasuredReason(
                        Set.of(ReviewStopReason.REPLACED.name(), ReviewWithholdings.SOURCE_CONTRACT_UNSUPPORTED)))
                .isEqualTo(ReviewStopReason.READINESS_REFUSED);
        assertThat(ReviewTermination.unmeasuredReason(
                        Set.of(ReviewWithholdings.STALE_ROLLOUT_REVISION, ReviewWithholdings.WORKSPACE_INACTIVE)))
                .isEqualTo(ReviewStopReason.READINESS_REFUSED);
        assertThat(ReviewTermination.unmeasuredReason(
                        Set.of(ReviewStopReason.REPLACED.name(), ReviewWithholdings.STALE_ROLLOUT_REVISION)))
                .isEqualTo(ReviewStopReason.READINESS_REFUSED);
    }

    @ParameterizedTest
    @MethodSource("failures")
    void shouldStayIncompleteWhenARunOrAdmissionWithheldAPractice(String failure) {
        assertThat(ReviewTermination.unmeasuredReason(Set.of(failure)))
                .isEqualTo(ReviewStopReason.EXECUTION_INCOMPLETE);
        assertThat(ReviewTermination.unmeasuredReason(Set.of(failure, ReviewWithholdings.ROLE_UNAVAILABLE)))
                .isEqualTo(ReviewStopReason.EXECUTION_INCOMPLETE);
    }

    @Test
    void shouldStayIncompleteWithoutAWithheldReason() {
        Set<@Nullable String> unknown = new HashSet<>();
        unknown.add(null);
        assertThat(ReviewTermination.unmeasuredReason(unknown)).isEqualTo(ReviewStopReason.EXECUTION_INCOMPLETE);
        assertThat(ReviewTermination.unmeasuredReason(Set.of())).isEqualTo(ReviewStopReason.EXECUTION_INCOMPLETE);
    }
}
