package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderLogin;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderPersonLookup;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceNamespaceErasure;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The connections of workspaces installed on the person's own provider account. Their login is the namespace of the
 * workspace's repositories, like a repository's {@code owner/name}, so it stays while the workspace exists, with the
 * provider's ID of the account that a token connection stores. Erasure removes both from a purged workspace
 * ({@link ErasedNamespaces}): at once when the workspace is already purged, and at its purge otherwise. A row key names
 * the connection and its workspace, so a connection deleted before the step still names the workspace to erase.
 */
@RequiredArgsConstructor
final class InstallationAccountPersonDataStore implements PersonDataContributor, HoldsWorkspaceRows {
    private final ObjectMapper mapper;
    private final List<ProviderPersonLookup> people;
    private final IdentityProviderLookup providers;
    private final WorkspaceNamespaceErasure workspaces;
    private final SourceConnections sources;
    private final ConnectionQueries connections;
    private final ConnectionRepository settings;
    private final ErasedNamespaces namespaces;

    @Override
    public String store() {
        return "installation_account";
    }

    @Override
    public int getOrder() {
        return 195;
    }

    @Override
    public PersonDataSelection select(PersonScope person) {
        return new PersonDataSelection(people.stream()
                .flatMap(provider -> provider.logins(person.userIds()).stream())
                .distinct()
                .flatMap(this::installedOn)
                .distinct()
                // An erasure compares its rows with the preview's in this order: the text order of the other stores.
                .sorted(Comparator.comparing(OwnConnection::id).thenComparing(OwnConnection::workspaceId))
                .map(row -> new PersonDataSelection.RowKey(Map.of("id", row.id(), "workspace_id", row.workspaceId())))
                .toList());
    }

    private record OwnConnection(String id, String workspaceId) {}

    /** The connections that a workspace with this login as its namespace has, or had, at the login's provider. */
    private Stream<OwnConnection> installedOn(ProviderLogin account) {
        var provider = providers.findById(account.providerId()).orElseThrow();
        return workspaces.findPersonal(account.login()).stream()
                .flatMap(workspaceId -> sources.findAll(workspaceId).stream()
                        .filter(connection -> connection.kind() == IntegrationKind.of(provider.type())
                                && connection.serverUrl().equals(provider.serverUrl()))
                        .map(connection -> new OwnConnection(
                                Long.toString(connection.connectionId()), Long.toString(workspaceId))));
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
                                .put("display_name", connection.displayName())
                                .put("account_id", accountId(workspaceId, connection.id())))));
        return List.copyOf(rows);
    }

    /** Reads the settings of the source connections only, so an unreadable one of another tool stops no export. */
    private @Nullable String accountId(long workspaceId, long connectionId) {
        return settings.findSourceConnectionsInAnyState(workspaceId, SourceConnectionReader.SOURCE_KINDS).stream()
                .filter(connection -> connection.id() == connectionId)
                .findFirst()
                .flatMap(connection -> Optional.ofNullable(connection.config().tokenAccountId()))
                .orElse(null);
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
