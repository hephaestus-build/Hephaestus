package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.practice.dto.FeedbackModeAssignmentDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeGroupDTO;
import de.tum.cit.aet.hephaestus.learning.practice.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.learning.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.learning.version.PracticePublications;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.StoredWorkflows;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeVersionDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeVersionStatusDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@ConditionalOnServerRole
public class CatalogOriginPresenter {
    private final PracticeDeletionTags tags;
    private final PracticeVersionService versions;
    private final WorkspaceReviewDefaultsProvider defaults;
    private final PracticeVersionRepository versionRepository;
    private final AccountReferenceService accountReferences;
    private final StoredWorkflows workflows;
    private final PracticeVersionStatuses statuses;
    private final PracticePublications publications;

    public PracticeVersionDTO viewCurrent(Practice practice) {
        return Objects.requireNonNull(
                currentViews(practice.getWorkspaceId(), List.of(practice)).get(practice.getId()));
    }

    /** Where the version stands that the practice uses now. */
    public PracticeVersionStatusDTO statusInUse(WorkspaceContext ctx, Practice practice) {
        long id = Objects.requireNonNull(practice.getCurrentVersion().getId());
        var version = versionRepository.findByIdAndWorkspaceId(id, ctx.id()).orElseThrow();
        return Objects.requireNonNull(statuses.of(ctx.id(), List.of(version)).get(id));
    }

    public List<PracticeVersionDTO> history(Practice practice) {
        long workspaceId = practice.getWorkspaceId();
        var rows = publications.history(workspaceId, practice.getId());
        var uses = versionRepository.findUses(workspaceId, practice.getId());
        // A version that was never in use waits for its first use, so it comes last. If it was saved as the current
        // one, it
        // belongs to the time when the practice was a draft, so it comes first.
        var inOrder = rows.stream()
                .sorted(Comparator.comparingInt((PracticeVersion version) ->
                                waits(version, uses) ? uses.size() : uses.lastIndexOf(version.getId()))
                        .thenComparingInt(PracticeVersion::getNumber))
                .toList();
        var creators = creators(workspaceId, rows);
        var packages = workflows.comparison(workspaceId, rows);
        List<PracticeVersionDTO> history = new ArrayList<>();
        for (PracticeVersion version : inOrder) {
            var previous = previous(version, rows, uses);
            var comparison = previous == null
                    ? null
                    : new PracticeVersionRepository.PreviousDefinition(
                            Objects.requireNonNull(version.getId()),
                            previous.getDefinition(),
                            previous.getMeaningKey());
            history.add(versions.view(
                    version,
                    comparison,
                    createdBy(version, creators),
                    packages.between(previous == null ? null : previous.getWorkflow(), version.getWorkflow())));
        }
        var known = statuses.of(workspaceId, rows);
        return history.reversed().stream()
                .map(version -> version.withStatus(Objects.requireNonNull(known.get(Long.parseLong(version.id())))))
                .toList();
    }

    /** Published beside the version in use, and never in use itself. */
    private static boolean waits(PracticeVersion version, List<Long> uses) {
        return version.isProposed() && !uses.contains(version.getId());
    }

    /**
     * As {@link PracticeVersionRepository#previousDefinitions}, for every version of one practice. A version that waits is
     * compared with the one in use.
     */
    private static @Nullable PracticeVersion previous(
            PracticeVersion version, List<PracticeVersion> rows, List<Long> uses) {
        int use = waits(version, uses) ? uses.size() : uses.lastIndexOf(version.getId());
        if (use > 0) {
            var before = uses.get(use - 1);
            return rows.stream()
                    .filter(row -> before.equals(row.getId()))
                    .findFirst()
                    .orElse(null);
        }
        return rows.stream()
                .filter(row -> !row.isProposed() && row.getNumber() < version.getNumber())
                .max(Comparator.comparingInt(PracticeVersion::getNumber))
                .orElse(null);
    }

    private Map<Long, AccountRefDTO> creators(long workspaceId, List<PracticeVersion> rows) {
        return accountReferences.references(
                workspaceId,
                rows.stream()
                        .map(PracticeVersion::getCreatedByAccountId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList());
    }

    private static @Nullable AccountRefDTO createdBy(PracticeVersion version, Map<Long, AccountRefDTO> creators) {
        var id = version.getCreatedByAccountId();
        return id == null ? null : creators.get(id);
    }

    private Map<Long, PracticeVersionDTO> currentViews(long workspaceId, List<Practice> practices) {
        if (practices.isEmpty()) return Map.of();
        var current = views(
                workspaceId, practices.stream().map(Practice::getCurrentVersion).toList());
        return practices.stream()
                .collect(Collectors.toMap(
                        practice -> Objects.requireNonNull(practice.getId()),
                        practice -> Objects.requireNonNull(
                                current.get(practice.getCurrentVersion().getId()))));
    }

    /** Each version as the page of one practice shows it, by its ID, with where it stands. */
    public Map<Long, PracticeVersionDTO> withStatus(long workspaceId, List<PracticeVersion> rows) {
        if (rows.isEmpty()) return Map.of();
        var views = views(workspaceId, rows);
        var known = statuses.of(workspaceId, rows);
        return views.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        view -> view.getValue().withStatus(Objects.requireNonNull(known.get(view.getKey())))));
    }

    private Map<Long, PracticeVersionDTO> views(long workspaceId, List<PracticeVersion> rows) {
        var previous = versionRepository
                .previousDefinitions(
                        workspaceId,
                        rows.stream()
                                .map(version -> Objects.requireNonNull(version.getId()))
                                .toList())
                .stream()
                .collect(Collectors.toMap(PracticeVersionRepository.PreviousDefinition::currentVersionId, row -> row));
        var creators = creators(workspaceId, rows);
        return rows.stream()
                .collect(Collectors.toMap(
                        version -> Objects.requireNonNull(version.getId()),
                        version -> versions.view(
                                version, previous.get(version.getId()), createdBy(version, creators), null),
                        (one, same) -> one));
    }

    public PracticeDTO present(Long workspaceId, Practice practice) {
        return presentPractices(workspaceId, List.of(practice)).getFirst();
    }

    private PracticeDTO present(
            Practice practice,
            @Nullable FeedbackMode mode,
            boolean workspaceWorkCopy,
            PracticeVersionDTO current,
            String etag) {
        var effective = FeedbackModeResolver.resolvePractice(practice, mode);
        return new PracticeDTO(
                EntityTagPrecondition.format(etag),
                practice.getId().toString(),
                practice.getSlug(),
                practice.getKind().value(),
                current,
                practice.getGroup() == null ? null : practice.getGroup().getSlug(),
                practice.getPosition(),
                practice.getState(),
                new FeedbackModeAssignmentDTO(
                        practice.getFeedbackMode(),
                        effective.mode(),
                        effective.source(),
                        practice.isWorkCopyEnabled(),
                        FeedbackModeResolver.workCopyOn(practice, mode, workspaceWorkCopy)),
                practice.getCreatedAt(),
                practice.getUpdatedAt());
    }

    public PracticeGroupDTO present(Long workspaceId, PracticeGroup group) {
        return presentGroups(workspaceId, List.of(group)).getFirst();
    }

    private PracticeGroupDTO present(
            PracticeGroup group, @Nullable FeedbackMode mode, boolean workspaceWorkCopy, String etag) {
        var effective = FeedbackModeResolver.resolveGroup(group, mode);
        return new PracticeGroupDTO(
                EntityTagPrecondition.format(etag),
                group.getId().toString(),
                group.getSlug(),
                group.getName(),
                group.getDescription(),
                group.getIcon(),
                group.getColor(),
                group.getPosition(),
                group.isShownToPeople(),
                new FeedbackModeAssignmentDTO(
                        group.getFeedbackMode(),
                        effective.mode(),
                        effective.source(),
                        group.isWorkCopyEnabled(),
                        FeedbackModeResolver.workCopyOnFollowing(group, mode, workspaceWorkCopy)),
                group.getCreatedAt(),
                group.getUpdatedAt());
    }

    public List<PracticeDTO> presentPractices(Long workspaceId, List<Practice> practices) {
        var mode = defaults.rawDefaultFeedbackMode(workspaceId);
        boolean workspaceWorkCopy = defaults.forWorkspace(workspaceId).workCopyEnabled();
        var current = currentViews(workspaceId, practices);
        var histories = tags.histories(
                workspaceId,
                practices.stream().map(Practice::getId).toList(),
                practices.stream()
                        .filter(practice -> practice.getState() == PracticeState.DRAFT)
                        .map(Practice::getId)
                        .collect(Collectors.toSet()));
        return practices.stream()
                .map(practice -> present(
                        practice,
                        mode,
                        workspaceWorkCopy,
                        Objects.requireNonNull(current.get(practice.getId())),
                        tags.practice(practice, histories)))
                .toList();
    }

    public List<PracticeGroupDTO> presentGroups(Long workspaceId, List<PracticeGroup> groups) {
        var mode = defaults.rawDefaultFeedbackMode(workspaceId);
        boolean workspaceWorkCopy = defaults.forWorkspace(workspaceId).workCopyEnabled();
        var members = tags.members(
                workspaceId, groups.stream().map(PracticeGroup::getId).toList());
        return groups.stream()
                .map(group ->
                        present(group, mode, workspaceWorkCopy, tags.group(group, mode, workspaceWorkCopy, members)))
                .toList();
    }
}
