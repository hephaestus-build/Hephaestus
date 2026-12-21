package de.tum.cit.aet.hephaestus.work.scm.github.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure;
import de.tum.cit.aet.hephaestus.workspaces.spi.ClosedWorkspaceErasure.DueErasure;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Erases each closed workspace whose erasure date has passed, once GitHub confirms that the app is gone. Every
 * installation that the workspace used must be deleted, and its organization must have no installation of the app: a
 * new one reopens the workspace. The job asks for the organization by its GitHub id, which stays when the login
 * changes. Any other answer keeps the workspace for the next run, and the overdue gauge reports it to the operator.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Erases the closed workspaces of all organizations at their erasure dates")
public class GitHubClosedWorkspaceErasure {

    private static final Logger log = LoggerFactory.getLogger(GitHubClosedWorkspaceErasure.class);

    private final ClosedWorkspaceErasure erasure;
    private final ConnectionQueries connections;
    private final GitHubAppTokenService tokens;
    private final OrganizationService organizations;

    public GitHubClosedWorkspaceErasure(
            ClosedWorkspaceErasure erasure,
            ConnectionQueries connections,
            GitHubAppTokenService tokens,
            OrganizationService organizations) {
        this.erasure = erasure;
        this.connections = connections;
        this.tokens = tokens;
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
        if (!tokens.isConfigured()) return Optional.of("appNotConfigured");
        long workspaceId = due.workspaceId();
        Set<Long> apps = connections.findSetups(workspaceId).stream()
                .filter(ConnectionQueries.ConnectionSetup::appInstallation)
                .map(ConnectionQueries.ConnectionSetup::connectionId)
                .collect(Collectors.toSet());
        // The instance key of a GitHub App connection is its installation id.
        List<Long> installations = connections.findByWorkspaceId(workspaceId).stream()
                .filter(view -> view.kind() == IntegrationKind.GITHUB && apps.contains(view.id()))
                .map(ConnectionQueries.ConnectionView::instanceKey)
                .filter(Objects::nonNull)
                .map(Long::valueOf)
                .toList();
        if (installations.isEmpty()) return Optional.of("noInstallationRecorded");
        for (long installationId : installations) {
            if (!deleted(installationId)) return Optional.of("installationPresent");
        }
        // A login can change; the GitHub id that a new installation reopens the workspace by does not.
        Long organizationId = due.organizationId();
        if (organizationId != null
                && organizations
                        .findNativeId(organizationId)
                        .filter(tokens::installedOnAccount)
                        .isPresent()) {
            return Optional.of("organizationInstalled");
        }
        return Optional.empty();
    }

    private boolean deleted(long installationId) {
        try {
            tokens.installation(installationId);
            return false;
        } catch (InstallationNotFoundException e) {
            return true;
        }
    }
}
