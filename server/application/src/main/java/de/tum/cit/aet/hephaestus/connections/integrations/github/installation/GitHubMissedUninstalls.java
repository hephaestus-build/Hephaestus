package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.connections.integrations.github.AppInstallations;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubApp;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubConnectionMetricNames;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Finds the uninstalls whose event never arrived: GitHub reports an uninstall once, and a workspace without its app
 * would look active for ever. Each day, every connected installation is compared with the list that GitHub gives this
 * app. A missing one is treated like the lost event, once GitHub also answers a direct lookup with “not found”.
 *
 * <p>A connection of another or an unknown app is left out, because GitHub answers “not found” for an installation
 * that is not of this app. One run closes at most a tenth of the compared installations, and at least one, so a wrong
 * answer of GitHub cannot close all workspaces.
 */
@Component
@ConditionalOnServerRole
@WorkspaceAgnostic("Compares the GitHub installations of all workspaces with those of the app")
class GitHubMissedUninstalls {
    private static final Logger log = LoggerFactory.getLogger(GitHubMissedUninstalls.class);
    private static final int LARGEST_SHARE = 10;

    private final GitHubApp app;
    private final AppInstallations installations;
    private final StoredConnectionQuery connections;
    private final GitHubInstallationBinding binding;
    private final Map<Result, Counter> results = new EnumMap<>(Result.class);

    enum Result {
        COMPLETED,
        /** More installations are missing than one run closes. */
        LIMITED,
        FAILED
    }

    GitHubMissedUninstalls(
            GitHubApp app,
            AppInstallations installations,
            StoredConnectionQuery connections,
            GitHubInstallationBinding binding,
            MeterRegistry meters) {
        this.app = app;
        this.installations = installations;
        this.connections = connections;
        this.binding = binding;
        for (Result result : Result.values()) {
            results.put(
                    result,
                    Counter.builder(GitHubConnectionMetricNames.UNINSTALL_CHECKS)
                            .description("Daily comparisons of the connected installations with GitHub")
                            .tag("result", result.name().toLowerCase(Locale.ROOT))
                            .register(meters));
        }
    }

    // Before the daily erasure of closed workspaces, which reads GitHub in the same way.
    @OrganizationJob
    @Scheduled(cron = "0 45 3 * * *")
    @SchedulerLock(name = "github-missed-uninstalls", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void closeMissed() {
        if (!app.isAppConfigured()) return;
        try {
            compare().forEach(this::countResult);
        } catch (RuntimeException e) {
            log.warn(
                    "GitHub uninstall check failed, the next run tries again: errorType={}",
                    e.getClass().getName());
            countResult(Result.FAILED);
        }
    }

    /** @return completed, or everything that kept the run from completing */
    private Set<Result> compare() {
        // Read before GitHub's list, so an installation that is connected meanwhile is not compared with an older list.
        List<StoredConnection> rows = connectedInstallations();
        var all = rows.stream()
                .map(StoredConnection::config)
                .filter(GitHubAppConfig.class::isInstance)
                .map(GitHubAppConfig.class::cast)
                .filter(config -> config.installationId() != null)
                .toList();
        Set<Long> connected = all.stream()
                .filter(connection -> Objects.equals(connection.appId(), app.appId()))
                .map(connection -> Objects.requireNonNull(connection.installationId()))
                .collect(Collectors.toSet());
        if (connected.isEmpty()) return Set.of(Result.COMPLETED);
        if (all.stream().anyMatch(config -> !Objects.equals(config.appId(), app.appId()))) {
            log.warn(
                    "GitHub uninstall check skipped connections of another or an unknown app: connections={}",
                    all.stream()
                            .filter(config -> !Objects.equals(config.appId(), app.appId()))
                            .count());
        }
        Set<Long> present = Set.copyOf(installations.ids());
        List<Long> missing = connected.stream()
                .filter(installationId -> !present.contains(installationId))
                .filter(installationId -> !installations.exists(installationId))
                .sorted()
                .toList();
        int limit = Math.max(1, connected.size() / LARGEST_SHARE);
        int closed = 0;
        Set<Result> incomplete = EnumSet.noneOf(Result.class);
        for (long installationId : missing) {
            if (closed == limit) {
                log.warn(
                        "GitHub uninstall check reached its limit: missing={}, compared={}, limit={}",
                        missing.size(),
                        connected.size(),
                        limit);
                incomplete.add(Result.LIMITED);
                break;
            }
            // One that cannot close does not count, or it would hold back the others each day.
            boolean ended = false;
            for (var row : rows) {
                if (row.config() instanceof GitHubAppConfig config
                        && Objects.equals(config.appId(), app.appId())
                        && Objects.equals(config.installationId(), installationId)) {
                    if (close(row, installationId)) ended = true;
                    else incomplete.add(Result.FAILED);
                }
            }
            if (ended) closed++;
        }
        return incomplete.isEmpty() ? Set.of(Result.COMPLETED) : incomplete;
    }

    private List<StoredConnection> connectedInstallations() {
        return connections.findActiveWorkspaceIds(IntegrationKind.GITHUB).stream()
                .distinct()
                .flatMap(workspaceId -> connections.active(workspaceId, IntegrationKind.GITHUB).stream())
                .toList();
    }

    private boolean close(StoredConnection row, long installationId) {
        try {
            log.warn("Closing the workspace of a missed GitHub uninstall: installationId={}", installationId);
            OrganizationJobs.workspace(row.workspaceId())
                    .run(() -> binding.end(row.workspaceId(), row.id(), installationId));
            return true;
        } catch (RuntimeException e) {
            log.warn(
                    "Could not close the workspace of a missed GitHub uninstall: installationId={}, errorType={}",
                    installationId,
                    e.getClass().getName());
            return false;
        }
    }

    private void countResult(Result result) {
        Objects.requireNonNull(results.get(result)).increment();
    }
}
