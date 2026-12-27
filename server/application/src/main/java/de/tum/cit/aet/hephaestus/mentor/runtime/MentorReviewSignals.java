package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorReviewCounts;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLog;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLogEvent;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLogField;
import de.tum.cit.aet.hephaestus.mentor.relationship.MentoringLogKey;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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

    MentorReviewSignals(MentorReviewCounts counts) {
        this.counts = counts;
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
                    MentoringLogField.of(MentoringLogKey.EVENT_REASON, refused == null ? Absent.NONE : refused));
        });
    }
}
