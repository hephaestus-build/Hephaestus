package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository.Node;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository.Reader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.ToolStoredRepositories.Monitored;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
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
    public List<Row> findConnected(long workspaceId, List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        var connected = items.nodes(workspaceId, ids).stream()
                .filter(node -> node.getConnectedServerId() != null)
                .toList();
        return join(connected).stream()
                .filter(row -> Objects.equals(
                        row.item().getConnectedServerId(), row.repository().serverId()))
                .toList();
    }

    /** A connection must import the item under the same parent and monitor its repository. */
    Map<Long, List<Long>> readers(long workspaceId, List<Row> rows) {
        var monitored = monitored(workspaceId).stream()
                .collect(Collectors.groupingBy(
                        Monitored::connectionId,
                        Collectors.mapping(monitor -> monitor.repository().id(), Collectors.toSet())));
        var byItem = rows.stream().collect(Collectors.toMap(row -> row.item().getId(), Function.identity()));
        return items.readers(workspaceId, List.copyOf(byItem.keySet())).stream()
                .filter(reader -> {
                    var row = byItem.get(reader.itemId());
                    return row != null
                            && row.item().getRootId() == reader.rootId()
                            && Objects.equals(row.item().getParentId(), reader.parentId())
                            && monitored
                                    .getOrDefault(reader.connectionId(), Set.of())
                                    .contains(row.repository().id());
                })
                .collect(Collectors.groupingBy(
                        Reader::itemId, Collectors.mapping(Reader::connectionId, Collectors.toList())));
    }

    /** The live issues and changes of the workspace among these rows. */
    List<Node> ofWork(long workspaceId, List<Long> sourceIds) {
        return sourceIds.isEmpty() ? List.of() : items.ofWork(workspaceId, sourceIds.toArray(Long[]::new));
    }

    /** Only the workspace that observed a deletion can withdraw its copy. */
    public List<Node> commented(long workspaceId, long workId) {
        return ofWork(workspaceId, List.of(workId));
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

    /** The row key is local to the type of work, so an issue and a review can have the same number. */
    private record Source(String kind, long id) {}

    private List<Row> join(List<Node> nodes) {
        if (nodes.isEmpty()) return List.of();
        var repositories = stored
                .repositories(
                        nodes.stream().map(Node::getRepositoryId).distinct().toList())
                .stream()
                .collect(Collectors.toMap(StoredRepository::id, Function.identity()));
        var servers = providers.requireByIds(
                repositories.values().stream().map(StoredRepository::serverId).collect(Collectors.toSet()));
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
            var provider = Objects.requireNonNull(servers.get(repository.serverId()));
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
