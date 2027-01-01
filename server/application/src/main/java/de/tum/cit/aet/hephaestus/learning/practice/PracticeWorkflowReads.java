package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeWorkflowDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeWorkflowTargetDTO;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.learning.version.StoredWorkflows;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeVersionDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeVersionStatusDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.WorkflowPackageDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What checks a practice, and the change that waits: the read behind the workflow of a practice in Practice setup. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeWorkflowReads {
    private final PracticeRepository practices;
    private final PracticeVersionRepository rows;
    private final PracticeVersionService versions;
    private final CatalogOriginPresenter presenter;
    private final StoredWorkflows workflows;
    private final WorkflowVersionService packages;

    /** One practice of the read. {@code after} is null when nothing waits for it. */
    private record Row(Practice practice, @Nullable PracticeVersion after) {
        @Nullable
        PracticeVersion before() {
            return practice.getState() == PracticeState.DRAFT ? null : practice.getCurrentVersion();
        }
    }

    /** @param versionId the version to look at; null for the newest one that was never in use */
    @Transactional
    public PracticeWorkflowDTO read(WorkspaceContext ctx, String slug, @Nullable Long versionId) {
        var practice = practices
                .findWithDraftsByWorkspaceIdAndSlug(ctx.id(), slug)
                .orElseThrow(() -> new EntityNotFoundException("Practice", slug));
        var candidate = versionId == null ? waiting(practice).findFirst().orElse(null) : version(practice, versionId);
        var open = new Row(practice, candidate);
        var before = open.before();
        var previousUse = previousUse(practice);
        var targets = new ArrayList<Row>();
        targets.add(open);
        targets.addAll(sharing(ctx.id(), open));
        var views = presenter.withStatus(
                ctx.id(),
                Stream.concat(
                                targets.stream()
                                        .flatMap(row -> Stream.of(
                                                        Optional.ofNullable(row.before()),
                                                        Optional.ofNullable(row.after()))
                                                .flatMap(Optional::stream)),
                                Stream.ofNullable(previousUse))
                        .distinct()
                        .toList());
        var shown = Objects.requireNonNull(view(views, candidate == null ? practice.getCurrentVersion() : candidate))
                .definition();
        return new PracticeWorkflowDTO(
                practice.getSlug(),
                practice.getState(),
                id(practice.getCurrentVersion()).toString(),
                view(views, before),
                view(views, candidate),
                view(views, previousUse),
                shown == null
                        ? List.of()
                        : packages.choices(ctx.id(), practice.getKind()).stream()
                                .map(WorkflowPackageDTO::of)
                                .toList(),
                shown == null ? null : shown.criteria(),
                before == null || candidate == null ? List.of() : versions.differences(before, candidate),
                targets.stream().map(row -> target(row, views)).toList());
    }

    private PracticeVersion version(Practice practice, long versionId) {
        return rows.findByIdAndWorkspaceId(
                        versionId, practice.getCurrentVersion().getWorkspaceId())
                .filter(version -> version.getPractice().getId().equals(practice.getId()))
                .orElseThrow(() -> new EntityNotFoundException("Practice version", Long.toString(versionId)));
    }

    /** The versions that no review used yet, newest first. A draft practice has only its newest one. */
    private Stream<PracticeVersion> waiting(Practice practice) {
        var current = practice.getCurrentVersion();
        if (practice.getState() == PracticeState.DRAFT) return Stream.of(current);
        long workspaceId = current.getWorkspaceId();
        var used = Set.copyOf(rows.findUses(workspaceId, practice.getId()));
        return rows
                .findByWorkspaceIdAndPracticeIdAndProposedTrueOrderByNumberAsc(workspaceId, practice.getId())
                .stream()
                .filter(version -> version.getDismissedAt() == null && !used.contains(id(version)))
                .filter(version -> !versions.differences(current, version).isEmpty())
                .sorted(Comparator.comparingInt(PracticeVersion::getNumber).reversed());
    }

    private @Nullable PracticeVersion previousUse(Practice practice) {
        if (practice.getState() == PracticeState.DRAFT) return null;
        var current = practice.getCurrentVersion();
        var uses = rows.findUses(current.getWorkspaceId(), practice.getId());
        int last = uses.lastIndexOf(id(current));
        return last < 1 ? null : version(practice, uses.get(last - 1));
    }

    /**
     * The other practices whose current version has a package of the same key. Such a practice waits with the version
     * that names the same package version as the candidate.
     */
    private List<Row> sharing(long workspaceId, Row open) {
        var others = practices.findWithDraftsByWorkspaceIdOrderBySlugAsc(workspaceId).stream()
                .filter(other -> !other.getId().equals(open.practice().getId()))
                .filter(other -> other.getCurrentVersion().getWorkflow() != null)
                .toList();
        var named = Stream.of(Optional.of(open.practice().getCurrentVersion()), Optional.ofNullable(open.after()))
                .flatMap(Optional::stream);
        var pinned = workflows.pinned(
                workspaceId,
                Stream.concat(named, others.stream().map(Practice::getCurrentVersion))
                        .map(PracticeWorkflowReads::id)
                        .collect(Collectors.toSet()));
        var keys = Stream.of(open.practice().getCurrentVersion(), open.after())
                .filter(Objects::nonNull)
                .map(version -> pinned.get(id(version)))
                .filter(Objects::nonNull)
                .map(PracticeWorkflowReads::key)
                .collect(Collectors.toSet());
        var chosen = open.after() == null ? null : open.after().getWorkflow();
        return others.stream()
                .filter(other -> {
                    var used = pinned.get(id(other.getCurrentVersion()));
                    return used != null && keys.contains(key(used));
                })
                .map(other -> new Row(
                        other,
                        chosen == null
                                ? null
                                : waiting(other)
                                        .filter(version -> version.getWorkflow() != null
                                                && version.getWorkflow().workflowVersionId()
                                                        == chosen.workflowVersionId())
                                        .findFirst()
                                        .orElse(null)))
                .toList();
    }

    private static String key(PinnedWorkflow pinned) {
        return pinned.workflow().key();
    }

    private static PracticeWorkflowTargetDTO target(Row row, Map<Long, PracticeVersionDTO> views) {
        var current = row.practice().getCurrentVersion();
        var after = view(views, row.after());
        var shown = after == null ? view(views, row.before()) : after;
        // A draft practice that shares the package but not its changed version has neither.
        PracticeVersionStatusDTO status = shown == null ? null : shown.status();
        return new PracticeWorkflowTargetDTO(
                row.practice().getSlug(),
                Objects.requireNonNullElse(current.getName(), row.practice().getSlug()),
                id(current).toString(),
                view(views, row.before()),
                after,
                status == null ? TestState.NOT_TESTED : status.testState(),
                after != null && status != null && status.needsExpectation(),
                after == null
                        ? "No draft of this practice has this change."
                        : status == null ? null : status.blockedReason());
    }

    private static @Nullable PracticeVersionDTO view(
            Map<Long, PracticeVersionDTO> views, @Nullable PracticeVersion version) {
        return version == null ? null : views.get(id(version));
    }

    private static Long id(PracticeVersion version) {
        return Objects.requireNonNull(version.getId());
    }
}
