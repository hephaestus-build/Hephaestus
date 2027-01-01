package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository.Node;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemQueryRepository.Reader;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.ToolStoredRepositories.Monitored;
import de.tum.cit.aet.hephaestus.work.scm.domain.workurl.ReviewedWorkUrls.WorkAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Joins items to the rows that their tools store. It says nothing about a reader. */
@Component
@RequiredArgsConstructor
public class ScmItemRows {
    private final ScmItemQueryRepository items;
    private final StoredWorkReader stored;
    private final IdentityProviderLookup providers;

    /** @param work null for a repository */
    public record Row(
            Node item,
            StoredRepository repository,
            IdentityProviderLookup.Provider provider,
            @Nullable StoredSource work) {}

    /**
     * The items whose rows still say the same as the index: the same tool and repository, and for a review the same
     * change. Any other item is absent. Removed items are in the answer.
     */
    List<Row> find(long workspaceId, List<Long> ids) {
        return ids.isEmpty() ? List.of() : join(items.nodes(workspaceId, ids));
    }

    /**
     * {@link #find} of the items whose connection is active and reads the server of their repository. It reads no stored
     * work of any other item.
     */
    List<Row> findConnected(long workspaceId, List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        var connected = items.nodes(workspaceId, ids).stream()
                .filter(node -> node.getConnectedProviderId() != null)
                .toList();
        return join(connected).stream()
                .filter(row -> Objects.equals(
                        row.item().getConnectedProviderId(), row.repository().providerId()))
                .toList();
    }

    /** The connections that read and monitor the repository of each row now, by the item of the repository. */
    Map<Long, List<Long>> readers(long workspaceId, List<Row> rows) {
        var monitored = monitored(workspaceId).stream()
                .collect(Collectors.groupingBy(
                        Monitored::connectionId,
                        Collectors.mapping(monitor -> monitor.repository().id(), Collectors.toSet())));
        var repositories = rows.stream()
                .collect(Collectors.toMap(
                        row -> row.item().getRootId(), row -> row.repository().id(), (one, same) -> one));
        return items.readers(workspaceId, List.copyOf(repositories.keySet())).stream()
                .filter(reader -> monitored
                        .getOrDefault(reader.connectionId(), Set.of())
                        .contains(repositories.get(reader.itemId())))
                .collect(Collectors.groupingBy(
                        Reader::itemId, Collectors.mapping(Reader::connectionId, Collectors.toList())));
    }

    /** The live issues and changes of the workspace among these rows. */
    List<Node> ofWork(long workspaceId, List<Long> sourceIds) {
        return sourceIds.isEmpty() ? List.of() : items.ofWork(workspaceId, sourceIds.toArray(Long[]::new));
    }

    /** The items of an issue or a change in each workspace, for something that happened to a comment on it. */
    public List<Node> commented(long workId) {
        return items.inEachWorkspace(workId);
    }

    /** The repositories that the workspace monitors at the path which the tool gives them now. */
    List<Monitored> monitored(long workspaceId) {
        return stored.monitored(workspaceId).stream()
                .filter(monitor -> monitor.path().equals(monitor.repository().path()))
                .toList();
    }

    /** The live repository items of the workspace. */
    List<Row> repositories(long workspaceId) {
        return join(items.repositories(workspaceId));
    }

    /** The live items at an address on the server, if the connection monitors their repository. */
    List<Node> atAddress(long workspaceId, long connectionId, String tool, String serverUrl, WorkAddress address) {
        var found = new ArrayList<Node>();
        for (var monitor : monitored(workspaceId)) {
            var repository = monitor.repository();
            if (monitor.connectionId() != connectionId || !repository.path().equals(address.repositoryName())) continue;
            var provider = providers.findById(repository.providerId()).orElse(null);
            if (provider == null
                    || !provider.type().name().equals(tool)
                    || !provider.serverUrl().equals(serverUrl)) continue;
            stored
                    .numbered(repository.id(), address.kind(), address.number())
                    .map(id -> ofWork(workspaceId, List.of(id)))
                    .orElse(List.of())
                    .stream()
                    .filter(item -> item.getKind().equals(address.kind().value())
                            && tool.equals(item.getTool())
                            && item.getConnectionId() != null
                            && item.getRepositoryId() == repository.id()
                            && !item.getRootRemoved())
                    .forEach(found::add);
        }
        return found;
    }

    /** Both, because a review from an earlier release can have the id of an issue or a change. */
    private record Source(String kind, long id) {}

    private List<Row> join(List<Node> nodes) {
        if (nodes.isEmpty()) return List.of();
        var repositories = stored
                .repositories(
                        nodes.stream().map(Node::getRepositoryId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(StoredRepository::id, Function.identity()));
        var servers = providers.requireByIds(
                repositories.values().stream().map(StoredRepository::providerId).collect(Collectors.toSet()));
        var works =
                stored
                        .sources(nodes.stream()
                                .filter(node -> !isRepository(node))
                                .map(Node::getRowId)
                                .toList())
                        .stream()
                        .collect(Collectors.toMap(
                                work -> new Source(work.kind().value(), work.id()), Function.identity()));
        var rows = new ArrayList<Row>();
        for (var node : nodes) {
            var repository = repositories.get(node.getRepositoryId());
            if (repository == null) continue;
            var provider = Objects.requireNonNull(servers.get(repository.providerId()));
            if (!provider.type().name().equals(node.getTool())) continue;
            var work = isRepository(node) ? null : works.get(new Source(node.getKind(), node.getRowId()));
            if (isRepository(node) || (work != null && matches(node, work)))
                rows.add(new Row(node, repository, provider, work));
        }
        return rows;
    }

    private static boolean matches(Node node, StoredSource work) {
        if (work.repositoryId() != node.getRepositoryId()) return false;
        return !work.kind().equals(ScmItemEvents.PULL_REQUEST_REVIEW)
                || (ScmItemEvents.PULL_REQUEST.value().equals(node.getHolderKind())
                        && Objects.equals(work.changeId(), node.getHolderRowId()));
    }

    private static boolean isRepository(Node node) {
        return new ItemKind(node.getKind()).isRepository();
    }
}
