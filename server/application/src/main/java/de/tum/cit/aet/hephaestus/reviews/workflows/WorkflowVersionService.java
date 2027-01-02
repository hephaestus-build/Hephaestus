package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Stores the Workflows that the release supplies. The caller has decided that the workspace may save one. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@NamedInterface(name = "workflows", propagate = false)
public class WorkflowVersionService {
    private final WorkflowVersionRepository rows;
    private final CatalogLock catalog;
    private final OwnerScope owners;
    private final Criteria criteria;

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
}
