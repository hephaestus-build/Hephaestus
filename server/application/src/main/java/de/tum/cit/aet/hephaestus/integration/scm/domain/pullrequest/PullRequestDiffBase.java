package de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest;

import de.tum.cit.aet.hephaestus.integration.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.integration.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.integration.scm.events.ScmEventPayload;
import java.time.Instant;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class PullRequestDiffBase {
    private final PullRequestRepository pulls;
    private final ApplicationEventPublisher publisher;

    /** The head and base paired by the source, with the latest version its timestamp could describe. */
    public record ObservedDiffBase(
            long nativeId, Issue.State state, Instant versionThrough, String head, String base, String targetBranch) {}

    /** Records a missing base while the source read still describes the stored pull request. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean fillMissing(long repositoryId, int number, ObservedDiffBase read, ProcessingContext context) {
        var pull =
                pulls.findForUpdateByRepositoryIdAndNumber(repositoryId, number).orElse(null);
        if (pull == null
                || pull.getDeletedAt() != null
                || pull.getBaseRefOid() != null
                || pull.getNativeId() != read.nativeId()
                || pull.getState() != read.state()
                || !read.head().equals(pull.getHeadRefOid())
                || !read.targetBranch().equals(pull.getBaseRefName())) return false;
        Instant storedAt = pull.getUpdatedAt();
        if (storedAt != null && read.versionThrough().isBefore(storedAt)) return false;
        Instant lastWrite = pull.getLastSyncAt();
        if (lastWrite != null && context.observedAt().isBefore(lastWrite)) return false;

        pull.setBaseRefOid(read.base());
        publisher.publishEvent(new ScmDomainEvent.PullRequestUpdated(
                ScmEventPayload.PullRequestData.from(pulls.save(pull)),
                Set.of("baseRefOid"),
                EventContext.from(context)));
        return true;
    }
}
