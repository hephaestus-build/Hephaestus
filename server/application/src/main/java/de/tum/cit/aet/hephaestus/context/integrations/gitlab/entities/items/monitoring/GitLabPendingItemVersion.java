package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.monitoring;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventVersionRequested;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
class GitLabPendingItemVersion {
    private final ItemIndexService items;
    private final ItemEventService events;
    private final MergeRequestRepository mergeRequests;
    private final GitLabProjectAdmission admission;
    private final GitLabMergeRequestReadinessReader reader;
    private final GitLabMergeRequestReadiness readiness;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ItemEventVersionRequested request) {
        OrganizationJobs.workspace(request.workspaceId()).run(() -> resolveWhileConnected(request));
    }

    private void resolveWhileConnected(ItemEventVersionRequested request) {
        try {
            resolve(request);
        } catch (ConnectionEndedException ended) {
            // A later pin request can use a renewed credential. This read cannot move to another import.
            log.debug(
                    "Stopped merge request diff base read: workspaceId={}, itemId={}",
                    request.workspaceId(),
                    request.itemId());
        }
    }

    private void resolve(ItemEventVersionRequested request) {
        long workspaceId = request.workspaceId();
        var item = items.find(workspaceId, request.itemId()).orElse(null);
        if (item == null || item.removed() || !item.ref().kind().isChange()) return;
        Long connection = item.ref().connectionId();
        if (connection == null
                || !IdentityProviderType.GITLAB.name().equals(item.ref().sourceTool())) return;
        var selected = mergeRequests
                .selected(workspaceId, connection, request.itemId(), item.ref().kind())
                .orElse(null);
        if (selected == null
                || events.unresolved(workspaceId, request.itemId()).stream()
                        .noneMatch(event -> event.id().equals(request.eventId()))) return;

        WorkReadTarget.withConnection(workspaceId, connection, () -> complete(workspaceId, connection, selected));
    }

    private boolean complete(long workspaceId, long connectionId, MergeRequest mergeRequest) {
        var project = mergeRequest.getProject();
        int iid = mergeRequest.getIid();
        var read = admission.capture(workspaceId, project).orElse(null);
        if (read == null || read.connection().connectionId() != connectionId) return false;
        Instant requestedAt = Instant.now();
        var facts = reader.readForDiffBase(workspaceId, project.getPathWithNamespace(), iid);
        if (facts == null || facts.diffRefs() == null) return false;
        var context = ProcessingContext.forSync(workspaceId, project).withObservedAt(requestedAt);
        return admission.runWrite(read, () -> readiness.completeDiffBase(project, iid, facts, context));
    }
}
