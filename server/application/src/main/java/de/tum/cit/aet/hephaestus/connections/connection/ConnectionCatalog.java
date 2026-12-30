package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What the admin pages read about the connections of a workspace. {@link ConnectionAdminService} changes them. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionCatalog {
    /** When none is connected, keep the pending erasure or the newest reconnect option. */
    private static final Comparator<SummaryRow> RECONNECT =
            Comparator.comparing((SummaryRow row) -> row.eraseAfter() != null).thenComparing(SummaryRow::createdAt);

    private final ConnectionRepository connectionRepository;
    private final IntegrationCatalog tools;
    private final ConnectableKinds connectable;
    private final ConnectionErasures erasures;
    private final ConnectedRepositories repositories;
    private final EndingTokens endingTokens;

    @Transactional(readOnly = true)
    public List<IntegrationCatalogEntryDTO> catalog(long workspaceId) {
        var rows = connectionRepository.findSummaryRows(workspaceId, tools.readableKinds());
        var entries = new ArrayList<IntegrationCatalogEntryDTO>();
        for (var kind : tools.connectableKinds().stream().sorted().toList()) {
            var same = rows.stream().filter(row -> row.kind().equals(kind)).toList();
            var active = same.stream()
                    .filter(row -> row.state() != ConnectionState.DISCONNECTED)
                    .toList();
            boolean erasing = isErasing(kind.family(), rows);
            if (kind.family() == IntegrationFamily.SCM) {
                for (var row : same) entries.add(catalogEntry(workspaceId, kind, row, erasing));
                if (same.isEmpty() || (connectable.all().contains(kind) && !erasing)) {
                    entries.add(catalogEntry(workspaceId, kind, null, erasing));
                }
            } else if (!active.isEmpty()) {
                for (var row : active) entries.add(catalogEntry(workspaceId, kind, row, erasing));
            } else {
                entries.add(catalogEntry(
                        workspaceId, kind, same.stream().max(RECONNECT).orElse(null), erasing));
            }
        }
        return List.copyOf(entries);
    }

    /**
     * Whether an ended connection of the family still waits for an erasure that is due. The owners erase by family, so
     * until then no tool of the family can be connected.
     */
    private boolean isErasing(IntegrationFamily family, List<SummaryRow> rows) {
        var ofFamily =
                rows.stream().filter(row -> row.kind().family() == family).toList();
        return ofFamily.stream().noneMatch(row -> row.state() == ConnectionState.ACTIVE)
                && ofFamily.stream().anyMatch(row -> erasures.isDue(row.eraseAfter()));
    }

    private IntegrationCatalogEntryDTO catalogEntry(
            long workspaceId, IntegrationKind kind, @Nullable SummaryRow row, boolean erasing) {
        boolean managed = row != null && row.managedAtProvider();
        boolean tokenEnds = row != null && tokenEnds(row);
        var noAction = erasing ? IntegrationNoActionReason.ERASING : noActionReason(kind, row);
        return new IntegrationCatalogEntryDTO(
                kind,
                kind.displayName(),
                tools.scope(kind),
                noAction == null ? nextAction(kind, row) : IntegrationNextAction.NONE,
                noAction,
                row == null ? null : row.id(),
                row == null ? null : row.state(),
                managed,
                row != null && !managed && row.credentialPresent(),
                row == null ? null : problem(workspaceId, row.id(), kind, row.problem()),
                row == null ? null : disconnectEffects(row, tokenEnds),
                row == null ? null : row.eraseAfter(),
                row == null
                        ? null
                        : EntityTagPrecondition.format(
                                EndingTokens.disconnectTag(row.lifecycleGeneration(), tokenEnds)),
                row == null
                        ? ProviderReference.Origin.of("offer:" + kind.name(), kind, null)
                                .tool(null, false)
                        : ConnectionSummaryDTO.reference(row.id(), row.config(), row.displayName(), row.state()));
    }

    /** Also for a connection that its provider ended: an admin can erase its data before the date. */
    private @Nullable DisconnectEffectsDTO disconnectEffects(SummaryRow row, boolean tokenEnds) {
        boolean ended = row.state() == ConnectionState.DISCONNECTED;
        if (ended && row.eraseAfter() == null) return null;
        return erasures.effects(row.kind(), ended, row.managedAtProvider(), tokenEnds)
                .map(DisconnectEffectsDTO::from)
                .orElse(null);
    }

    private boolean tokenEnds(SummaryRow row) {
        return row.state() == ConnectionState.ACTIVE && endingTokens.endsWith(row.id(), row.kind(), row.config());
    }

    private @Nullable IntegrationNoActionReason noActionReason(IntegrationKind kind, @Nullable SummaryRow row) {
        if (row != null && row.state() == ConnectionState.ACTIVE) {
            // Source control still syncs its connection when an admin cannot connect it here any more.
            if (disabled(kind)) return IntegrationNoActionReason.NOT_ENABLED;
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

    private static IntegrationNextAction nextAction(IntegrationKind kind, @Nullable SummaryRow row) {
        if (row != null && row.state() == ConnectionState.ACTIVE) return IntegrationNextAction.SYNC;
        return row != null && kind.family() == IntegrationFamily.SCM
                ? IntegrationNextAction.RECONNECT
                : IntegrationNextAction.CONNECT;
    }

    @Transactional(readOnly = true)
    public List<ConnectionSummaryDTO> listForWorkspace(long workspaceId) {
        return connectionRepository.findSummaryRows(workspaceId, tools.readableKinds()).stream()
                .map(row -> ConnectionSummaryDTO.from(
                        row, tokenEnds(row), problem(workspaceId, row.id(), row.kind(), row.problem())))
                .toList();
    }

    @Transactional(readOnly = true)
    public ConnectionDetailDTO read(long workspaceId, long id) {
        Connection connection = connectionRepository
                .findByIdAndWorkspaceId(id, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
        boolean tokenEnds = connection.getState() == ConnectionState.ACTIVE
                && endingTokens.endsWith(id, connection.getKind(), connection.getConfig());
        return ConnectionDetailDTO.from(
                connection, tokenEnds, problem(workspaceId, id, connection.getKind(), connection.problem()));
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
