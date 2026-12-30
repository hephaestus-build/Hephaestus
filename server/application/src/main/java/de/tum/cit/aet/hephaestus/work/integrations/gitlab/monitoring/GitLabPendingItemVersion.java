package de.tum.cit.aet.hephaestus.work.integrations.gitlab.monitoring;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventVersionRequested;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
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
    private final PullRequestRepository pulls;
    private final GitLabProjectAdmission admission;
    private final GitLabMergeRequestReadinessReader reader;
    private final GitLabMergeRequestReadiness readiness;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ItemEventVersionRequested request) {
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
        if (item == null || item.removed() || !item.ref().kind().equals(ScmItemEvents.PULL_REQUEST)) return;
        Long connection = item.ref().connectionId();
        if (connection == null
                || !IdentityProviderType.GITLAB.name().equals(item.ref().sourceTool())) return;
        Long sourceId = item.ref().sourceId();
        if (sourceId == null
                || events.unresolved(workspaceId, request.itemId()).stream()
                        .noneMatch(event -> event.id().equals(request.eventId()))) return;

        WorkReadTarget.withConnection(workspaceId, connection, () -> complete(workspaceId, connection, sourceId));
    }

    private boolean complete(long workspaceId, long connectionId, long sourceId) {
        var pull = pulls.findByIdWithRepository(sourceId).orElse(null);
        if (pull == null || pull.getDeletedAt() != null) return false;
        var repository = pull.getRepository();
        if (repository == null) return false;
        var project = admission.capture(workspaceId, repository).orElse(null);
        if (project == null || project.connection().connectionId() != connectionId) return false;

        Instant requestedAt = Instant.now();
        var facts = reader.readForDiffBase(workspaceId, repository.getNameWithOwner(), pull.getNumber());
        if (facts == null || facts.diffRefs() == null) return false;
        var context = ProcessingContext.forSync(workspaceId, repository, IdentityProviderType.GITLAB)
                .withObservedAt(requestedAt);
        return admission.runWrite(
                project,
                () -> readiness.completeDiffBase(
                        repository.getId(), repository.getNativeId(), pull.getNumber(), facts, context));
    }
}
