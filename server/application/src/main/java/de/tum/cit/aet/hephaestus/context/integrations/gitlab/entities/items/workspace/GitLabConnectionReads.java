package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ConnectedProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission.ConnectionRead;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunFence;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** What the active connection of a workspace lets {@link GitLabProjectAdmission} read. */
@Component
@RequiredArgsConstructor
class GitLabConnectionReads {
    private final ActiveGitLabStops stops;
    private final ConnectedProjectRepository connected;

    Optional<ConnectionRead> capture(
            long workspaceId,
            IdentityProviderLookup.Provider provider,
            boolean discovery,
            @Nullable Long connectionId) {
        if (provider.type() != IdentityProviderType.GITLAB) return Optional.empty();
        var target = connectionId != null ? connectionId : WorkReadTarget.connectionId(workspaceId);
        if (target != null) WorkReadTarget.requireTarget(workspaceId, target);
        var stopped = (target == null
                        ? stops.findForServer(workspaceId, provider.serverUrl())
                        : stops.find(workspaceId, target))
                .filter(current -> ScmOrigin.of(current.serverUrl()).equals(ScmOrigin.of(provider.serverUrl())));
        if (stopped.isEmpty()) return Optional.empty();
        SyncRunFence.requireSource(workspaceId, stopped.get().fencingToken());
        Map<String, Set<Long>> original = new HashMap<>();
        if (discovery) {
            for (var monitor : connected.findAllByWorkspaceIdAndConnectionId(
                    workspaceId, stopped.get().connectionId())) {
                String key = "id:" + monitor.getNativeId();
                original.computeIfAbsent(key, ignored -> new HashSet<>()).add(monitor.getId());
            }
        }
        return stopped.flatMap(connection -> Optional.ofNullable(connection.accountPath())
                .map(group -> new ConnectionRead(
                        connection.fencingToken(),
                        workspaceId,
                        provider.id(),
                        provider.serverUrl(),
                        group,
                        original.entrySet().stream()
                                .collect(Collectors.toUnmodifiableMap(
                                        Map.Entry::getKey, entry -> Set.copyOf(entry.getValue()))))));
    }

    /** {@code start} with the token of now. Empty after a disconnect or a reconnect. */
    Optional<ConnectionRead> now(ConnectionRead start) {
        var began = start.fencingToken();
        return stops.find(start.workspaceId(), start.connectionId())
                .map(ActiveGitLabStops.StoppedProjects::fencingToken)
                .filter(token -> token.connectionId() == began.connectionId()
                        && token.lifecycleGeneration() == began.lifecycleGeneration())
                .map(token -> new ConnectionRead(
                        token,
                        start.workspaceId(),
                        start.serverId(),
                        start.serverUrl(),
                        start.groupPath(),
                        start.originalMonitors()));
    }

    boolean allowed(ConnectionRead read, long nativeId, String path, String serverUrl) {
        return stops.find(read.workspaceId(), read.connectionId())
                        .filter(current -> current.connectionId() == read.connectionId())
                        .filter(current -> ScmOrigin.of(current.serverUrl()).equals(ScmOrigin.of(serverUrl)))
                        .filter(current -> !current.excludes(nativeId))
                        .filter(current -> read.groupPath().equals(current.accountPath()))
                        .isPresent()
                && contains(read.groupPath(), path);
    }

    /** Whether {@code path} lies below {@code group}. GitLab paths compare case-insensitively. */
    static boolean contains(String group, String path) {
        String root = group.toLowerCase(Locale.ROOT);
        String candidate = path.toLowerCase(Locale.ROOT);
        return candidate.startsWith(root + "/");
    }
}
