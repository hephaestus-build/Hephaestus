package de.tum.cit.aet.hephaestus.work.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoriesConfirmedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitoringChangedEvent;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RepositoryMonitorEvents {
    private final ApplicationEventPublisher eventPublisher;
    private final PrivacyJournal journal;

    void removed(RepositoryToMonitor monitor, List<Long> repositoryIds, boolean releasingScope) {
        long workspaceId = monitor.getWorkspaceId();
        if (releasingScope) {
            journal.record(
                    PrivacyJournalKind.REPOSITORY_REMOVED,
                    Map.of("workspaceId", workspaceId, "monitorId", monitor.getId()));
        }
        eventPublisher.publishEvent(
                new RepositoryMonitoringChangedEvent(workspaceId, monitor.getConnectionId(), repositoryIds));
    }

    void confirmed(RepositoryToMonitor monitor, List<Long> repositoryIds) {
        eventPublisher.publishEvent(new MonitoredRepositoriesConfirmedEvent(
                monitor.getWorkspaceId(), monitor.getConnectionId(), repositoryIds));
    }
}
