package de.tum.cit.aet.hephaestus.reviews.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Which stored reasons staff read (ADR 0125). */
@Tag("unit")
public class ReviewWithholdingsTest {

    private static final String WITHHELD = ReviewStopReason.RESULT_WITHHELD.name();

    /**
     * Every reason that code can store and that staff do not read on a personal review as it is stored, apart from the
     * candidate refusals. All other reasons are shown. A new reason fails this test until somebody decides: list it
     * here, or add it to the shown reasons in {@link ReviewWithholdings} when it says nothing about a person's own data
     * or choice, nor about what the review tried to record.
     */
    private static final Set<String> NOT_SHOWN = Set.of(
            // A person's choice. It reads as a role that no eligible person holds, on every review.
            ReviewWithholdings.CONSENT_WITHHELD,
            // What happened to a person's data. An erasure is one cause of the second.
            ReviewStopReason.PERSON_DATA_ERASED.name(),
            ReviewWithholdings.COPY_AUTHORITY_UNAVAILABLE,
            // The runner also ends an attempt to record Met with it, when it did not read each selected line.
            ReviewStopReason.EVIDENCE_TOO_LARGE.name(),
            // Only history holds these two, so nobody has decided to show them.
            ReviewStopReason.LEGACY_FAILURE.name(),
            ReviewStopReason.LEGACY_SCOPE_UNKNOWN.name());

    private static final Set<ReviewAudience> OTHER_AUDIENCES =
            EnumSet.complementOf(EnumSet.of(ReviewAudience.PERSONAL));

    @Test
    void shouldShowEachReasonOfAPersonalReviewOnlyWhenSomebodyAllowedIt() {
        var changed = reasonsApartFromRefusals()
                .filter(reason -> !reason.equals(ReviewWithholdings.shownToStaff(ReviewAudience.PERSONAL, reason)))
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(changed).containsExactlyInAnyOrderElementsOf(NOT_SHOWN);
    }

    /** A refusal can name the outcome that the review tried to record, so none is shown. */
    @ParameterizedTest
    @EnumSource(CandidateRefusal.class)
    void shouldSayOnlyThatAResultWasWithheldForEachRefusalOnAPersonalReview(CandidateRefusal refusal) {
        assertThat(ReviewWithholdings.shownToStaff(ReviewAudience.PERSONAL, refusal.wireValue()))
                .isEqualTo(WITHHELD);
    }

    @Test
    void shouldNotShowAReasonThatNoCodeKnowsOnAPersonalReview() {
        for (var unknown : Set.of("a_new_refusal", "SOME_NEW_REASON", "LEGACY_AMBIGUOUS_RESULTS"))
            assertThat(ReviewWithholdings.shownToStaff(ReviewAudience.PERSONAL, unknown))
                    .as(unknown)
                    .isEqualTo(WITHHELD);
        assertThat(ReviewWithholdings.shownToStaff(ReviewAudience.PERSONAL, null))
                .isNull();
    }

    @ParameterizedTest
    @EnumSource(ReviewAudience.class)
    void shouldReadAConsentThatIsNotInPlaceAsAnUnavailableRoleOnEveryReview(ReviewAudience audience) {
        assertThat(ReviewWithholdings.shownToStaff(audience, ReviewWithholdings.CONSENT_WITHHELD))
                .isEqualTo(ReviewWithholdings.ROLE_UNAVAILABLE);
    }

    /** The readers of these reviews read the observations too, so the reason of a withheld one tells them no more. */
    @ParameterizedTest
    @EnumSource(value = ReviewAudience.class, names = "PERSONAL", mode = EnumSource.Mode.EXCLUDE)
    void shouldKeepTheRefusalOnEveryOtherReview(ReviewAudience audience) {
        for (var refusal : CandidateRefusal.values())
            assertThat(ReviewWithholdings.shownToStaff(audience, refusal.wireValue()))
                    .isEqualTo(refusal.wireValue());
    }

    /** It then reads as the runner's other stops about a candidate, which are stored with these two reasons. */
    @Test
    void shouldReadEvidenceThatWasTooLargeAsAnyOtherFailedRunOnAPersonalReview() {
        var tooLarge = ReviewStopReason.EVIDENCE_TOO_LARGE;

        assertThat(ReviewWithholdings.shownToStaff(ReviewAudience.PERSONAL, tooLarge.name()))
                .isEqualTo(ReviewStopReason.EXECUTION_FAILED.name());
        assertThat(ReviewWithholdings.stopShownToStaff(ReviewAudience.PERSONAL, tooLarge))
                .isEqualTo(ReviewStopReason.EXECUTION_INCOMPLETE);
        for (var audience : OTHER_AUDIENCES) {
            assertThat(ReviewWithholdings.shownToStaff(audience, tooLarge.name()))
                    .isEqualTo(tooLarge.name());
            assertThat(ReviewWithholdings.stopShownToStaff(audience, tooLarge)).isEqualTo(tooLarge);
        }
    }

    @ParameterizedTest
    @EnumSource(value = ReviewStopReason.class, names = "EVIDENCE_TOO_LARGE", mode = EnumSource.Mode.EXCLUDE)
    void shouldLeaveOutWhyAPersonalReviewStoppedWhenItsPracticesDoNotShowThatReason(ReviewStopReason stop) {
        assertThat(ReviewWithholdings.stopShownToStaff(ReviewAudience.PERSONAL, stop))
                .isEqualTo(NOT_SHOWN.contains(stop.name()) ? null : stop);
        for (var audience : OTHER_AUDIENCES)
            assertThat(ReviewWithholdings.stopShownToStaff(audience, stop)).isEqualTo(stop);
    }

    /** A new script stop fails this test until somebody decides whether it says anything about the candidate. */
    @Test
    void shouldLeaveOutEachScriptStopThatIsAboutTheCandidateOfAPersonalReview() {
        var hidden = Arrays.stream(ScriptStopReason.values())
                .filter(stop -> ReviewWithholdings.scriptShownToStaff(ReviewAudience.PERSONAL, run(stop))
                                .stopReason()
                        == null)
                .toList();

        assertThat(hidden)
                .containsExactlyInAnyOrder(
                        ScriptStopReason.TOO_LARGE,
                        ScriptStopReason.OFF_FORMAT,
                        ScriptStopReason.INVALID_CANDIDATE,
                        ScriptStopReason.UNREAD_EVIDENCE,
                        ScriptStopReason.UNCHECKED_ANSWER);
    }

    @Test
    void shouldKeepTheRunButNotTheErrorOfAPersonalReviewsScript() {
        var run = run(ScriptStopReason.ERROR);

        assertThat(ReviewWithholdings.scriptShownToStaff(ReviewAudience.PERSONAL, run))
                .usingRecursiveComparison()
                .ignoringFields("error", "errorWithheld", "noResultCause")
                .isEqualTo(run);
        assertThat(ReviewWithholdings.scriptShownToStaff(ReviewAudience.PERSONAL, run))
                .extracting(PracticeScriptRunDTO::error, PracticeScriptRunDTO::noResultCause)
                .containsOnlyNulls();
        assertThat(ReviewWithholdings.scriptShownToStaff(ReviewAudience.PERSONAL, run)
                        .errorWithheld())
                .isTrue();
        for (var audience : OTHER_AUDIENCES)
            assertThat(ReviewWithholdings.scriptShownToStaff(audience, run)).isEqualTo(run);
    }

    private static PracticeScriptRunDTO run(ScriptStopReason stop) {
        return new PracticeScriptRunDTO(
                UUID.randomUUID(),
                1,
                "1",
                "2",
                ScriptRunStatus.FAILED,
                ScriptKind.CUSTOM,
                stop,
                ScriptNoResultCause.EVIDENCE_NOT_READ,
                Instant.EPOCH,
                5L,
                "met_coverage_incomplete: a MET result needs complete coverage",
                false,
                3);
    }

    /** Every reason that code can store for a practice. */
    public static Stream<String> everyReason() {
        return Stream.concat(
                reasonsApartFromRefusals(),
                Arrays.stream(CandidateRefusal.values()).map(CandidateRefusal::wireValue));
    }

    private static Stream<String> reasonsApartFromRefusals() {
        return Stream.concat(
                withholdingConstants(), Arrays.stream(ReviewStopReason.values()).map(Enum::name));
    }

    private static Stream<String> withholdingConstants() {
        return Arrays.stream(ReviewWithholdings.class.getFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()) && field.getType() == String.class)
                .map(field -> {
                    try {
                        return (String) field.get(null);
                    } catch (IllegalAccessException unreadable) {
                        throw new IllegalStateException(unreadable);
                    }
                });
    }
}
