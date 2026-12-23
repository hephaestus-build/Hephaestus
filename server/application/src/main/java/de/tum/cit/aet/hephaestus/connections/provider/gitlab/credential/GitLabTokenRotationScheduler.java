package de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SharedTokens;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
@Slf4j
public class GitLabTokenRotationScheduler {
    private final ConnectionQueries connections;
    private final ActiveWorkspaceIds activeWorkspaces;
    private final GitLabWebhookService webhooks;
    private final SharedTokens sharedTokens;

    @Scheduled(cron = "0 0 3 * * *", zone = "UTC")
    @SchedulerLock(name = "gitlabTokenRotation", lockAtMostFor = "PT2H", lockAtLeastFor = "PT1M")
    public void rotateTokens() {
        // After an upgrade nothing names the stored tokens yet, so two workspaces that share one learn it here.
        try {
            sharedTokens.compare(IntegrationKind.GITLAB);
        } catch (RuntimeException e) {
            log.warn(
                    "Scheduled comparison of the GitLab tokens failed: error={}",
                    e.getClass().getSimpleName());
        }
        for (long workspaceId :
                connections.findWorkspaceIdsByKindAndState(IntegrationKind.GITLAB, ConnectionState.ACTIVE)) {
            if (!activeWorkspaces.isActiveTeam(workspaceId)) continue;
            try {
                webhooks.rotateTokenIfNeeded(workspaceId);
            } catch (RuntimeException e) {
                log.warn("Scheduled GitLab token check failed: workspaceId={}", workspaceId);
            }
        }
    }
}
