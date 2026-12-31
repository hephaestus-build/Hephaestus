package de.tum.cit.aet.hephaestus.work.integrations.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnection;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.connections.integrations.github.AppInstallations;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubApp;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.integrations.github.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure.DueErasure;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Erases each closed workspace whose erasure date has passed, once GitHub confirms that the app is gone. Every
 * installation that the workspace used must be deleted, and its organization or personal account must have no
 * installation of the app: a new one reopens the workspace. The job asks for the account by its GitHub id, which stays
 * when the login changes. Any other answer keeps the workspace for the next run, and the overdue gauge reports it to the operator.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Erases the closed workspaces of all organizations at their erasure dates")
public class GitHubClosedWorkspaceErasure {

    private static final Logger log = LoggerFactory.getLogger(GitHubClosedWorkspaceErasure.class);

    private final ClosedWorkspaceErasure erasure;
    private final RecordedConnections connections;
    private final GitHubApp app;
    private final AppInstallations installations;
    private final OrganizationService organizations;

    public GitHubClosedWorkspaceErasure(
            ClosedWorkspaceErasure erasure,
            RecordedConnections connections,
            GitHubApp app,
            AppInstallations installations,
            OrganizationService organizations) {
        this.erasure = erasure;
        this.connections = connections;
        this.app = app;
        this.installations = installations;
        this.organizations = organizations;
    }

    @Scheduled(cron = "0 15 4 * * *")
    @SchedulerLock(name = "github-closed-workspace-erasure", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void eraseDue() {
        eraseDue(Instant.now());
    }

    /** @return how many closed workspaces it erased */
    public int eraseDue(Instant now) {
        int erased = 0;
        for (DueErasure due : erasure.due(now)) {
            try {
                Optional<String> kept = reasonToKeep(due);
                if (kept.isPresent()) {
                    log.warn(
                            "Kept closed workspace past its erasure date: workspaceId={}, reason={}",
                            due.workspaceId(),
                            kept.get());
                } else if (erasure.eraseIfDue(due.workspaceId(), now)) {
                    erased++;
                    log.info("Erased closed workspace at its erasure date: workspaceId={}", due.workspaceId());
                }
            } catch (RuntimeException e) {
                log.warn(
                        "Kept closed workspace past its erasure date: workspaceId={}, reason=failed, errorType={}",
                        due.workspaceId(),
                        e.getClass().getName());
            }
        }
        return erased;
    }

    private Optional<String> reasonToKeep(DueErasure due) {
        if (!app.isAppConfigured()) return Optional.of("appNotConfigured");
        long workspaceId = due.workspaceId();
        // A malformed installation ID must stop erasure just as an unavailable provider does.
        List<Long> used = connections.findAll(workspaceId).stream()
                .filter(connection -> IntegrationKind.GITHUB.equals(connection.kind())
                        && connection.authMode() == AuthMode.INSTALLATION_APP)
                .map(RecordedConnection::providerAccountId)
                .filter(Objects::nonNull)
                .map(Long::valueOf)
                .toList();
        if (used.isEmpty()) return Optional.of("noInstallationRecorded");
        for (long installationId : used) {
            if (installations.exists(installationId)) return Optional.of("installationPresent");
        }
        // A login can change; the GitHub id that a new installation reopens the workspace by does not.
        Long organizationId = due.organizationId();
        if (organizationId != null
                && organizations
                        .findNativeId(organizationId)
                        .filter(installations::existsOnAccount)
                        .isPresent()) {
            return Optional.of("organizationInstalled");
        }
        if (installations.existsOnReopeningPerson(workspaceId)) return Optional.of("personalAccountInstalled");
        return Optional.empty();
    }
}
