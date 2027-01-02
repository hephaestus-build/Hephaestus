package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.planning;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.rethrowIfStopped;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTarget;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningQueries;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningRepository.Copy;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubPlanningSync {
    private final GitHubApp app;
    private final GitHubCalls calls;
    private final SyncTargetProvider targets;
    private final SourceWrites writes;
    private final ConnectionLocks locks;
    private final GitHubPlanningRepository repository;

    public void sync(long workspace, long connection, SyncExecutionHandle handle) {
        if (handle.stopsHere()) return;
        try {
            read(workspace, connection, handle, null, null);
        } catch (RuntimeException failure) {
            warn(handle, failure, "GitHub could not confirm access to Discussions and Projects.");
        }
    }

    void event(long workspace, long connection, long repositoryId, EventSteps steps) {
        read(workspace, connection, null, repositoryId, steps);
    }

    private void read(
            long workspace,
            long connection,
            @Nullable SyncExecutionHandle handle,
            @Nullable Long repositoryId,
            @Nullable EventSteps steps) {
        var grant = writes.find(workspace, IntegrationKind.GITHUB, connection)
                .orElseThrow(() -> new ConnectionEndedException(workspace));
        var session = targets.getSyncSession(workspace, IntegrationKind.GITHUB)
                .filter(s -> s.connectionId() == connection)
                .orElseThrow(() -> new ConnectionEndedException(workspace));
        var copy = Copy.of(grant);
        var permissions = session.installationId() == null
                ? new GitHubApp.Permissions(true, true, true)
                : app.permissions(session.installationId());
        var client = calls.ofWorkspace(workspace, grant.connection()).graphQl(Duration.ofSeconds(30));
        if (handle != null) {
            var missing = missing(permissions);
            if (!missing.isEmpty()) handle.reportWarnings(SyncProgress.of(SyncPhase.ORGANIZATION, missing));
        }
        if (repositoryId == null || repositoryId > 0) {
            for (var target : session.syncTargets()) {
                if (repositoryId != null && !repositoryId.equals(target.nativeId())) continue;
                if (handle != null && handle.stopsHere()) return;
                discussions(grant, copy, target, permissions.discussions(), client, handle, steps);
            }
        }
        if ((repositoryId != null && repositoryId != 0) || (handle != null && handle.stopsHere())) return;
        projects(grant, copy, session, permissions.projects(), client, handle, steps);
    }

    static String missing(GitHubApp.Permissions permissions) {
        boolean projects = permissions.organization() && !permissions.projects();
        if (permissions.discussions() && !projects) return "";
        String permission = permissions.discussions()
                ? "organization Projects"
                : projects ? "Discussions and organization Projects" : "Discussions";
        return "Approve read access to " + permission + " for the GitHub App installation.";
    }

    private void discussions(
            SourceGrant grant,
            Copy copy,
            SyncTarget target,
            boolean allowed,
            HttpGraphQlClient client,
            @Nullable SyncExecutionHandle handle,
            @Nullable EventSteps steps) {
        if (target.unavailableSince() != null) return;
        try {
            var queries = new GitHubPlanningQueries(client, handle, target.repositoryNameWithOwner());
            var topics = allowed
                    ? queries.discussions(target.repositoryNameWithOwner(), target.nativeId())
                    : List.<GitHubPlanningQueries.Topic>of();
            commit(grant, steps, () -> repository.discussions(copy, target.nativeId(), topics));
        } catch (RuntimeException failure) {
            warn(handle, failure, "Couldn’t read Discussions in " + target.repositoryNameWithOwner() + ".");
        }
    }

    private void projects(
            SourceGrant grant,
            Copy copy,
            SyncSession session,
            boolean allowed,
            HttpGraphQlClient client,
            @Nullable SyncExecutionHandle handle,
            @Nullable EventSteps steps) {
        try {
            if (!allowed) {
                commit(grant, steps, () -> repository.projects(copy, List.of()));
                return;
            }
            var queries = new GitHubPlanningQueries(client, handle, null);
            var projects = queries.projects(session.accountLogin());
            if (projects.privateCount() > 0 && handle != null) {
                handle.reportWarnings(SyncProgress.of(
                        SyncPhase.ORGANIZATION,
                        "Skipped private GitHub Projects (" + projects.privateCount()
                                + "). The App can’t verify who can read them."));
            }
            var visible = projects.visible().stream()
                    .map(GitHubPlanningQueries::id)
                    .collect(Collectors.toCollection(HashSet::new));
            commit(
                    grant,
                    () -> steps == null || steps.claim("project-visibility"),
                    () -> repository.withdrawMissing(copy, visible));
            var selected = repository.selected(copy).stream()
                    .map(GitHubPlanningRepository.Member::node)
                    .collect(Collectors.toSet());
            try {
                var plans = queries.plans(projects, selected);
                commit(grant, steps, () -> repository.projects(copy, plans));
            } catch (GitHubPlanningQueries.ProjectUnavailable lost) {
                visible.remove(lost.project());
                commit(
                        grant,
                        () -> steps == null || steps.claim("project-withdrawal." + lost.project()),
                        () -> repository.withdrawMissing(copy, visible));
                throw lost;
            }
        } catch (RuntimeException failure) {
            warn(handle, failure, "Couldn’t read organization Projects. Check Projects access on GitHub.");
        }
    }

    private void commit(SourceGrant grant, @Nullable EventSteps steps, Runnable write) {
        commit(grant, () -> steps == null || steps.claimEvent(), write);
    }

    private void commit(SourceGrant grant, BooleanSupplier claimed, Runnable write) {
        writes.writeSettings(grant, () -> {
            if (!claimed.getAsBoolean()) return;
            if (locks.hold(grant.workspaceId(), grant.connection()).isEmpty())
                throw new ConnectionEndedException(grant.workspaceId());
            write.run();
        });
    }

    private static void warn(@Nullable SyncExecutionHandle handle, RuntimeException failure, String message) {
        rethrowIfStopped(failure);
        var throttle = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
        if (throttle != null) throw throttle;
        if (handle == null) throw failure;
        if (!handle.stopsHere()) handle.reportWarnings(SyncProgress.of(SyncPhase.ORGANIZATION, message));
    }
}
