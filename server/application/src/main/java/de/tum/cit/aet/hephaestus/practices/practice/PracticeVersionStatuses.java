package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrialState;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeTrials;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.practices.version.PracticeChange;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticePublication;
import de.tum.cit.aet.hephaestus.practices.version.PracticePublications;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionState;
import de.tum.cit.aet.hephaestus.practices.version.PracticeWorkflowKind;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.practices.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeVersionStatusDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.VersionWorkflowDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Where each version of a practice stands: its state, its test and what checks the work. The page and the tools of an
 * admin's MCP client ask here. {@link PracticeChanges} decides again under its lock.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeVersionStatuses {

    private final PracticeVersionRepository rows;
    private final PracticeVersionService versions;
    private final PracticePublications publications;
    private final PracticeTrials trials;
    private final PracticeWorkflows workflows;
    private final RuntimePackages packages;
    private final JsonMapper json;

    /** Why a package that an upgrade left behind runs no review. A new package has none of these. */
    private static final Set<String> LEFT_BY_AN_UPGRADE = Set.of("READ_ONLY", "NO_EQUIVALENT", "CONFLICT");

    /** @param chosen versions of this workspace, each with the practice that it belongs to */
    @Transactional
    public Map<Long, PracticeVersionStatusDTO> of(long workspaceId, Collection<PracticeVersion> chosen) {
        var byId = chosen.stream()
                .collect(Collectors.toMap(
                        version -> Objects.requireNonNull(version.getId()), Function.identity(), (one, same) -> one));
        if (byId.isEmpty()) return Map.of();
        var ids = byId.keySet();
        var published = publications.of(workspaceId, ids);
        var used = rows.findUsed(workspaceId, ids);
        var tried = trials.tried(workspaceId, ids);
        var pinned = workflows.pinned(workspaceId, ids);
        var content = workflows.forVersions(workspaceId, ids);
        var active = packages.active(workspaceId, ids);
        return byId.entrySet().stream()
                .collect(Collectors.toUnmodifiableMap(
                        Map.Entry::getKey,
                        entry -> status(
                                entry.getValue(),
                                published.get(entry.getKey()),
                                used.contains(entry.getKey()),
                                tried.get(entry.getKey()),
                                pinned.get(entry.getKey()),
                                content.get(entry.getKey()),
                                active.get(entry.getKey()))));
    }

    private PracticeVersionStatusDTO status(
            PracticeVersion version,
            @Nullable PracticePublication publication,
            boolean used,
            PracticeTrials.@Nullable Tried tried,
            @Nullable PinnedWorkflow pinned,
            @Nullable WorkflowContentDTO content,
            RuntimePackages.@Nullable Selection active) {
        var practice = version.getPractice();
        boolean ofDraftPractice = practice.getState() == PracticeState.DRAFT;
        boolean current =
                Objects.equals(version.getId(), practice.getCurrentVersion().getId());
        var state = current && !ofDraftPractice
                ? PracticeVersionState.IN_USE
                : publication != null || used ? PracticeVersionState.PUBLISHED : PracticeVersionState.DRAFT;
        // Only a draft beside a version in use is compared with it. Every other version stands for itself.
        boolean compared = state == PracticeVersionState.DRAFT && !ofDraftPractice;
        var definition = PracticeDefinition.readable(json, version.getDefinition());
        var change = !compared
                        || definition == null
                        || PracticeDefinition.readable(
                                        json, practice.getCurrentVersion().getDefinition())
                                == null
                ? PracticeChange.CHECK
                : versions.change(practice.getCurrentVersion(), version);
        var testState = publication != null
                ? publication.getTestState()
                : change != PracticeChange.CHECK
                        ? TestState.NOT_NEEDED
                        : tried != null && tried.state() == PracticeTrialState.ANSWERED
                                ? TestState.TESTED
                                : TestState.NOT_TESTED;
        return new PracticeVersionStatusDTO(
                state,
                testState,
                tried == null ? null : tried.trialId(),
                workflow(practice, definition, pinned == null ? null : WorkflowPackageDTO.of(pinned), content),
                compared && change == PracticeChange.CHECK,
                false,
                !versions.canReview(practice.getKind(), version)
                        ? whyItCannotRun(version)
                        : runsNoReview(state, definition, active)
                                ? "Hephaestus runs no review with this version, because its workflow is from an earlier release."
                                        + " Save new instructions or a workflow, then publish and use that version."
                                : change == PracticeChange.NONE
                                        ? "This version is the same as the version in use."
                                        : null);
    }

    private static boolean runsNoReview(
            PracticeVersionState state,
            @Nullable PracticeDefinition definition,
            RuntimePackages.@Nullable Selection active) {
        return state == PracticeVersionState.IN_USE
                && definition != null
                && definition.reviewedBy().by() == ReviewedByKind.HEPHAESTUS
                && active != null
                && active.version().isEmpty()
                && LEFT_BY_AN_UPGRADE.contains(active.reason());
    }

    /** What an admin reads about a version that this release cannot check work with. */
    static String whyItCannotRun(PracticeVersion version) {
        return version.hasScript()
                ? "This version uses a script, and workflows replaced practice scripts. Save new instructions or a workflow,"
                        + " then publish and use that version. If the practice is stopped, resume it after that."
                : "Hephaestus cannot check work with this version any more. Save its text as a new version.";
    }

    public static VersionWorkflowDTO workflow(
            Practice practice, @Nullable PracticeDefinition definition, @Nullable WorkflowPackageDTO packaged) {
        return workflow(practice, definition, packaged, packaged == null ? null : packaged.content());
    }

    private static VersionWorkflowDTO workflow(
            Practice practice,
            @Nullable PracticeDefinition definition,
            @Nullable WorkflowPackageDTO packaged,
            @Nullable WorkflowContentDTO content) {
        var reviewed = definition == null ? null : definition.reviewedBy();
        var standard = packaged == null ? PracticeWorkflowKind.STANDARD : PracticeWorkflowKind.PACKAGE;
        var kind = reviewed == null
                ? standard
                : switch (reviewed.by()) {
                    case HEPHAESTUS -> standard;
                    case PEOPLE -> PracticeWorkflowKind.MANUAL;
                    case NOBODY -> PracticeWorkflowKind.GUIDE;
                };
        var reason = reviewed == null ? null : reviewed.humanReason();
        return new VersionWorkflowDTO(
                kind, practice.getKind().value(), reason == null ? null : reason.description(), packaged, content);
    }
}
