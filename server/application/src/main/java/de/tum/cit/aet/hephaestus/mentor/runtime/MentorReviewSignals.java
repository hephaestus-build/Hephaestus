package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorReviewCounts;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLog;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLogEvent;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLogField;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLogKey;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Snapshot the correlation fields while the owner is bound. Publish only after the write commits. */
@Component
@ConditionalOnServerRole
public class MentorReviewSignals {
    private static final MentoringLog LOG = MentoringLog.of(MentorReviewSignals.class);

    private enum Absent {
        NONE
    }

    private final MentorReviewCounts counts;
    private final MentorReviewRepository rows;

    MentorReviewSignals(MentorReviewCounts counts, MentorReviewRepository rows) {
        this.counts = counts;
        this.rows = rows;
    }

    void eventTaken(MentorReviewRepository.Pending event, MentorEvent.@Nullable Reason refused) {
        var disposition = refused == null ? MentorEvent.Disposition.OPENED : MentorEvent.Disposition.RECORDED;
        long workspace = event.getWorkspaceId();
        UUID review = event.getReviewId();
        UUID job = event.getJobId();
        TransactionCallbacks.afterCommit(() -> {
            counts.eventTaken(refused);
            LOG.info(
                    MentoringLogEvent.REVIEW_EVENT_TAKEN,
                    MentoringLogField.of(MentoringLogKey.WORKSPACE_ID, workspace),
                    MentoringLogField.of(MentoringLogKey.REVIEW_ID, review),
                    MentoringLogField.of(MentoringLogKey.JOB_ID, job),
                    MentoringLogField.of(MentoringLogKey.EVENT_DISPOSITION, disposition),
                    MentoringLogField.of(
                            MentoringLogKey.EVENT_REASON, refused == null ? Absent.NONE : shownToStaff(refused)));
        });
    }

    void requestEnded(
            long account,
            UUID request,
            MentorRequest.State state,
            MentorRequest.@Nullable EndReason reason,
            @Nullable ReviewDecision decision) {
        var work = outcome(decision == null ? null : decision.work());
        var fields = new ArrayList<MentoringLogField>();
        fields.add(MentoringLogField.of(MentoringLogKey.REQUEST_STATE, state));
        fields.add(MentoringLogField.of(
                MentoringLogKey.REQUEST_END_REASON, reason == null ? Absent.NONE : shownToStaff(reason)));
        fields.add(MentoringLogField.of(MentoringLogKey.REQUEST_WORK, work));
        fields.add(MentoringLogField.of(
                MentoringLogKey.REQUEST_ADVICE, outcome(decision == null ? null : decision.advice())));
        fields.add(MentoringLogField.of(
                MentoringLogKey.REQUEST_CONTACT, outcome(decision == null ? null : decision.contact())));
        rows.sealedOf(account, request).ifPresent(source -> {
            fields.add(MentoringLogField.of(MentoringLogKey.WORKSPACE_ID, source.getWorkspaceId()));
            fields.add(MentoringLogField.of(MentoringLogKey.REVIEW_ID, source.getReviewId()));
            fields.add(MentoringLogField.of(MentoringLogKey.JOB_ID, source.getJobId()));
        });
        TransactionCallbacks.afterCommit(() -> {
            counts.requestEnded(state, reason, work);
            LOG.info(MentoringLogEvent.REVIEW_REQUEST_ENDED, fields.toArray(MentoringLogField[]::new));
        });
    }

    /** The record names the review, and a person's AI choice is private: it reads as an owner whom no write admits. */
    private static MentorEvent.Reason shownToStaff(MentorEvent.Reason reason) {
        return reason == MentorEvent.Reason.AUTHOR_NOT_CONSENTING ? MentorEvent.Reason.OWNER_REFUSED : reason;
    }

    /** The same for the end of a request: it reads as a changed authorization. */
    private static MentorRequest.EndReason shownToStaff(MentorRequest.EndReason reason) {
        return reason == MentorRequest.EndReason.CONSENT_CHANGED
                ? MentorRequest.EndReason.AUTHORIZATION_CHANGED
                : reason;
    }

    private static ReviewOutcome outcome(@Nullable ReviewOutcome outcome) {
        return outcome == null ? ReviewOutcome.NOT_RUN : outcome;
    }
}
