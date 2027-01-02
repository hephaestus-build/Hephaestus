package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** What an event says of stored work, for a test that must hold for both tools. */
public record StoredPayloads(StoredWorkReader stored) {
    public ScmEventPayload.IssueData issue(long id) {
        var issue = stored.issue(id).orElseThrow();
        var work = issue.work();
        return new ScmEventPayload.IssueData(
                id,
                work.number(),
                Objects.requireNonNull(work.title()),
                work.body(),
                Objects.requireNonNull(work.state()),
                issue.stateReason(),
                work.url(),
                repositoryRef(work),
                authorId(work),
                issue.type(),
                work.milestone(),
                work.labels(),
                work.assignees().stream().map(ProviderUser::getId).toList(),
                work.createdAt(),
                work.updatedAt(),
                work.closedAt());
    }

    public ScmEventPayload.PullRequestData change(long id) {
        var change = stored.change(id).orElseThrow();
        var work = change.work();
        return new ScmEventPayload.PullRequestData(
                id,
                work.number(),
                Objects.requireNonNull(work.title()),
                work.body(),
                Objects.requireNonNull(work.state()),
                change.draft(),
                change.merged(),
                0,
                0,
                0,
                work.url(),
                repositoryRef(work),
                authorId(work),
                work.createdAt(),
                work.updatedAt(),
                work.closedAt(),
                change.mergedAt(),
                null,
                change.head());
    }

    public ScmEventPayload.ReviewData review(StoredReview review) {
        return new ScmEventPayload.ReviewData(
                Objects.requireNonNull(review.id()),
                review.nativeId(),
                review.body(),
                review.state(),
                review.dismissed(),
                review.url(),
                Objects.requireNonNull(review.author()).getId(),
                true,
                review.changeId(),
                review.submittedAt(),
                review.updatedAt(),
                stored.change(review.changeId())
                        .orElseThrow()
                        .work()
                        .repository()
                        .id());
    }

    private static RepositoryRef repositoryRef(StoredWork work) {
        return new RepositoryRef(work.repository().id(), work.repository().path(), "main");
    }

    private static @Nullable Long authorId(StoredWork work) {
        return work.author() == null ? null : work.author().getId();
    }
}
