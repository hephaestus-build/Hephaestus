package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolRepositories.Reach;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The monitored repositories of all source-control tools: every method joins what {@link ToolRepositories} answer. */
@Component
@RequiredArgsConstructor
public class RepositoryMonitors {
    private final List<ToolRepositories> tools;

    public List<RepositoryMonitor> ofWorkspace(long workspaceId) {
        return all(tool -> tool.ofWorkspace(workspaceId)).toList();
    }

    public List<MonitoredRepository> repositories(long workspaceId) {
        return all(tool -> tool.repositories(workspaceId)).toList();
    }

    public List<RepositoryMonitor> ofSource(long workspaceId, long connectionId) {
        return all(tool -> tool.ofSource(workspaceId, connectionId)).toList();
    }

    public Optional<RepositoryMonitor> find(long monitorId) {
        return first(tool -> tool.find(monitorId));
    }

    public Optional<RepositoryMonitor> find(long workspaceId, long connectionId, long nativeId) {
        return first(tool -> tool.find(workspaceId, connectionId, nativeId));
    }

    public Optional<RepositoryMonitor> findAt(long workspaceId, long connectionId, String path) {
        return first(tool -> tool.findAt(workspaceId, connectionId, path));
    }

    /** In id order. */
    public List<Long> workspacesMonitoring(long serverId, long nativeId) {
        return ids(tool -> tool.workspacesMonitoring(serverId, nativeId));
    }

    /** In id order. */
    public List<Long> workspacesMonitoringPath(String path) {
        return ids(tool -> tool.workspacesMonitoringPath(path));
    }

    public long countForRepository(long repositoryId) {
        return tools.stream()
                .mapToLong(tool -> tool.countForRepository(repositoryId))
                .sum();
    }

    public List<Long> repositoryIds(long monitorId) {
        return ids(tool -> tool.repositoryIds(monitorId));
    }

    public List<Long> removalRepositoryIds(long monitorId) {
        return ids(tool -> tool.removalRepositoryIds(monitorId));
    }

    public List<Long> removalRepositoryIds(long workspaceId, @Nullable Long connectionId) {
        return ids(tool -> tool.removalRepositoryIds(workspaceId, connectionId));
    }

    /** @throws EntityNotFoundException if the workspace has no such connection to a source-control tool */
    public RepositoryMonitor add(long workspaceId, long connectionId, String path, long nativeId) {
        return first(tool -> tool.add(workspaceId, connectionId, path, nativeId))
                .orElseThrow(() -> new EntityNotFoundException("Repository source", connectionId));
    }

    public void rename(long workspaceId, long monitorId, String path) {
        if (tools.stream().noneMatch(tool -> tool.rename(workspaceId, monitorId, path)))
            throw new EntityNotFoundException("Repository monitor", monitorId);
    }

    public void remove(long workspaceId, long monitorId) {
        tools.forEach(tool -> tool.remove(workspaceId, monitorId));
    }

    public void clear(long workspaceId, @Nullable Long connectionId) {
        tools.forEach(tool -> tool.clear(workspaceId, connectionId));
    }

    /** @see ToolRepositories#claimForDeletion */
    public boolean claimForDeletion(long repositoryId) {
        return tools.stream().anyMatch(tool -> tool.claimForDeletion(repositoryId));
    }

    public void delete(long repositoryId) {
        tools.forEach(tool -> tool.delete(repositoryId));
    }

    public List<Reach> reachedBySeveral(long workspaceId) {
        return all(tool -> tool.reachedBySeveral(workspaceId)).toList();
    }

    public void chooseToAct(long workspaceId, long repositoryId, @Nullable Long connectionId) {
        tools.forEach(tool -> tool.chooseToAct(workspaceId, repositoryId, connectionId));
    }

    public void patchGeneratedPaths(long workspaceId, Map<Long, List<String>> paths) {
        tools.forEach(tool -> tool.patchGeneratedPaths(workspaceId, paths));
    }

    private <T> Stream<T> all(Function<ToolRepositories, List<T>> question) {
        return tools.stream().flatMap(tool -> question.apply(tool).stream());
    }

    private List<Long> ids(Function<ToolRepositories, List<Long>> question) {
        return all(question).distinct().sorted().toList();
    }

    private <T> Optional<T> first(Function<ToolRepositories, Optional<T>> question) {
        return tools.stream().flatMap(tool -> question.apply(tool).stream()).findFirst();
    }
}
