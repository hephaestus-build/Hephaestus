package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Arrays;
import java.util.EnumSet;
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
                .containsExactlyInAnyOrder(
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
                        FeedbackStopReason.NOTHING_NEW,
                        FeedbackStopReason.REPEATS_DELIVERED_NOTE);
    }

    /** A new reason is in neither list, so this fails until somebody decided whether it tells staff of a person. */
    @Test
    void shouldNameEveryReasonThatStaffReadAsStored() {
        assertThat(EnumSet.complementOf(EnumSet.copyOf(StaffStopReasons.NOT_SENT_AGAIN)))
                .containsExactlyInAnyOrder(
                        FeedbackStopReason.VOLUME_CAPPED,
                        FeedbackStopReason.CONVERSATION_EXPIRED,
                        FeedbackStopReason.DELIVERY_UNCONFIRMED,
                        FeedbackStopReason.ITEM_GONE,
                        FeedbackStopReason.ITEM_NOT_VISIBLE,
                        FeedbackStopReason.ITEM_CLOSED,
                        FeedbackStopReason.ITEM_MERGED,
                        FeedbackStopReason.ITEM_STATE_INELIGIBLE,
                        FeedbackStopReason.ISSUE_SNAPSHOT_CHANGED,
                        FeedbackStopReason.PUBLIC_SUBJECT_INELIGIBLE,
                        FeedbackStopReason.EMPTY_AFTER_SANITIZE,
                        FeedbackStopReason.INSTANCE_SILENCED,
                        FeedbackStopReason.FEEDBACK_OFF,
                        FeedbackStopReason.FEEDBACK_ON_REQUEST,
                        FeedbackStopReason.WORKSPACE_DISABLED,
                        FeedbackStopReason.WORKSPACE_DELIVERY_PAUSED,
                        FeedbackStopReason.STALE_ROLLOUT_REVISION,
                        FeedbackStopReason.OUTSIDE_CURRENT_SCOPE,
                        FeedbackStopReason.APPROVAL_STALE,
                        FeedbackStopReason.PRACTICE_REQUIRES_APPROVAL,
                        FeedbackStopReason.PRACTICE_STOPPED,
                        FeedbackStopReason.APPROVAL_RETIRED,
                        FeedbackStopReason.WORK_COPY_OFF,
                        FeedbackStopReason.BACKFILL_QUIET,
                        FeedbackStopReason.RESULT_MARKED_INCORRECT,
                        FeedbackStopReason.REVIEWED_VERSION_CHANGED,
                        FeedbackStopReason.SOURCE_BRANCH_MISSING,
                        FeedbackStopReason.REVIEW_CANCELLED,
                        FeedbackStopReason.EVIDENCE_NOT_PERMITTED,
                        FeedbackStopReason.NO_EVIDENCE,
                        FeedbackStopReason.UNCORROBORATED,
                        FeedbackStopReason.PUBLIC_HISTORY_CHANGED,
                        FeedbackStopReason.PUBLIC_DELIVERY_UNRESOLVED,
                        FeedbackStopReason.STEP_LIMIT,
                        FeedbackStopReason.NOT_COMPOSED,
                        FeedbackStopReason.NOT_SENT_AGAIN,
                        FeedbackStopReason.DEADLINE_PASSED,
                        FeedbackStopReason.RESTORE_HELD,
                        FeedbackStopReason.LINEAGE_CLOSED,
                        FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT);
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
