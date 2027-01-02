package de.tum.cit.aet.hephaestus.context.access;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblems;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSources;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSources.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Reader;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Shared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Grants;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAiChoices;
import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class ConnectionReaders implements ItemReaders {
    private final ConnectionSources connections;
    private final IntegrationCatalog catalog;
    private final ObjectProvider<Integration<?, ?, ?, ?>> integrations;
    private final AccountIdentityQuery accounts;
    private final Workspaces workspaces;
    private final StandingWorkspaceAccess access;
    private final Members members;
    private final Clock clock;
    private final PersonAiChoices choices;

    @Override
    public Map<String, Integration.Read<?>> installed() {
        return integrations.stream().collect(Collectors.toUnmodifiableMap(Integration::provider, Integration::read));
    }

    @Override
    public Map<Long, String> active(long workspaceId) {
        return connections.findActiveOrNamed(workspaceId, null).stream()
                .filter(this::usable)
                .collect(Collectors.toUnmodifiableMap(
                        SourceConnectionRow::id, row -> row.kind().path()));
    }

    @Override
    public Map<Long, String> away(long workspaceId, URI address) {
        return connections.findActiveOrNamed(workspaceId, null).stream()
                .filter(row -> installed(row) && stopped(row))
                .filter(row -> row.config()
                        .linkOrigin(row.kind())
                        .filter(origin -> PartReads.sameOrigin(URI.create(origin), address))
                        .isPresent())
                .collect(Collectors.toUnmodifiableMap(
                        SourceConnectionRow::id, row -> row.kind().path()));
    }

    @Override
    public Authorized bind(long workspaceId, long connectionId, long accountId, Purpose purpose) {
        return reader(workspaceId, connectionId, accountId, purpose, Optional.empty());
    }

    @Override
    public Map<Long, Address> matches(long workspaceId, URI link) {
        var rows = connections.findActiveOrNamed(workspaceId, null).stream()
                .filter(this::usable)
                .toList();
        if (rows.isEmpty()) return Map.of();
        var space = workspaces.find(workspaceId);
        var result = new HashMap<Long, Address>();
        for (var row : rows) {
            String provider = row.kind().path();
            try {
                var grants = grants(workspaceId, row.id(), 0, Purpose.WORK, provider, () -> space, () -> row);
                new PartReads<>(integration(provider), grants, Purpose.WORK.name(), choices)
                        .match(link)
                        .ifPresent(address -> result.put(row.id(), address));
            } catch (SecurityException ignored) {
                // A connection that this workspace cannot read gives no address.
            }
        }
        return Map.copyOf(result);
    }

    private PartReads<?> reader(
            long workspaceId, long connectionId, long accountId, Purpose purpose, Optional<Shared> shared) {
        var provider = current(workspaceId, connectionId).kind().path();
        return new PartReads<>(
                integration(provider),
                grants(workspaceId, connectionId, accountId, purpose, provider),
                purpose.name(),
                choices,
                shared);
    }

    @Override
    public Authorized personal(long workspaceId, long accountId) {
        for (var row : connections.findActiveOrNamed(workspaceId, null)) {
            if (!usable(row)) continue;
            try {
                var bound = bind(workspaceId, row.id(), accountId, Purpose.PERSONAL);
                if (!bound.kinds().isEmpty()) return bound;
            } catch (SecurityException ignored) {
                // A missing grant for this connection does not prevent reading another one.
            }
        }
        throw new SecurityException();
    }

    @Override
    public Destination review(long workspaceId, long connectionId, String kind, String item, String revision) {
        var origin = reader(workspaceId, connectionId, 0, Purpose.REVIEW, Optional.empty());
        var destination = origin.reviewDestination(kind, item, revision);
        return new Destination(
                reader(workspaceId, connectionId, 0, Purpose.REVIEW, Optional.of(sharing(origin, destination, this))),
                destination);
    }

    @Override
    public Destination shared(long workspaceId, long connectionId, String kind, String item) {
        var origin = reader(workspaceId, connectionId, 0, Purpose.SHARED, Optional.empty());
        var destination = origin.destination(kind, item);
        return new Destination(
                reader(workspaceId, connectionId, 0, Purpose.SHARED, Optional.of(sharing(origin, destination, this))),
                destination);
    }

    @Override
    public Authorized shared(long workspaceId, long connectionId, Address destination) {
        var origin = reader(workspaceId, connectionId, 0, Purpose.SHARED, Optional.empty());
        return reader(workspaceId, connectionId, 0, Purpose.SHARED, Optional.of(sharing(origin, destination, this)));
    }

    static Shared sharing(PartReads<?> origin, Address destination, ItemReaders readers) {
        return (connection, address, projection, workspace, members) -> {
            if (connection == origin.connectionId() && origin.visibleToItemReaders(destination, address, projection))
                return true;
            if (!(workspace || members)) return false;
            var audience = origin.audience(destination);
            if (audience.isEmpty()) return false;
            for (long account : audience.get()) {
                var member = readers.bind(origin.workspaceId(), connection, account, Purpose.VIEW);
                if (!member.visibility(address).equals(Optional.of(projection))) return false;
            }
            return audience.equals(origin.audience(destination));
        };
    }

    @Override
    public List<Authorized> linked(Authorized source) {
        var result = new ArrayList<Authorized>();
        var purpose = Purpose.valueOf(source.purpose());
        for (var row : connections.findActiveOrNamed(source.workspaceId(), null)) {
            if (!usable(row)) continue;
            try {
                result.add(reader(source.workspaceId(), row.id(), source.accountId(), purpose, source.shared()));
            } catch (SecurityException ignored) {
                // Inaccessible connections reveal neither their origin nor the items that they contain.
            }
        }
        return List.copyOf(result);
    }

    @Override
    public Matches find(long workspaceId, String provider, long accountId, Purpose purpose, Find query) {
        var installed = connections.findActiveOrNamed(workspaceId, null).stream()
                .filter(row -> row.kind().path().equals(provider) && installed(row))
                .toList();
        // A tool that the workspace does not use has nothing to find. Only a tool that it uses can be away.
        if (installed.isEmpty())
            return new Matches(List.of(), Optional.empty(), Optional.empty(), Optional.of("no connection"));
        var readers = installed.stream()
                .filter(row -> !stopped(row))
                .map(row -> grants(workspaceId, row.id(), accountId, purpose, provider))
                .toList();
        return PartReads.find(integration(provider), readers, purpose.name(), choices, query);
    }

    private Integration<?, ?, ?, ?> integration(String provider) {
        return ConnectionSources.unique(integrations.stream()
                        .filter(value -> value.connect().provider().equals(provider))
                        .toList())
                .orElseThrow(SecurityException::new);
    }

    private boolean usable(SourceConnectionRow row) {
        return installed(row) && !stopped(row);
    }

    private boolean installed(SourceConnectionRow row) {
        return row.state() == ConnectionState.ACTIVE
                && row.kind().equals(row.config().kind())
                && catalog.turnedOn(row.kind());
    }

    private static boolean stopped(SourceConnectionRow row) {
        if (row.pausedAt() != null) return true;
        return ConnectionProblems.of(new ConnectionProblems.Facts(
                        row.state(), row.config().credentialUse(), row.rotationFailedAt(), row.reported()))
                .stream()
                .anyMatch(problem -> problem.type().stopsSync());
    }

    private SourceConnectionRow current(long workspace, long connection) {
        return ConnectionSources.unique(connections.findActiveOrNamed(workspace, connection))
                .filter(row -> row.id() == connection && usable(row))
                .orElseThrow(SecurityException::new);
    }

    private void checkAudience(Optional<WorkspaceFacts> found, long workspace, long account, Purpose purpose) {
        var space = found.orElseThrow(SecurityException::new);
        if (!space.active() || account < 0) throw new SecurityException();
        if (account == 0) {
            if (space.personal() || purpose == Purpose.PERSONAL || purpose == Purpose.VIEW || purpose == Purpose.CASE)
                throw new SecurityException();
        } else if (purpose == Purpose.SHARED
                || purpose == Purpose.WORK
                || (space.personal()
                        ? !workspaces.personalId(account).equals(Optional.of(workspace))
                        : !access.isMember(workspace, account))) throw new SecurityException();
        if (purpose == Purpose.CASE && !access.mayAdminister(workspace, account)) throw new SecurityException();
        if (purpose == Purpose.VIEW || purpose == Purpose.WORK) return;
        Members.Audience audience = account == 0 ? new Members.Nobody() : new Members.People(Set.of(account));
        var use = purpose == Purpose.PERSONAL ? ServingUse.PERSONAL_QUESTION : ServingUse.STARTED_REVIEW;
        if (!(members.mayServe(new Members.Work(workspace, audience, use, clock.instant()))
                instanceof ServingAnswer.Go)) throw new SecurityException();
    }

    private Grants grants(long workspace, long connection, long account, Purpose purpose, String provider) {
        return grants(
                workspace,
                connection,
                account,
                purpose,
                provider,
                () -> workspaces.find(workspace),
                () -> current(workspace, connection));
    }

    /**
     * @param space the workspace, as each check must see it
     * @param current the usable row of this connection, as each check must see it
     */
    private Grants grants(
            long workspace,
            long connection,
            long account,
            Purpose purpose,
            String provider,
            Supplier<Optional<WorkspaceFacts>> space,
            Supplier<SourceConnectionRow> current) {
        return new Grants() {
            @Override
            public Reader check(Request request) {
                checkAudience(space.get(), workspace, account, purpose);
                var row = current.get();
                if (!row.kind().path().equals(provider)) throw new SecurityException();
                var origin = row.config().linkOrigin(row.kind()).orElseThrow(SecurityException::new);
                return new Reader(
                        workspace,
                        connection,
                        account,
                        origin,
                        new ConnectionVersion(row.lifecycleGeneration(), row.credentialsGeneration()),
                        subjects(row, account));
            }

            @Override
            public Optional<Set<String>> liveRestriction(Reader reader, Request request) {
                return Optional.empty();
            }
        };
    }

    private Set<String> subjects(SourceConnectionRow row, long account) {
        var type = row.kind().providerType();
        if (account == 0 || type == null || row.serverId() == null) return Set.of();
        var team = row.config()
                .accountLink()
                .map(ConnectionConfig.AccountLink::teamId)
                .orElse("");
        return accounts.activeLinksForAccount(account).stream()
                .filter(link -> link.serverId().equals(row.serverId()) && team.equals(link.providerTeamId()))
                .map(AccountIdentityQuery.IdentityView::providerUserKey)
                .collect(Collectors.toUnmodifiableSet());
    }
}
