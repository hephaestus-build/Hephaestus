package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.HashMap;
import java.util.Map;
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
    private final SourceContractPins pins;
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

    @Override
    public Map<String, String> files(long workspaceId, long workflowId) {
        return rows.files(workspaceId, workflowId)
                .map(files -> Map.copyOf(json.readValue(files, FILES)))
                .orElse(Map.of());
    }

    /**
     * Refuses a definition that its package cannot check. The manifest repeats the item kind of the practice and the
     * reads of the definition, and Reviews captures the work from the practice and the definition.
     */
    public void requireFit(
            long workspaceId, ItemKind kind, PracticeDefinition definition, @Nullable WorkflowPin workflow) {
        if (workflow == null) return;
        var manifest = files(workspaceId, workflow.workflowVersionId()).get(WorkflowFiles.MANIFEST);
        if (manifest == null) throw new InvalidInputException("Choose a workflow package of this workspace.");
        var part = packages.manifest(manifest).practices().get(workflow.practiceKey());
        if (part == null) throw new InvalidInputException("Choose a practice that the workflow package names.");
        if (!part.itemKind().equals(kind))
            throw new InvalidInputException("The workflow package checks another item kind for this practice.");
        if (!pins.sameReads(part.reads(), definition.reads()))
            throw new InvalidInputException("Use the same read sources in the practice and in its workflow package.");
        if (definition.script() != null)
            throw new InvalidInputException("Remove the script. The workflow package checks this practice.");
    }

    private PinnedWorkflow.Workflow workflow(WorkflowVersionRepository.Pinned row) {
        var manifest = packages.manifest(row.getManifest());
        return new PinnedWorkflow.Workflow(
                row.getId(),
                row.getWorkflowKey(),
                row.getVersion(),
                manifest.name(),
                row.getDigest(),
                manifest.runsTogether(),
                manifest.steps().stream()
                        .map(step -> new PinnedWorkflow.Step(step.name(), step.label()))
                        .toList(),
                manifest.practices().entrySet().stream()
                        .collect(Collectors.toUnmodifiableMap(
                                Map.Entry::getKey, part -> part.getValue().modelPurposes())));
    }
}
