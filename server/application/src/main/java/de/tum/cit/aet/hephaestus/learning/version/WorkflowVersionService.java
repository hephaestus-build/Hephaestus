package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.catalog.CatalogLock;
import de.tum.cit.aet.hephaestus.learning.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Stores the workflow packages that a practice catalog supplies. The caller has decided that the workspace may save one. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@NamedInterface(name = "version", propagate = false)
public class WorkflowVersionService {
    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{7,64}");

    private final WorkflowVersionRepository rows;
    private final WorkflowFiles packages;
    private final CatalogLock catalog;
    private final WorkspaceLocks workspaces;
    private final OwnerScope owners;
    private final StoredWorkflows stored;
    private final Criteria criteria;

    /** The catalog installer holds the catalog and workspace locks and has bound the workspace owner. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void installShipped(long workspaceId) {
        rows.installShipped(workspaceId, ShippedWorkflows.OF_PRACTICES);
    }

    /**
     * Adds the Workflows of this release that ask questions. One that names an entry that the workspace does not have
     * is left out. The entries of the workspace exist already in the transaction of the caller.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void installAsking(long workspaceId) {
        catalog.acquire();
        owners.ofWorkspaceJob(workspaceId);
        for (var shipped : ShippedWorkflows.ASKING.values()) {
            var workflow = shipped.required("workflow").asString();
            var file = shipped.required("files").required(WorkflowFiles.CRITERIA);
            if (!criteria.canAsk(workspaceId, file.asString())) continue;
            rows.installShipped(workspaceId, "[" + shipped + "]");
            rows.findByWorkspaceIdAndWorkflowKeyAndDigest(
                            workspaceId, workflow, shipped.required("digest").asString())
                    .map(WorkflowVersion::getId)
                    .ifPresent(version -> criteria.publish(workspaceId, workflow, version));
        }
    }

    /**
     * The version of a Workflow that asks whether work follows this practice, in the words of its version. Words that it
     * asked about before give the version that exists. Empty for a kind of work that the shipped package does not
     * review. The caller holds the workspace, so that two never take one number.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> saveForPractice(
            long workspaceId, String workflowKey, String itemKind, LearningEntries.Version practice) {
        var made = ShippedWorkflows.forPractice(itemKind, practice);
        if (made == null) return Optional.empty();
        owners.keepWorkspaceJob(workspaceId);
        long id = rows.findByWorkspaceIdAndWorkflowKeyAndDigest(
                        workspaceId, workflowKey, WorkflowFiles.digest(made.files()))
                .orElseGet(() -> rows.saveAndFlush(new WorkflowVersion(
                        workspaceId,
                        workflowKey,
                        rows.findFirstByWorkspaceIdAndWorkflowKeyOrderByVersionDesc(workspaceId, workflowKey)
                                .map(newest -> newest.getVersion() + 1)
                                .orElse(1),
                        made,
                        practice.entryId(),
                        practice.id())))
                .getId();
        criteria.publish(workspaceId, workflowKey, id);
        return Optional.of(id);
    }

    /** What a practice of this kind can choose: each fitting check of the newest version of each package. */
    @Transactional
    public List<PinnedWorkflow> choices(long workspaceId, PracticeKind kind) {
        owners.ofWorkspaceJob(workspaceId);
        return stored.fitting(rows.newest(workspaceId), kind);
    }

    /**
     * The id of the version of the package with these files. Files that the package had before give the version that
     * exists; other files get the next number. This takes the catalog lock and then holds the workspace, so that no
     * package outlives a purge. A caller saves the package before it locks the workspace or a practice.
     */
    @Transactional
    public long save(long workspaceId, String workflowKey, Map<String, String> files, @Nullable String sourceCommit) {
        if (!WorkflowFiles.isKey(workflowKey))
            throw new InvalidInputException(
                    "Write the key of a workflow package in lowercase letters, digits and single hyphens, with at most"
                            + " 64 characters.");
        if (sourceCommit != null && !COMMIT.matcher(sourceCommit).matches())
            throw new InvalidInputException("Write the source commit as 7 to 64 lowercase hexadecimal digits.");
        catalog.acquire();
        if (!workspaces.holdActive(workspaceId))
            throw new InvalidInputException("This workspace is not active, so it cannot save a workflow package.");
        owners.ofWorkspaceJob(workspaceId);
        var checked = checked(workspaceId, files);
        long id = rows.findByWorkspaceIdAndWorkflowKeyAndDigest(workspaceId, workflowKey, checked.digest())
                .orElseGet(() -> rows.saveAndFlush(new WorkflowVersion(
                        workspaceId,
                        workflowKey,
                        rows.findFirstByWorkspaceIdAndWorkflowKeyOrderByVersionDesc(workspaceId, workflowKey)
                                .map(newest -> newest.getVersion() + 1)
                                .orElse(1),
                        checked,
                        sourceCommit)))
                .getId();
        criteria.publish(workspaceId, workflowKey, id);
        return id;
    }

    /** Checks a workspace draft without saving it. The save reads the callees again under the catalog lock. */
    @Transactional(readOnly = true)
    public void check(long workspaceId, FolderWorkflow workflow) {
        owners.ofWorkspaceJob(workspaceId);
        checked(workspaceId, workflow.files());
    }

    private WorkflowFiles.Checked checked(long workspaceId, Map<String, String> files) {
        return packages.check(files, name -> {
            if (name.equals("default")) return stored.defaultWorkflow().files();
            return rows.findFirstByWorkspaceIdAndWorkflowKeyOrderByVersionDesc(workspaceId, name)
                    .map(WorkflowVersion::getFiles)
                    .orElseGet(() -> ShippedWorkflows.bundled().getOrDefault(name, Map.of()));
        });
    }
}
