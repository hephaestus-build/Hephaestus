package de.tum.cit.aet.hephaestus.mentor.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Every stop reason takes a side: the person's card of the copy shows it, or it stays with the admins (CARD-COMMANDS §
 * 11 G7). A new reason fails here until it is listed on one side.
 */
@Tag("unit")
class FeedbackStopReasonSidesTest {

    private static final EnumSet<FeedbackStopReason> SHOWN = EnumSet.of(
            FeedbackStopReason.DEADLINE_PASSED,
            FeedbackStopReason.NOT_COMPOSED,
            FeedbackStopReason.COMPOSER_WITHHELD,
            FeedbackStopReason.PUBLIC_HISTORY_CHANGED,
            FeedbackStopReason.PUBLIC_DELIVERY_UNRESOLVED);

    private static final EnumSet<FeedbackStopReason> HIDDEN = EnumSet.of(
            FeedbackStopReason.VOLUME_CAPPED,
            FeedbackStopReason.NOTHING_NEW,
            FeedbackStopReason.REPEATS_DELIVERED_NOTE,
            FeedbackStopReason.REACTED_DISAGREE,
            FeedbackStopReason.REACTED_NOT_APPLICABLE,
            FeedbackStopReason.CONVERSATION_EXPIRED,
            FeedbackStopReason.DELIVERY_UNCONFIRMED,
            FeedbackStopReason.ITEM_GONE,
            FeedbackStopReason.ITEM_NOT_VISIBLE,
            FeedbackStopReason.CONSENT_WITHHELD,
            FeedbackStopReason.ITEM_CLOSED,
            FeedbackStopReason.ITEM_MERGED,
            FeedbackStopReason.ITEM_STATE_INELIGIBLE,
            FeedbackStopReason.ISSUE_SNAPSHOT_CHANGED,
            FeedbackStopReason.PUBLIC_SUBJECT_INELIGIBLE,
            FeedbackStopReason.NO_AI,
            FeedbackStopReason.DELIVERY_OFF,
            FeedbackStopReason.PERSON_SUPPRESSED,
            FeedbackStopReason.RECIPIENT_UNAVAILABLE,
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
            FeedbackStopReason.APPROVAL_RETIRED,
            FeedbackStopReason.WORK_COPY_OFF,
            FeedbackStopReason.BACKFILL_QUIET,
            FeedbackStopReason.RESULT_MARKED_INCORRECT,
            FeedbackStopReason.REVIEWED_VERSION_CHANGED,
            FeedbackStopReason.WORK_CHANGED,
            FeedbackStopReason.PRACTICE_CHANGED,
            FeedbackStopReason.WORK_AND_PRACTICE_CHANGED,
            FeedbackStopReason.SOURCE_BRANCH_MISSING,
            FeedbackStopReason.REVIEW_CANCELLED,
            FeedbackStopReason.EVIDENCE_NOT_PERMITTED,
            FeedbackStopReason.NO_EVIDENCE,
            FeedbackStopReason.UNCORROBORATED,
            FeedbackStopReason.STEP_LIMIT,
            FeedbackStopReason.NOT_SENT_AGAIN,
            FeedbackStopReason.RESTORE_HELD,
            FeedbackStopReason.LINEAGE_CLOSED,
            FeedbackStopReason.WRITTEN_BY_ANOTHER_ACCOUNT,
            FeedbackStopReason.PRACTICE_STOPPED);

    @Test
    void shouldPlaceEveryStopReasonOnExactlyOneSide() {
        for (var reason : FeedbackStopReason.values()) {
            assertThat(SHOWN.contains(reason) ^ HIDDEN.contains(reason))
                    .as("%s is on exactly one side", reason)
                    .isTrue();
        }
    }

    @Test
    void shouldShowThePersonOnlyTheReasonsTheyCanActOn() {
        assertThat(FeedbackStopReason.SHOWN_TO_PERSON).containsExactlyInAnyOrderElementsOf(SHOWN);
    }

    /** A new reason fails here until it is listed here or in {@link FeedbackStopReason#READ_AS_NOT_SENT_AGAIN}. */
    @Test
    void shouldMakeEveryReasonChooseWhetherItSaysWhatAPersonAnsweredOrSet() {
        String shared = """
                VOLUME_CAPPED CONVERSATION_EXPIRED DELIVERY_UNCONFIRMED ITEM_GONE ITEM_NOT_VISIBLE ITEM_CLOSED
                ITEM_MERGED ITEM_STATE_INELIGIBLE ISSUE_SNAPSHOT_CHANGED PUBLIC_SUBJECT_INELIGIBLE
                EMPTY_AFTER_SANITIZE INSTANCE_SILENCED FEEDBACK_OFF FEEDBACK_ON_REQUEST WORKSPACE_DISABLED
                WORKSPACE_DELIVERY_PAUSED STALE_ROLLOUT_REVISION OUTSIDE_CURRENT_SCOPE APPROVAL_STALE
                PRACTICE_REQUIRES_APPROVAL APPROVAL_RETIRED WORK_COPY_OFF BACKFILL_QUIET RESULT_MARKED_INCORRECT
                WORK_CHANGED PRACTICE_CHANGED WORK_AND_PRACTICE_CHANGED
                REVIEWED_VERSION_CHANGED SOURCE_BRANCH_MISSING REVIEW_CANCELLED EVIDENCE_NOT_PERMITTED
                NO_EVIDENCE UNCORROBORATED PUBLIC_HISTORY_CHANGED PUBLIC_DELIVERY_UNRESOLVED STEP_LIMIT
                NOT_COMPOSED REPEATS_DELIVERED_NOTE NOT_SENT_AGAIN DEADLINE_PASSED RESTORE_HELD LINEAGE_CLOSED
                WRITTEN_BY_ANOTHER_ACCOUNT PRACTICE_STOPPED
                """;
        assertThat(EnumSet.complementOf(EnumSet.copyOf(FeedbackStopReason.READ_AS_NOT_SENT_AGAIN)))
                .extracting(FeedbackStopReason::name)
                .containsExactlyInAnyOrder(shared.strip().split("\\s+"));
    }
}
