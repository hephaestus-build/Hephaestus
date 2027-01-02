package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.WorkspaceApps;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionProgress;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberConnections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What the admin pages read about the connections of a workspace. {@link ConnectionAdminService} changes them.
 * App availability takes a share lock on the workspace. PostgreSQL refuses it in a read-only transaction. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionCatalog {
    /** When none is connected, keep the pending erasure or the newest reconnect option. */
    private static final Comparator<SummaryRow> RECONNECT =
            Comparator.comparing((SummaryRow row) -> row.eraseAfter() != null).thenComparing(SummaryRow::createdAt);

    private final WorkspaceApps apps;
    private final ConnectionRepository connectionRepository;
    private final IntegrationCatalog tools;
    private final ConnectableKinds connectable;
    private final ConnectionErasures erasures;
    private final ConnectedRepositories repositories;
    private final EndingTokens endingTokens;
    private final ConnectionProgress progress;
    private final MemberConnections memberConnections;
    private final AccountSummaryQuery accounts;

    /**
     * What a workspace can connect. The rows still repeat the connection of each tool, for the pages that do not read
     * {@link #listForWorkspace} yet.
     */
    @Transactional
    public List<IntegrationCatalogEntryDTO> catalog(long workspaceId) {
        var rows = connectionRepository.findSummaryRows(workspaceId, tools.readableKinds());
        var entries = new ArrayList<IntegrationCatalogEntryDTO>();
        for (var kind : tools.connectableKinds().stream().sorted().toList()) {
            var same = rows.stream().filter(row -> row.kind().equals(kind)).toList();
            var active = same.stream().filter(ConnectionCatalog::live).toList();
            if (tools.severalConnections(kind)) {
                for (var row : same) entries.add(catalogEntry(workspaceId, kind, row, rows));
                if (same.isEmpty() || connectable.all().contains(kind))
                    entries.add(catalogEntry(workspaceId, kind, null, rows));
            } else if (!active.isEmpty()) {
                for (var row : active) entries.add(catalogEntry(workspaceId, kind, row, rows));
            } else {
                // The erasure of one account holds up no other account if each row names its connection.
                var offered = same.stream()
                        .filter(row -> !tools.storesDataByConnection(kind) || !erasures.isDue(row.eraseAfter()))
                        .max(RECONNECT);
                entries.add(catalogEntry(workspaceId, kind, offered.orElse(null), rows));
            }
        }
        return List.copyOf(entries);
    }

    private IntegrationCatalogEntryDTO catalogEntry(
            long workspaceId, IntegrationKind kind, @Nullable SummaryRow row, List<SummaryRow> rows) {
        boolean managed = row != null && row.managedAtProvider();
        boolean tokenEnds = row != null && tokenEnds(workspaceId, row);
        var noAction = noActionReason(workspaceId, kind, row, rows);
        return new IntegrationCatalogEntryDTO(
                kind,
                kind.displayName(),
                tools.scope(kind),
                tools.severalConnections(kind),
                nextAction(kind, row, noAction),
                noAction,
                row == null ? null : row.id(),
                row == null ? null : row.state(),
                managed,
                row != null && !managed && row.credentialPresent(),
                row == null ? null : problem(workspaceId, row.id(), kind, row.problem()),
                row == null ? null : disconnectEffects(row, tokenEnds),
                row == null ? null : row.eraseAfter(),
                row == null ? null : etag(row, tokenEnds),
                row == null
                        ? ProviderReference.Origin.of("offer:" + kind.name(), kind, null)
                                .tool(null, false)
                        : ConnectionSummaryDTO.reference(row.id(), row.config(), row.displayName(), row.state()));
    }

    private static boolean live(SummaryRow row) {
        return row.state() != ConnectionState.DISCONNECTED;
    }

    private static String etag(SummaryRow row, boolean tokenEnds) {
        return EntityTagPrecondition.format(EndingTokens.disconnectTag(row.lifecycleGeneration(), tokenEnds));
    }

    /** Also for a connection that its provider ended: an admin can erase its data before the date. */
    private @Nullable DisconnectEffectsDTO disconnectEffects(SummaryRow row, boolean tokenEnds) {
        boolean ended = row.state() == ConnectionState.DISCONNECTED;
        if (ended && row.eraseAfter() == null) return null;
        return erasures.effects(row.kind(), ended, row.managedAtProvider(), tokenEnds)
                .map(DisconnectEffectsDTO::from)
                .orElse(null);
    }

    private boolean tokenEnds(long workspaceId, SummaryRow row) {
        return row.state() == ConnectionState.ACTIVE
                && endingTokens.endsWith(workspaceId, row.id(), row.kind(), row.config());
    }

    /** @param rows every connection of the workspace */
    private @Nullable IntegrationNoActionReason noActionReason(
            long workspaceId, IntegrationKind kind, @Nullable SummaryRow row, List<SummaryRow> rows) {
        if (row != null && !live(row)) {
            var same = rows.stream().filter(other -> other.kind().equals(kind)).toList();
            if (!tools.severalConnections(kind) && same.stream().anyMatch(ConnectionCatalog::live))
                return IntegrationNoActionReason.OTHER_CONNECTED;
            // Data that names only the workspace is erased for every account, so its erasure holds up each of them.
            if (tools.storesDataByConnection(kind)
                    ? erasures.isDue(row.eraseAfter())
                    : same.stream().anyMatch(other -> erasures.isDue(other.eraseAfter())))
                return IntegrationNoActionReason.ERASING;
        }
        if (row != null && row.state() == ConnectionState.ACTIVE) {
            var app = row.config().oauthAppId();
            if (app != null && !apps.available(workspaceId, app)) return IntegrationNoActionReason.APP_UNAVAILABLE;
            // Source control still syncs its connection when an admin cannot connect it here any more.
            if (disabled(kind)) return IntegrationNoActionReason.NOT_ENABLED;
            if (row.pausedAt() != null) return IntegrationNoActionReason.PAUSED;
            boolean stopped =
                    row.problems().stream().anyMatch(problem -> problem.type().stopsSync());
            return stopped ? IntegrationNoActionReason.PROBLEM : null;
        }
        boolean source = kind.family() == IntegrationFamily.SCM;
        // The way back can need less than a new workspace: a token needs no app of the provider.
        if (source && row != null && connectable.reconnects(kind, row.managedAtProvider())) return null;
        if (!connectable.all().contains(kind)) return IntegrationNoActionReason.NOT_ENABLED;
        return null;
    }

    private IntegrationNextAction nextAction(
            IntegrationKind kind, @Nullable SummaryRow row, @Nullable IntegrationNoActionReason noAction) {
        if (noAction != null) return IntegrationNextAction.NONE;
        if (row != null && row.state() == ConnectionState.ACTIVE) return IntegrationNextAction.SYNC;
        return row != null && tools.severalConnections(kind)
                ? IntegrationNextAction.RECONNECT
                : IntegrationNextAction.CONNECT;
    }

    /** Every connection, also an ended one. */
    @Transactional
    public List<ConnectionDetailDTO> listForWorkspace(long workspaceId) {
        var rows = connectionRepository.findSummaryRows(workspaceId, tools.readableKinds());
        return details(workspaceId, rows, rows);
    }

    @Transactional
    public ConnectionDetailDTO read(long workspaceId, long id) {
        var rows = connectionRepository.findSummaryRows(workspaceId, tools.readableKinds());
        return details(workspaceId, rows.stream().filter(row -> row.id() == id).toList(), rows).stream()
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
    }

    private List<ConnectionDetailDTO> details(long workspaceId, List<SummaryRow> wanted, List<SummaryRow> rows) {
        var progressed = progress.of(
                workspaceId,
                wanted.stream()
                        .filter(row -> row.state() == ConnectionState.ACTIVE)
                        .map(row -> new ConnectionProgress.Source(
                                row.id(), row.kind().name(), row.config().providerAccountId()))
                        .toList());
        var memberConnectionIds = memberConnections.of(workspaceId);
        var admins = accounts.findAllByIds(wanted.stream()
                .map(SummaryRow::pausedBy)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        return wanted.stream()
                .map(row -> {
                    var noAction = noActionReason(workspaceId, row.kind(), row, rows);
                    boolean tokenEnds = tokenEnds(workspaceId, row);
                    boolean managed = row.managedAtProvider();
                    var read = progressed.get(row.id());
                    return ConnectionDetailDTO.from(
                            row,
                            nextAction(row.kind(), row, noAction),
                            noAction,
                            !managed && row.credentialPresent(),
                            problem(workspaceId, row.id(), row.kind(), row.problem()),
                            disconnectEffects(row, tokenEnds),
                            etag(row, tokenEnds),
                            ConnectionPauseDTO.from(row, admins),
                            read == null ? null : ConnectionProgressDTO.from(read),
                            (row.state() == ConnectionState.ACTIVE && row.kind().family() == IntegrationFamily.SCM)
                                    ? (Boolean) memberConnectionIds.contains(row.id())
                                    : null);
                })
                .toList();
    }

    private boolean disabled(IntegrationKind kind) {
        return kind.family() != IntegrationFamily.SCM && !connectable.all().contains(kind);
    }

    /** Project IDs can repeat across sources. Resolve them on the connection that reported the problem. */
    private @Nullable ConnectionProblemDTO problem(
            long workspaceId, long connectionId, IntegrationKind kind, @Nullable ConnectionProblem problem) {
        Set<Long> projects = problem == null ? Set.of() : problem.projectIds();
        return ConnectionProblemDTO.from(
                kind,
                problem,
                projects.isEmpty() ? List.of() : repositories.names(workspaceId, connectionId, projects),
                disabled(kind));
    }
}
