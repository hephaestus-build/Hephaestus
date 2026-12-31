package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.actions.spi.ActionTargets;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class EvidenceAdapter implements Evidence, ActionTargets {
    /** The number that a tool gives a pull request in its repository, after the tool's own id of the repository. */
    private static final Pattern ACTION_ITEM = Pattern.compile("([1-9][0-9]{0,17})#([1-9][0-9]{0,8})");

    private final ScmItemAccess items;
    private final IssueRepository issues;
    private final PullRequestRepository pullRequests;
    private final PullRequestReviewRepository reviews;
    private final RepositoryRepository repositories;
    private final IdentityProviderLookup providers;
    private final IntegrationManifestRegistry manifests;

    /** Work in a source-control repository that the workspace monitors now. */
    private record Monitored(ItemRef item, Issue work, Repository repository, ScmManifest manifest, String serverUrl) {
        String subject() {
            return manifest.subject(repository.getNameWithOwner(), item.kind(), work.getNumber());
        }

        String target() {
            return manifest.kind().path() + ":" + repository.getNativeId()
                    + manifest.nativeNumber(item.kind(), work.getNumber());
        }
    }

    @Override
    public @Nullable String reviewedHead(String kind, String version, @Nullable String baseVersion) {
        if (baseVersion == null || !version.startsWith(kind + ":")) return null;
        try {
            return ScmVersion.parse(new ItemVersion(version, baseVersion))
                    .map(ScmVersion.Parsed::head)
                    .orElse(null);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    @Override
    public Optional<Evidence.Place> place(long workspaceId, long itemId, String version, @Nullable String baseVersion) {
        return monitored(workspaceId, itemId)
                .map(found -> new Evidence.Place(
                        Objects.requireNonNull(found.item().connectionId()),
                        found.manifest().kind().name(),
                        found.serverUrl(),
                        found.subject(),
                        found.work().getNativeId(),
                        baseVersion,
                        ScmVersion.parse(new ItemVersion(version, baseVersion))
                                .map(ScmVersion.Parsed::head)
                                .orElse(null)));
    }

    @Override
    public Optional<Work> work(long workspaceId, long itemId) {
        return monitored(workspaceId, itemId).map(found -> {
            var item = found.item();
            var author = found.work().getAuthor();
            return new Work(
                    Objects.requireNonNull(item.connectionId()),
                    found.target(),
                    found.serverUrl(),
                    found.repository().getNameWithOwner(),
                    item.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)
                            ? Objects.requireNonNull(item.parentId())
                            : item.itemId(),
                    author == null ? null : author.getId(),
                    found.work().getCreatedAt());
        });
    }

    @Override
    public Optional<ActionTargets.Address> address(long workspaceId, long itemId) {
        return monitored(workspaceId, itemId)
                .filter(found -> found.work() instanceof PullRequest)
                .map(found -> new ActionTargets.Address(
                        found.manifest().kind(),
                        Objects.requireNonNull(found.item().connectionId()),
                        ScmItemEvents.PULL_REQUEST.value(),
                        found.repository().getNativeId() + "#" + found.work().getNumber()));
    }

    @Override
    public Optional<ActionTargets.Located> locate(long workspaceId, long connectionId, String kind, String item) {
        var key = ACTION_ITEM.matcher(item);
        if (!kind.equals(ScmItemEvents.PULL_REQUEST.value()) || !key.matches()) return Optional.empty();
        return repositories
                .findMonitoredOnConnection(workspaceId, connectionId, Long.parseLong(key.group(1)))
                .flatMap(repository ->
                        pullRequests.findByRepositoryIdAndNumber(repository, Integer.parseInt(key.group(2))))
                .flatMap(work ->
                        items.findOnConnection(workspaceId, connectionId, ScmItemEvents.PULL_REQUEST, work.getId()))
                .flatMap(this::monitored)
                .map(found -> new ActionTargets.Located(
                        found.item().itemId(),
                        found.serverUrl(),
                        found.subject(),
                        found.work().getNativeId()));
    }

    private Optional<Monitored> monitored(long workspaceId, long itemId) {
        return items.find(workspaceId, itemId).flatMap(this::monitored);
    }

    private Optional<Monitored> monitored(ItemRef item) {
        var work = stored(item).filter(found -> found.getDeletedAt() == null).orElse(null);
        var repository = work == null ? null : work.getRepository();
        Long connection = item.connectionId();
        if (work == null
                || repository == null
                || connection == null
                || !repositories.isMonitoredOnConnection(item.workspaceId(), connection, repository.getId()))
            return Optional.empty();
        return providers.findById(repository.getProviderId()).flatMap(instance -> {
            var provider = IntegrationKind.of(instance.type());
            if (provider == null || !provider.name().equals(item.sourceTool())) return Optional.empty();
            return ScmManifest.find(manifests, provider)
                    .map(manifest -> new Monitored(item, work, repository, manifest, instance.serverUrl()));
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
            var parent = items.findParent(item, ScmItemEvents.PULL_REQUEST).orElse(null);
            if (parent == null) return Optional.empty();
            return reviews.findById(sourceId)
                    .map(PullRequestReview::getPullRequest)
                    .filter(work -> Objects.equals(parent.sourceId(), work.getId()));
        }
        return Optional.empty();
    }
}
