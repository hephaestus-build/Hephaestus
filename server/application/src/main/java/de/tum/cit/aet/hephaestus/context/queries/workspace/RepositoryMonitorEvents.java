package de.tum.cit.aet.hephaestus.context.queries.workspace;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryMonitoringChangedEvent;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RepositoryMonitorEvents {
    private final ApplicationEventPublisher eventPublisher;
    private final PrivacyJournal journal;

    /** The provider no longer has the repository, so the workspace stopped monitoring it. */
    public void removed(long workspaceId, long connectionId, long monitorId, List<Long> repositoryIds) {
        journal.record(
                PrivacyJournalKind.REPOSITORY_REMOVED, Map.of("workspaceId", workspaceId, "monitorId", monitorId));
        eventPublisher.publishEvent(new RepositoryMonitoringChangedEvent(workspaceId, connectionId, repositoryIds));
    }

    public void confirmed(long workspaceId, long connectionId, List<Long> repositoryIds) {
        eventPublisher.publishEvent(new MonitoredRepositoriesConfirmedEvent(workspaceId, connectionId, repositoryIds));
    }
}
