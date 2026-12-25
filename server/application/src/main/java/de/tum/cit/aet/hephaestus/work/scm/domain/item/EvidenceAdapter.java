package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class EvidenceAdapter implements Evidence {
    private final ScmItemAccess items;
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;
    private final PullRequestReviewRepository reviews;
    private final RepositoryRepository repositories;
    private final IdentityProviderLookup providers;

    /** Work in a source-control repository that the workspace monitors now. */
    private record Monitored(Issue work, Repository repository, IntegrationKind provider, String serverUrl) {
        String number() {
            return ScmItemAccess.nativeNumber(
                    provider, work instanceof PullRequest ? "pull request" : "issue", work.getNumber());
        }

        /** GitHub numbers issues and pull requests together, so the path tells them apart. */
        String subject() {
            boolean issueByPath = provider == IntegrationKind.GITHUB && !(work instanceof PullRequest);
            return repository.getNameWithOwner() + (issueByPath ? "/issues/" + work.getNumber() : number());
        }

        String target() {
            return provider.path() + ":" + repository.getNativeId() + number();
        }
    }

    @Override
    public Optional<Place> place(ItemRef item, ItemVersion version) {
        try {
            return monitored(items.require(item))
                    .map(found -> new Place(
                            found.provider(),
                            found.serverUrl(),
                            found.subject(),
                            found.work().getNativeId(),
                            version.baseVersion(),
                            ScmVersion.parse(version)
                                    .map(ScmVersion.Parsed::head)
                                    .orElse(null)));
        } catch (ItemCaptureException unavailable) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Work> work(long workspaceId, long itemId) {
        try {
            return items.find(workspaceId, itemId)
                    .flatMap(item -> monitored(item).map(found -> {
                        var author = found.work().getAuthor();
                        return new Work(
                                found.target(),
                                found.serverUrl(),
                                found.repository().getNameWithOwner(),
                                item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)
                                        ? Objects.requireNonNull(item.parentId())
                                        : item.itemId(),
                                author == null ? null : author.getId(),
                                found.work().getCreatedAt());
                    }));
        } catch (ItemCaptureException unavailable) {
            return Optional.empty();
        }
    }

    private Optional<Monitored> monitored(ItemRef item) {
        var work = stored(item).filter(found -> found.getDeletedAt() == null).orElse(null);
        var repository = work == null ? null : work.getRepository();
        if (work == null || repository == null || !repositories.isMonitored(item.workspaceId(), repository.getId()))
            return Optional.empty();
        return providers.findById(repository.getProviderId()).flatMap(instance -> {
            var provider = IntegrationKind.of(instance.type());
            return provider != null && provider.family() == IntegrationFamily.SCM
                    ? Optional.of(new Monitored(work, repository, provider, instance.serverUrl()))
                    : Optional.empty();
        });
    }

    private Optional<? extends Issue> stored(ItemRef item) {
        Long sourceId = item.sourceId();
        if (sourceId == null) return Optional.empty();
        if (item.kind().equals(ScmItemEvents.ISSUE))
            return issues.findByIdWithAuthorAndRepository(sourceId).filter(work -> !(work instanceof PullRequest));
        if (item.kind().equals(ScmItemEvents.PULL_REQUEST))
            return pullRequests.findByIdWithAuthorAndRepository(sourceId);
        if (item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)) {
            var parent = items.parent(item, ScmItemEvents.PULL_REQUEST);
            return reviews.findById(sourceId)
                    .map(PullRequestReview::getPullRequest)
                    .filter(work -> Objects.equals(parent.sourceId(), work.getId()));
        }
        return Optional.empty();
    }
}
