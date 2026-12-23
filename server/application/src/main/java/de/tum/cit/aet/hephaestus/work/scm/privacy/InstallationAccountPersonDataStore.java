package de.tum.cit.aet.hephaestus.work.scm.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The connections of workspaces installed on the person's own provider account. Their login is the namespace of the
 * workspace's repositories, like a repository's {@code owner/name}, so it stays while the workspace exists. Erasure
 * removes it from a purged workspace ({@link ErasedNamespaces}): at once when the workspace is already purged, and at
 * its purge otherwise. A row key names the connection and its workspace, so a connection deleted before the step still
 * names the workspace to erase.
 */
@RequiredArgsConstructor
final class InstallationAccountPersonDataStore implements PersonDataContributor, HoldsWorkspaceRows {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final SourceConnections sources;
    private final ConnectionQueries connections;
    private final ErasedNamespaces namespaces;

    @Override
    public String store() {
        return "installation_account";
    }

    @Override
    public int getOrder() {
        return 195;
    }

    private record OwnWorkspace(long id, String providerType, String serverUrl) {
        boolean isInstalledBy(SourceConnection connection) {
            return connection.kind().name().equals(providerType)
                    && connection.serverUrl().equals(serverUrl);
        }
    }

    private record OwnConnection(String id, String workspaceId) {}

    @Override
    public PersonDataSelection select(PersonScope person) {
        List<OwnWorkspace> own = jdbc.query(
                """
                SELECT DISTINCT w.id,p.type,p.server_url FROM "user" u
                JOIN identity_provider p ON p.id=u.provider_id
                JOIN workspace w ON w.account_type='USER' AND lower(w.account_login)=lower(u.login)
                WHERE u.id=ANY(:users)
                """,
                Map.of("users", new SqlArrayValue("bigint", person.userIds().toArray())),
                (rs, row) -> new OwnWorkspace(
                        rs.getLong(1),
                        Objects.requireNonNull(rs.getString(2)),
                        Objects.requireNonNull(rs.getString(3))));
        return new PersonDataSelection(own.stream()
                .flatMap(workspace -> sources.findAll(workspace.id()).stream()
                        .filter(workspace::isInstalledBy)
                        .map(connection -> new OwnConnection(
                                Long.toString(connection.connectionId()), Long.toString(workspace.id()))))
                // An erasure compares its rows with the preview's in this order: the text order of the other stores.
                .sorted(Comparator.comparing(OwnConnection::id).thenComparing(OwnConnection::workspaceId))
                .map(row -> new PersonDataSelection.RowKey(Map.of("id", row.id(), "workspace_id", row.workspaceId())))
                .toList());
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        List<JsonNode> rows = new ArrayList<>();
        byWorkspace(selection)
                .forEach((workspaceId, connectionIds) -> connections.findByWorkspaceId(workspaceId).stream()
                        .filter(connection -> connectionIds.contains(connection.id()))
                        .forEach(connection -> rows.add(mapper.createObjectNode()
                                .put("id", connection.id())
                                .put("workspace_id", workspaceId)
                                .put("kind", connection.kind().name())
                                .put("display_name", connection.displayName()))));
        return List.copyOf(rows);
    }

    /**
     * Erases the namespace of each selected workspace that is purged, and leaves the others to their purge. The upgrade
     * named the workspace in every unfinished request's keys whose connection still existed, so a key without it names
     * a connection that is gone, and nothing is left to erase through it.
     */
    @Override
    public void holdWorkspaceRows(PersonDataSelection selection, PersonScope frozenScope) {
        namespaces.holdWorkspaces(byWorkspace(selection).keySet());
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        return namespaces.eraseSelected(byWorkspace(selection));
    }

    private static SortedMap<Long, List<Long>> byWorkspace(PersonDataSelection selection) {
        SortedMap<Long, List<Long>> byWorkspace = new TreeMap<>();
        for (var row : selection.rows()) {
            String workspace = row.columns().get("workspace_id");
            if (workspace == null) continue;
            byWorkspace
                    .computeIfAbsent(Long.valueOf(workspace), id -> new ArrayList<>())
                    .add(Long.valueOf(Objects.requireNonNull(row.columns().get("id"))));
        }
        return byWorkspace;
    }
}
