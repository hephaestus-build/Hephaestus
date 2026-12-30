package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.spi.ActingItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorCommands;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitorQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeReviewCoverageService {
    static final int ESTIMATE_WINDOW_DAYS = 30;
    private final ReviewSettingsRepository settings;
    private final ReviewRepositorySelection targets;
    private final RepositoryMonitorQuery monitorQuery;
    private final RepositoryMonitorCommands monitorCommands;
    private final WorkItems items;
    private final MonitoredRepositoryQuery monitored;
    private final MembershipReviewSelection selections;
    private final ProductItemQuery productItems;
    private final ActingItems acting;

    private Map<Long, Long> indexedByMonitor(long workspaceId) {
        return monitored.repositories(workspaceId).values().stream()
                .collect(Collectors.toMap(ref -> ref.monitorId(), ref -> ref.repositoryItemId()));
    }

    /** A choice for a repository counts for the connection that reviews there, whichever import an admin selected. */
    private Map<Long, Long> reviewedByMonitor(long workspaceId) {
        var replaced = acting.replacedRepositories(workspaceId);
        return monitored.repositories(workspaceId).values().stream()
                .collect(Collectors.toMap(
                        ref -> ref.monitorId(),
                        ref -> replaced.getOrDefault(ref.repositoryItemId(), ref.repositoryItemId())));
    }

    public Map<String, List<String>> generatedPaths(ReviewWorkspace workspace) {
        var indexed = indexedByMonitor(workspace.id());
        return monitorQuery.repositorySettings(workspace.id()).stream()
                .filter(m -> indexed.containsKey(m.id()) && !m.generatedPaths().isEmpty())
                .collect(Collectors.toUnmodifiableMap(
                        m -> Long.toString(Objects.requireNonNull(indexed.get(m.id()))),
                        m -> List.copyOf(m.generatedPaths())));
    }

    @Transactional
    public void patchGeneratedPaths(ReviewWorkspace workspace, Map<String, List<String>> requested) {
        var indexed = monitored.repositories(workspace.id());
        var monitors = monitorQuery.repositorySettings(workspace.id()).stream()
                .collect(Collectors.toMap(RepositoryMonitorQuery.RepositorySettings::id, Function.identity()));
        var validated = new HashMap<Long, List<String>>();
        requested.forEach((key, patterns) -> {
            long itemId = positiveId(key);
            var repository = indexed.get(itemId);
            if (repository == null || !monitors.containsKey(repository.monitorId()))
                throw new InvalidReviewScopeException("Select a repository this workspace monitors.");
            validated.put(repository.monitorId(), GeneratedPaths.normalize(patterns));
        });
        monitorCommands.patchGeneratedPaths(workspace.id(), validated);
    }

    public static long positiveId(String value) {
        if (!value.matches("[1-9][0-9]*"))
            throw new InvalidReviewScopeException("Use a positive account or repository item id.");
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw new InvalidReviewScopeException("Use a positive account or repository item id.", invalid);
        }
    }

    public Set<Long> eligibleAccountIds(long workspaceId) {
        return selections.eligibleAccountIds(workspaceId);
    }

    public WorkspaceReviewScope scope(ReviewWorkspace workspace) {
        var repositories = targets.indexedTargets(workspace.id(), reviewedByMonitor(workspace.id()));
        List<Long> selected = selections.selectedAccountIds(workspace.id());
        var s = settings.modes(workspace.id()).orElseThrow();
        return new WorkspaceReviewScope(s.repositories(), s.people(), repositories, selected);
    }

    public WorkspaceReviewScopeDTO wireScope(ReviewWorkspace workspace) {
        return toWire(scope(workspace));
    }

    static WorkspaceReviewScopeDTO toWire(WorkspaceReviewScope internal) {
        return new WorkspaceReviewScopeDTO(
                internal.repositoryMode(),
                internal.personMode(),
                internal.repositories().stream()
                        .map(t -> new ReviewScopeRepositoryDTO(Long.toString(t.repositoryItemId()), t.baseBranches()))
                        .toList(),
                internal.accountIds().stream().map(Object::toString).toList());
    }

    public WorkspaceReviewScope fromWire(long workspaceId, WorkspaceReviewScopeDTO dto) {
        var indexed = monitored.repositories(workspaceId);
        var replaced = acting.replacedRepositories(workspaceId);
        var selected = new LinkedHashMap<Long, List<String>>();
        var repositories = new ArrayList<ReviewRepositoryTarget>();
        for (var target : dto.selectedRepositories()) {
            long itemId = positiveId(target.repositoryItemId());
            if (!indexed.containsKey(itemId))
                throw new InvalidReviewScopeException("Select a repository this workspace monitors.");
            var reviewed = replaced.get(itemId);
            // The scope itself refuses a repository that is selected twice.
            if (reviewed == null) repositories.add(new ReviewRepositoryTarget(itemId, target.baseBranches()));
            else selected.merge(reviewed, target.baseBranches(), ReviewRepositorySelection::both);
        }
        selected.forEach((itemId, branches) -> {
            var own = repositories.stream()
                    .filter(target -> target.repositoryItemId() == itemId)
                    .findFirst();
            own.ifPresent(repositories::remove);
            repositories.add(new ReviewRepositoryTarget(
                    itemId,
                    own.map(target -> ReviewRepositorySelection.both(target.baseBranches(), branches))
                            .orElse(branches)));
        });
        return new WorkspaceReviewScope(
                dto.repositories(),
                dto.people(),
                repositories,
                dto.accountIds().stream()
                        .map(PracticeReviewCoverageService::positiveId)
                        .toList());
    }

    public boolean admitsRepositoryItem(ReviewWorkspace workspace, long itemId) {
        var repository = monitored.repositories(workspace.id()).get(itemId);
        return repository != null
                && !acting.replacedRepositories(workspace.id()).containsKey(itemId)
                && scope(workspace).admitsRepository(itemId, null, false);
    }

    public PracticeReviewScopeSummaryDTO summary(ReviewWorkspace workspace, int volume) {
        return summary(workspace, scope(workspace), volume);
    }

    private PracticeReviewScopeSummaryDTO summary(ReviewWorkspace workspace, WorkspaceReviewScope scope, int volume) {
        int monitored = monitorQuery.repositorySettings(workspace.id()).size();
        // Every person the scope can hold, as the members list marks them. Their own settings are private.
        var selectable = selections.selectableAccountIds(workspace.id());
        return new PracticeReviewScopeSummaryDTO(
                scope.repositoryMode() == ReviewScopeMode.ALL
                        ? monitored
                        : scope.repositories().size(),
                monitored,
                // The people Members marks as in scope: a selected person whom the scope can no longer hold is not
                // counted.
                (int) selectable.stream().filter(scope::admitsPerson).count(),
                selectable.size(),
                volume,
                ESTIMATE_WINDOW_DAYS);
    }

    public PracticeReviewScopePreviewDTO preview(ReviewWorkspace workspace, WorkspaceReviewScope proposed, int volume) {
        validate(workspace.id(), proposed);
        var before = scope(workspace);
        boolean widens = selections.selectableAccountIds(workspace.id()).stream()
                .anyMatch(id -> proposed.admitsPerson(id) && !before.admitsPerson(id));
        for (var repository : monitored.repositories(workspace.id()).values()) {
            var old = before.repositories().stream()
                    .filter(t -> t.repositoryItemId() == repository.repositoryItemId())
                    .findFirst()
                    .orElse(null);
            var next = proposed.repositories().stream()
                    .filter(t -> t.repositoryItemId() == repository.repositoryItemId())
                    .findFirst()
                    .orElse(null);
            boolean oldAll = before.repositoryMode() == ReviewScopeMode.ALL
                    || (old != null && old.baseBranches().isEmpty());
            boolean nextAll = proposed.repositoryMode() == ReviewScopeMode.ALL
                    || (next != null && next.baseBranches().isEmpty());
            if ((nextAll && !oldAll)
                    || (next != null
                            && !oldAll
                            && (old == null || !old.baseBranches().containsAll(next.baseBranches())))) widens = true;
        }
        return new PracticeReviewScopePreviewDTO(
                summary(workspace, before, volume), summary(workspace, proposed, volume), widens);
    }

    private void validate(long workspaceId, WorkspaceReviewScope requested) {
        var indexed = monitored.repositories(workspaceId);
        if (requested.repositories().stream().anyMatch(t -> !indexed.containsKey(t.repositoryItemId())))
            throw new InvalidReviewScopeException("Select only repositories this workspace monitors.");
        if (!selections.selectableAccountIds(workspaceId).containsAll(requested.accountIds()))
            throw new InvalidReviewScopeException("Select only eligible workspace members.");
    }

    /** The eligible members and the review scope that every practice of one admission is checked against, read once. */
    public Admission admission(ReviewWorkspace workspace) {
        return new Admission(eligibleAccountIds(workspace.id()), scope(workspace));
    }

    /**
     * Whether the review scope covers the repository and the base branch of work that is already under review, as both
     * are now. Work without a base branch, such as an issue or a repository under a scan, needs only its repository.
     * Work that cannot be read stays covered: that is no scope decision, and the capture and the feedback gate name the
     * reason.
     */
    public boolean admitsWork(long workspaceId, WorkspaceReviewScope scope, long itemId) {
        if (scope.repositoryMode() == ReviewScopeMode.ALL) return true;
        Long repository = items.repositoryItemId(workspaceId, itemId);
        if (repository == null || scope.admitsRepository(repository, null, true)) return true;
        if (!scope.admitsRepository(repository, null, false)) return false;
        var work = productItems.find(workspaceId, itemId).orElse(null);
        // A pin of a repository or a file fetches its mirror, which no transaction may do.
        if (work == null || !ReviewPlanner.hasBaseBranch(work.kind())) return true;
        try {
            String branch = productItems.pin(work, null).state().get("baseBranch");
            return branch == null || scope.admitsRepository(repository, branch, true);
        } catch (ItemCaptureException unreadable) {
            return true;
        }
    }

    public record Admission(Set<Long> eligible, WorkspaceReviewScope scope) {
        public boolean admits(
                @Nullable Long repository,
                @Nullable String branch,
                @Nullable Long developerId,
                boolean branchRestrictionsApply) {
            return (developerId == null || (eligible.contains(developerId) && scope.admitsPerson(developerId)))
                    && (repository == null || scope.admitsRepository(repository, branch, branchRestrictionsApply));
        }
    }

    public @Nullable Long repositoryItemId(long workspaceId, long itemId) {
        return items.repositoryItemId(workspaceId, itemId);
    }

    @Transactional
    public void replace(ReviewWorkspace workspace, WorkspaceReviewScope requested) {
        validate(workspace.id(), requested);
        var indexed = monitored.repositories(workspace.id());
        var desired = new HashMap<Long, List<String>>();
        if (requested.repositoryMode() == ReviewScopeMode.SELECTED)
            requested
                    .repositories()
                    .forEach(t -> desired.put(
                            Objects.requireNonNull(indexed.get(t.repositoryItemId()))
                                    .monitorId(),
                            t.baseBranches()));
        targets.replace(workspace.id(), desired);
        selections.replaceSelection(
                workspace.id(),
                requested.personMode() == ReviewScopeMode.SELECTED ? requested.accountIds() : List.of());
    }
}
