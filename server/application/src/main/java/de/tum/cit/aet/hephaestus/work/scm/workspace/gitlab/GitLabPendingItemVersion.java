package de.tum.cit.aet.hephaestus.work.scm.workspace.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemEventVersionRequested;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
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
        long workspaceId = request.workspaceId();
        var item = items.find(workspaceId, request.itemId()).orElse(null);
        if (item == null || item.removed() || !item.ref().kind().equals(ScmItemEvents.PULL_REQUEST)) return;
        Long sourceId = item.ref().sourceId();
        if (sourceId == null
                || events.unresolved(workspaceId, request.itemId()).stream()
                        .noneMatch(event -> event.id().equals(request.eventId()))) return;

        var pull = pulls.findByIdWithRepository(sourceId).orElse(null);
        if (pull == null || pull.getDeletedAt() != null) return;
        var repository = pull.getRepository();
        if (repository == null) return;
        var project = admission.capture(workspaceId, repository).orElse(null);
        if (project == null) return;

        Instant requestedAt = Instant.now();
        GitLabMergeRequestReadinessReader.Facts facts;
        try {
            facts = reader.readForDiffBase(workspaceId, repository.getNameWithOwner(), pull.getNumber());
        } catch (RuntimeException failure) {
            log.warn(
                    "Merge request diff base read will be retried: workspaceId={}, itemId={}, reason={}",
                    workspaceId,
                    request.itemId(),
                    failure.getClass().getSimpleName());
            return;
        }
        if (facts == null || facts.diffRefs() == null) return;
        var context = ProcessingContext.forSync(workspaceId, repository, IdentityProviderType.GITLAB)
                .withObservedAt(requestedAt);
        admission.runWrite(
                project,
                () -> readiness.completeDiffBase(
                        repository.getId(), repository.getNativeId(), pull.getNumber(), facts, context));
    }
}
