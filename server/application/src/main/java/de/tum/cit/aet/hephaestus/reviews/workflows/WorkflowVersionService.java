package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.ObjectNode;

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
            var files = new HashMap<String, String>();
            shipped.required("files")
                    .properties()
                    .forEach(one -> files.put(one.getKey(), one.getValue().asString()));
            var digest = criteria.digest(workspaceId, files);
            rows.installShipped(workspaceId, "[" + ((ObjectNode) shipped.deepCopy()).put("digest", digest) + "]");
            rows.findByWorkspaceIdAndWorkflowKeyAndDigest(workspaceId, workflow, digest)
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
        var digest = criteria.digest(workspaceId, made.files());
        long id = rows.findByWorkspaceIdAndWorkflowKeyAndDigest(workspaceId, workflowKey, digest)
                .orElseGet(() -> rows.saveAndFlush(new WorkflowVersion(
                        workspaceId,
                        workflowKey,
                        next(workspaceId, workflowKey),
                        made,
                        digest,
                        practice.entryId(),
                        practice.id())))
                .getId();
        criteria.publish(workspaceId, workflowKey, id);
        return Optional.of(id);
    }

    /**
     * The version with the same files that asks by the words that its practices have now. The caller holds the
     * workspace, so that two never take one number.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long renew(long workspaceId, String workflowKey, long version) {
        var earlier = rows.findByWorkspaceIdAndWorkflowKeyAndId(workspaceId, workflowKey, version)
                .orElseThrow();
        var digest = criteria.digest(workspaceId, earlier.getFiles());
        long id = rows.findByWorkspaceIdAndWorkflowKeyAndDigest(workspaceId, workflowKey, digest)
                .orElseGet(() -> rows.saveAndFlush(new WorkflowVersion(
                        workspaceId,
                        workflowKey,
                        next(workspaceId, workflowKey),
                        earlier.getFiles(),
                        digest,
                        earlier.getRuntimePackage())))
                .getId();
        criteria.publish(workspaceId, workflowKey, id);
        return id;
    }

    private int next(long workspaceId, String workflowKey) {
        return rows.findFirstByWorkspaceIdAndWorkflowKeyOrderByVersionDesc(workspaceId, workflowKey)
                .map(newest -> newest.getVersion() + 1)
                .orElse(1);
    }
}
