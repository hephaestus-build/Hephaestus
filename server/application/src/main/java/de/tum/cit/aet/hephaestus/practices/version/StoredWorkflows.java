package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StoredWorkflows implements PracticeWorkflows {
    private static final TypeReference<Map<String, String>> FILES = new TypeReference<>() {};

    private final WorkflowVersionRepository rows;
    private final WorkflowFiles packages;
    private final JsonMapper json;

    @Override
    public Map<Long, PinnedWorkflow> pinned(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        var read = new HashMap<Long, PinnedWorkflow.Workflow>();
        return rows.pinned(workspaceId, versionIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        WorkflowVersionRepository.Pinned::getPracticeVersionId,
                        row -> new PinnedWorkflow(
                                row.getPracticeKey(), read.computeIfAbsent(row.getId(), ignored -> workflow(row)))));
    }

    public WorkflowComparison comparison(long workspaceId, List<PracticeVersion> versions) {
        var ids = versions.stream()
                .map(PracticeVersion::getWorkflow)
                .filter(Objects::nonNull)
                .map(WorkflowPin::workflowVersionId)
                .distinct()
                .toArray(Long[]::new);
        return new WorkflowComparison(ids.length == 0 ? List.of() : rows.fileDigests(workspaceId, ids));
    }

    @Override
    public Map<String, String> files(long workspaceId, long workflowId) {
        return rows.files(workspaceId, workflowId)
                .map(files -> Map.copyOf(json.readValue(files, FILES)))
                .orElse(Map.of());
    }

    /**
     * Refuses a package that cannot check the practice: one of another workspace, or one that does not name the practice
     * key for this item kind. A practice with a package has no script.
     */
    public void requireFit(
            long workspaceId, ItemKind kind, PracticeDefinition definition, @Nullable WorkflowPin workflow) {
        if (workflow == null) return;
        var manifest = files(workspaceId, workflow.workflowVersionId()).get(WorkflowFiles.MANIFEST);
        if (manifest == null) throw new InvalidInputException("Choose a workflow package of this workspace.");
        requireFit(kind, definition, manifest, workflow.practiceKey());
    }

    /** As the other method, for the package in a folder. */
    public void requireFit(ItemKind kind, PracticeDefinition definition, FolderWorkflow workflow) {
        requireFit(
                kind,
                definition,
                Objects.requireNonNull(workflow.files().get(WorkflowFiles.MANIFEST)),
                workflow.practice());
    }

    /** Validate and normalize before a catalog entry can offer a package to any workspace. */
    public FolderWorkflow checked(FolderWorkflow folder) {
        if (!WorkflowFiles.isKey(folder.key()) || !WorkflowFiles.isKey(folder.practice()))
            throw new InvalidInputException("Use valid keys for the package and its practice.");
        return new FolderWorkflow(
                folder.key(), folder.practice(), packages.check(folder.files()).files());
    }

    /** The package has no workspace ID or number before it is accepted. */
    public @Nullable WorkflowPackageDTO describe(@Nullable FolderWorkflow folder) {
        if (folder == null) return null;
        var manifest = packages.manifest(Objects.requireNonNull(folder.files().get(WorkflowFiles.MANIFEST)));
        return new WorkflowPackageDTO(
                null,
                folder.key(),
                null,
                manifest.name(),
                folder.practice(),
                manifest.steps().stream().map(WorkflowManifest.Step::label).toList());
    }

    /** The key of a package of this workspace; null for one that the workspace lacks. */
    public @Nullable String keyOf(long workspaceId, long workflowId) {
        return rows.keyOf(workspaceId, workflowId).orElse(null);
    }

    /** The package of a version as its practice folder holds it; null when the version names none. */
    public @Nullable FolderWorkflow folder(long workspaceId, long versionId) {
        var pinned = pinned(workspaceId, Set.of(versionId)).get(versionId);
        if (pinned == null) return null;
        var workflow = pinned.workflow();
        return new FolderWorkflow(workflow.key(), pinned.practiceKey(), files(workspaceId, workflow.id()));
    }

    private void requireFit(ItemKind kind, PracticeDefinition definition, String manifest, String practiceKey) {
        var part = packages.manifest(manifest).practices().get(practiceKey);
        if (part == null) throw new InvalidInputException("Choose a practice that the workflow package names.");
        if (!part.itemKind().equals(kind))
            throw new InvalidInputException("The workflow package checks another item kind for this practice.");
        if (definition.script() != null)
            throw new InvalidInputException("Remove the script. The workflow package checks this practice.");
    }

    /** The checks of these packages for this item kind. */
    public List<PinnedWorkflow> fitting(List<WorkflowVersionRepository.Stored> stored, ItemKind kind) {
        return stored.stream()
                .flatMap(row -> packages.manifest(row.getManifest()).practices().entrySet().stream()
                        .filter(part -> part.getValue().itemKind().equals(kind))
                        .map(Map.Entry::getKey)
                        .sorted()
                        .map(key -> new PinnedWorkflow(key, workflow(row))))
                .toList();
    }

    private PinnedWorkflow.Workflow workflow(WorkflowVersionRepository.Stored row) {
        var manifest = packages.manifest(row.getManifest());
        return new PinnedWorkflow.Workflow(
                row.getId(),
                row.getWorkflowKey(),
                row.getVersion(),
                manifest.name(),
                row.getDigest(),
                manifest.runsTogether(),
                manifest.steps().stream()
                        .map(step -> new PinnedWorkflow.Step(step.name(), step.label(), step.kind()))
                        .toList(),
                manifest.practices().entrySet().stream()
                        .collect(Collectors.toUnmodifiableMap(
                                Map.Entry::getKey, part -> part.getValue().modelPurposes())));
    }
}
