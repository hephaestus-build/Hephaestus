package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowContentDTO.State;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowMetaDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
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
        return rows.pinned(workspaceId, versionIds).stream()
                .collect(Collectors.toUnmodifiableMap(
                        WorkflowVersionRepository.Pinned::getPracticeVersionId,
                        row -> pinned(row, row.getPracticeKey())));
    }

    @Override
    public Map<Long, WorkflowContentDTO> forVersions(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        var found = new HashMap<Long, WorkflowContentDTO>();
        rows.pinned(workspaceId, versionIds).forEach(row -> found.put(row.getPracticeVersionId(), content(row)));
        if (found.size() < versionIds.size()) {
            var standard = defaultWorkflow();
            versionIds.forEach(id -> found.putIfAbsent(id, standard));
        }
        return Map.copyOf(found);
    }

    @Override
    public WorkflowMetaDTO meta(String workflowSource) {
        return packages.meta(workflowSource);
    }

    @Override
    public boolean needsRewrite(long workspaceId, long practiceVersionId) {
        return rows.pinned(workspaceId, Set.of(practiceVersionId)).stream()
                .map(this::content)
                .anyMatch(workflow -> workflow.state() == State.NEEDS_REWRITE);
    }

    @Override
    public WorkflowContentDTO defaultWorkflow() {
        var files = new TreeMap<String, String>();
        try {
            files.put(
                    WorkflowFiles.ENTRY,
                    new ClassPathResource("workflows/default.ts").getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException missing) {
            throw new IllegalStateException("The release has no default workflow.", missing);
        }
        return content("default", WorkflowFiles.digest(files), files);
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
                .map(text -> Map.copyOf(json.readValue(text, FILES)))
                .orElse(Map.of());
    }

    public void requireFit(long workspaceId, ItemKind kind, PracticeDefinition definition, @Nullable WorkflowPin pin) {
        if (pin == null) return;
        var files = files(workspaceId, pin.workflowVersionId());
        if (files.isEmpty()) throw new InvalidInputException("Choose a workflow of this workspace.");
        if (content("", "", files).state() == State.NEEDS_REWRITE)
            throw new InvalidInputException(WorkflowContentDTO.REWRITE);
        requireDefinition(definition);
    }

    public void requireFit(ItemKind kind, PracticeDefinition definition, FolderWorkflow workflow) {
        packages.check(workflow.files());
        requireDefinition(definition);
    }

    public FolderWorkflow checked(FolderWorkflow folder) {
        if (!WorkflowFiles.isKey(folder.key())) throw new InvalidInputException("Use a valid key for the workflow.");
        return new FolderWorkflow(
                folder.key(), folder.practice(), packages.check(folder.files()).files());
    }

    public @Nullable WorkflowPackageDTO describe(@Nullable FolderWorkflow folder) {
        if (folder == null) return null;
        var content = content(folder.key(), WorkflowFiles.digest(new TreeMap<>(folder.files())), folder.files());
        return new WorkflowPackageDTO(
                null, folder.key(), null, display(content), folder.practice(), titles(content), content);
    }

    public @Nullable String keyOf(long workspaceId, long workflowId) {
        return rows.keyOf(workspaceId, workflowId).orElse(null);
    }

    public @Nullable FolderWorkflow folder(long workspaceId, long versionId) {
        var pinned =
                rows.pinned(workspaceId, Set.of(versionId)).stream().findFirst().orElse(null);
        return pinned == null
                ? null
                : new FolderWorkflow(
                        pinned.getWorkflowKey(), pinned.getPracticeKey(), json.readValue(pinned.getFiles(), FILES));
    }

    private static void requireDefinition(PracticeDefinition definition) {
        if (definition.script() != null)
            throw new InvalidInputException("Remove the script. The workflow checks this practice.");
    }

    public List<PinnedWorkflow> fitting(List<WorkflowVersionRepository.Stored> stored, ItemKind kind) {
        return stored.stream()
                .filter(row -> content(row).state() == State.READY)
                .map(row -> pinned(row, row.getWorkflowKey()))
                .toList();
    }

    private PinnedWorkflow pinned(WorkflowVersionRepository.Stored row, String practiceKey) {
        var content = content(row);
        var phases = titles(content).stream()
                .map(title -> new PinnedWorkflow.Step(title, title, "WORKFLOW"))
                .toList();
        var meta = content.meta();
        var purposes = meta != null && !meta.models().isEmpty() ? List.of("review-agent") : List.<String>of();
        return new PinnedWorkflow(
                practiceKey,
                new PinnedWorkflow.Workflow(
                        row.getId(),
                        row.getWorkflowKey(),
                        row.getVersion(),
                        display(content),
                        row.getDigest(),
                        false,
                        phases,
                        Map.of(practiceKey, purposes),
                        content));
    }

    private static String display(WorkflowContentDTO content) {
        var meta = content.meta();
        return meta == null ? content.name() : meta.name();
    }

    private static List<String> titles(WorkflowContentDTO content) {
        var meta = content.meta();
        return meta == null
                ? List.of()
                : meta.phases().stream().map(WorkflowMetaDTO.PhaseDTO::title).toList();
    }

    private WorkflowContentDTO content(WorkflowVersionRepository.Stored row) {
        return content(row.getWorkflowKey(), row.getDigest(), json.readValue(row.getFiles(), FILES));
    }

    private WorkflowContentDTO content(String name, String digest, Map<String, String> files) {
        String source = files.get(WorkflowFiles.ENTRY);
        if (!files.containsKey("workflow.json") && source != null) {
            try {
                return new WorkflowContentDTO(name, digest, files, packages.meta(source), State.READY);
            } catch (WorkflowFileProblem invalid) {
                // Stored files predate the current workflow grammar.
            }
        }
        return new WorkflowContentDTO(name, digest, files, null, State.NEEDS_REWRITE);
    }
}
