package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class StaffStopReasonsTest extends BaseUnitTest {

    @Test
    void shouldShowEveryReasonOfTheGroupAsNotSentAgainAndEveryOtherAsStored() {
        for (var reason : FeedbackStopReason.values()) {
            assertThat(StaffStopReasons.shown(reason))
                    .as(reason.name())
                    .isEqualTo(
                            StaffStopReasons.NOT_SENT_AGAIN.contains(reason)
                                    ? FeedbackStopReason.NOT_SENT_AGAIN
                                    : reason);
        }
        assertThat(StaffStopReasons.shown(null)).isNull();
        assertThat(StaffStopReasons.NOT_SENT_AGAIN)
                .contains(
                        // The person answered.
                        FeedbackStopReason.REACTED_DISAGREE,
                        FeedbackStopReason.REACTED_NOT_APPLICABLE,
                        // The person set it for themselves.
                        FeedbackStopReason.NO_AI,
                        FeedbackStopReason.DELIVERY_OFF,
                        FeedbackStopReason.PERSON_SUPPRESSED,
                        FeedbackStopReason.RECIPIENT_UNAVAILABLE,
                        FeedbackStopReason.CONSENT_WITHHELD,
                        // No person caused it, so the group says nothing about the person.
                        FeedbackStopReason.COMPOSER_WITHHELD,
                        FeedbackStopReason.NOTHING_NEW);
    }

    /** The reads filter and count in SQL, so the list there must name the same reasons. */
    @Test
    void shouldGroupTheSameReasonsInSqlAsInCode() {
        assertThat(StaffStopReasons.NOT_SENT_AGAIN_SQL.split(","))
                .containsExactlyInAnyOrderElementsOf(Arrays.stream(FeedbackStopReason.values())
                        .filter(StaffStopReasons.NOT_SENT_AGAIN::contains)
                        .map(reason -> "'" + reason.name() + "'")
                        .collect(Collectors.toList()));
    }
}
