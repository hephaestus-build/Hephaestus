package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAccounts.StoredAccount;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceNamespaceErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderLogin;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderPersonLookup;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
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
final class InstallationAccountPersonDataStore implements PersonDataCatalog.Store, HoldsWorkspaceRows {
    private final ObjectMapper mapper;
    private final List<ProviderPersonLookup> people;
    private final IdentityProviderLookup providers;
    private final WorkspaceNamespaceErasure workspaces;
    private final RecordedConnections sources;
    private final ConnectionAccounts connections;
    private final ConnectionsOfOrganization organization;
    private final ErasedNamespaces namespaces;

    @Override
    public String store() {
        return "installation_account";
    }

    @Override
    public List<String> dependentTables() {
        return List.of("connection");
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

    /**
     * Not a connection that the step recorded for the purge of its live workspace, which erases it then. Not one of a
     * workspace that is no person's either: the step leaves its namespace.
     */
    @Override
    public PersonDataSelection left(PersonScope person) {
        return new PersonDataSelection(select(person).rows().stream()
                .filter(row -> {
                    long workspaceId =
                            Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id")));
                    long connectionId =
                            Long.parseLong(Objects.requireNonNull(row.columns().get("id")));
                    return organization.in(workspaceId, () -> namespaces.isLeft(workspaceId, connectionId));
                })
                .toList());
    }

    private record OwnConnection(String id, String workspaceId) {}

    /**
     * The connections at the login's provider that a workspace of this person has, or had. The account ID that a token
     * connection stores decides, because a login can pass to another person. Without an ID, the login names the workspace.
     */
    private Stream<OwnConnection> installedOn(ProviderLogin account) {
        var provider = providers.findById(account.serverId()).orElseThrow();
        String kind = provider.type().name();
        String accountId = account.providerUserKey();
        var personal = Set.copyOf(workspaces.findPersonal(account.login()));
        return organization
                .collect(workspaceId -> {
                    var stored = connections.findStoredAccountIds(workspaceId, kind, provider.serverUrl());
                    boolean own = stored.isEmpty() ? personal.contains(workspaceId) : stored.contains(accountId);
                    if (!own) return List.<OwnConnection>of();
                    return sources.findAll(workspaceId).stream()
                            .filter(connection -> connection.kind().equals(IntegrationKind.of(provider.type()))
                                    && connection.server().equals(provider.server()))
                            .map(connection -> new OwnConnection(
                                    Long.toString(connection.connectionId()), Long.toString(workspaceId)))
                            .toList();
                })
                .stream();
    }

    @Override
    public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
        var selected = byWorkspace(selection);
        return organization.collect(selected.keySet(), workspaceId -> {
            var connectionIds = Objects.requireNonNull(selected.get(workspaceId));
            // Without the settings themselves, so a connection of another tool that this version cannot read stops no
            // export.
            Map<Long, String> accounts = connections.findStoredAccounts(workspaceId).stream()
                    .collect(Collectors.toMap(StoredAccount::getConnectionId, StoredAccount::getAccountId));
            return connections.findViewsByWorkspaceId(workspaceId).stream()
                    .filter(connection -> connectionIds.contains(connection.id()))
                    .<JsonNode>map(connection -> mapper.createObjectNode()
                            .put("id", connection.id())
                            .put("workspace_id", workspaceId)
                            .put("kind", connection.kind().name())
                            .put("display_name", connection.displayName())
                            .put("account_id", accounts.get(connection.id())))
                    .toList();
        });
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
        long erased = 0;
        for (var workspace : byWorkspace(selection).entrySet())
            erased += organization.in(
                    workspace.getKey(),
                    () -> namespaces.eraseSelected(new TreeMap<>(Map.of(workspace.getKey(), workspace.getValue()))));
        return erased;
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
