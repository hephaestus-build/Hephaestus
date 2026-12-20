package de.tum.cit.aet.hephaestus.integration.scm.feedback;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.WorkDeliveryTarget;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.WorkRestoreTarget;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmFeedbackTargetResolver implements WorkRestoreTarget, WorkDeliveryTarget {
    private final ScmItemAccess items;
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;
    private final PullRequestReviewRepository reviews;
    private final RepositoryRepository repositories;
    private final ConnectionService connections;

    @Transactional(readOnly = true)
    public String serverUrl(FeedbackTarget target, IntegrationKind provider) {
        resolveSubject(target, provider);
        var connection = connections
                .findActive(target.item().workspaceId(), provider)
                .orElseThrow(() -> new FeedbackNotSentException("SCM connection is unavailable"));
        return PersonSourceNamespace.from(
                        provider.name(), SourceProviderNamespaces.configuredUrl(connection.getConfig()))
                .orElseThrow(() -> new FeedbackNotSentException("SCM origin is unavailable"))
                .serverUrl();
    }

    @Transactional(readOnly = true)
    public String subject(FeedbackTarget target, IntegrationKind provider) {
        return resolveSubject(target, provider);
    }

    /** The provider's own ID of the work at {@link #subject}, so that a writer can prove the number still names it. */
    @Transactional(readOnly = true)
    public long nativeId(FeedbackTarget target, IntegrationKind provider) {
        return resolveWork(target, provider).getNativeId();
    }

    private String resolveSubject(FeedbackTarget target, IntegrationKind provider) {
        var work = resolveWork(target, provider);
        String path = Objects.requireNonNull(work.getRepository()).getNameWithOwner();
        if (provider == IntegrationKind.GITHUB)
            return path + (work instanceof PullRequest ? "#" : "/issues/") + work.getNumber();
        return path + (work instanceof PullRequest ? "!" : "#") + work.getNumber();
    }

    private Issue resolveWork(FeedbackTarget target, IntegrationKind provider) {
        var item = target.item();
        try {
            items.require(item);
        } catch (ItemCaptureException e) {
            throw new FeedbackNotSentException("Feedback item is unavailable", e);
        }
        if (target.integration().kind() != provider
                || target.integration().workspaceId() != target.item().workspaceId())
            throw new FeedbackNotSentException("Feedback integration does not match the workspace");
        var work = work(target.item());
        var repository = monitored(work, target.item().workspaceId());
        if (provider(repository) != provider)
            throw new FeedbackNotSentException("Workspace cannot access feedback target");
        var connection = connections
                .findActive(item.workspaceId(), provider)
                .orElseThrow(() -> new FeedbackNotSentException("SCM connection is unavailable"));
        if ((target.integration().connectionId() != null
                        && !target.integration().connectionId().equals(connection.getId()))
                || (target.integration().instanceKey() != null
                        && !target.integration().instanceKey().equals(connection.getInstanceKey())))
            throw new FeedbackNotSentException("SCM connection changed");
        var namespace = PersonSourceNamespace.from(
                provider.name(), SourceProviderNamespaces.configuredUrl(connection.getConfig()));
        if (namespace.isEmpty()
                || !ScmOrigin.of(namespace.get().serverUrl())
                        .equals(ScmOrigin.of(repository.getProvider().getServerUrl())))
            throw new FeedbackNotSentException("Feedback target belongs to another provider instance");
        return work;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Target> restoreTarget(long workspaceId, long itemId) {
        return target(workspaceId, itemId);
    }

    /** The delivery identity of the work is its restore target. */
    @Override
    @Transactional(readOnly = true)
    public Optional<String> find(long workspaceId, long itemId) {
        return target(workspaceId, itemId).map(Target::providerTarget);
    }

    private Optional<Target> target(long workspaceId, long itemId) {
        try {
            var item = items.find(workspaceId, itemId).orElse(null);
            if (item == null) return Optional.empty();
            var work = work(item);
            var repository = monitored(work, workspaceId);
            String prefix = switch (provider(repository)) {
                case GITHUB -> "github:";
                case GITLAB -> "gitlab:";
                default -> throw new FeedbackNotSentException("The provider has no work copies");
            };
            String separator = prefix.equals("gitlab:") && work instanceof PullRequest ? "!" : "#";
            var author = work.getAuthor();
            long workItemId = item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)
                    ? Objects.requireNonNull(item.parentId())
                    : item.itemId();
            return Optional.of(new Target(
                    prefix + repository.getNativeId() + separator + work.getNumber(),
                    workItemId,
                    author == null ? null : author.getId(),
                    work.getCreatedAt()));
        } catch (FeedbackNotSentException | ItemCaptureException unavailable) {
            return Optional.empty();
        }
    }

    private Issue work(ItemRef item) {
        Long sourceId = item.sourceId();
        if (sourceId == null) throw new FeedbackNotSentException("SCM work has no source id");
        Issue work;
        if (item.kind().equals(ScmItemEvents.ISSUE))
            work = issues.findByIdWithAuthorAndRepository(sourceId)
                    .orElseThrow(() -> new FeedbackNotSentException("Issue is unavailable"));
        else if (item.kind().equals(ScmItemEvents.PULL_REQUEST))
            work = pullRequests
                    .findByIdWithAuthorAndRepository(sourceId)
                    .orElseThrow(() -> new FeedbackNotSentException("Pull request is unavailable"));
        else if (item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)) {
            var review =
                    reviews.findById(sourceId).orElseThrow(() -> new FeedbackNotSentException("Review is unavailable"));
            work = Objects.requireNonNull(review.getPullRequest(), "Review has no pull request");
            var parent = items.parent(item, ScmItemEvents.PULL_REQUEST);
            if (!Objects.equals(parent.sourceId(), work.getId()))
                throw new FeedbackNotSentException("Review parent does not match the item");
        } else throw new FeedbackNotSentException("Item does not support SCM feedback");
        if (item.kind().equals(ScmItemEvents.ISSUE) && work instanceof PullRequest)
            throw new FeedbackNotSentException("Pull request cannot answer as an issue");
        return work;
    }

    private Repository monitored(Issue work, long workspaceId) {
        var repository = work.getRepository();
        if (repository == null
                || work.getDeletedAt() != null
                || !repositories.isMonitored(workspaceId, repository.getId()))
            throw new FeedbackNotSentException("Workspace cannot access feedback target");
        return repository;
    }

    private static IntegrationKind provider(Repository repository) {
        return repository.getProvider().kind();
    }
}
