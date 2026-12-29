package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SummaryRow;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BinaryOperator;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What the admin pages read about the connections of a workspace. {@link ConnectionAdminService} changes them. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConnectionCatalog {
    /**
     * Which connection of a tool the catalog shows: the active one, then one whose data waits for its erasure, then the
     * newest. A reconnect keeps the row, so the age of a row does not say which one ended last.
     */
    private static final Comparator<SummaryRow> SHOWN_FIRST = Comparator.comparing(
                    (SummaryRow row) -> row.state() == ConnectionState.ACTIVE)
            .thenComparing(row -> row.eraseAfter() != null)
            .thenComparing(SummaryRow::createdAt);

    private final ConnectionRepository connectionRepository;
    private final IntegrationCatalog tools;
    private final ConnectableKinds connectable;
    private final ConnectionErasures erasures;
    private final ConnectedRepositories repositories;
    private final EndingTokens endingTokens;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<IntegrationCatalogEntryDTO> catalog(long workspaceId) {
        var selected = new EnumMap<IntegrationKind, SummaryRow>(IntegrationKind.class);
        var rows = connectionRepository.findSummaryRows(workspaceId, tools.readableKinds());
        for (var row : rows) {
            selected.merge(row.kind(), row, BinaryOperator.maxBy(SHOWN_FIRST));
        }
        // Only a live SCM binding rules out setting up another SCM.
        var scm = selected.values().stream()
                .filter(row ->
                        row.kind().family() == IntegrationFamily.SCM && row.state() != ConnectionState.DISCONNECTED)
                .map(SummaryRow::kind)
                .findFirst()
                .orElse(null);
        return tools.connectableKinds().stream()
                .filter(kind -> scm == null || kind.family() != IntegrationFamily.SCM || kind == scm)
                .sorted()
                .map(kind -> catalogEntry(workspaceId, kind, selected.get(kind), isErasing(kind.family(), rows)))
                .toList();
    }

    @Transactional(readOnly = true)
    @WorkspaceAgnostic("An instance admin reads integration state without accessing workspace content")
    public Map<Long, List<AdminIntegrationHealthDTO>> adminHealth(Collection<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return Map.of();
        var byWorkspace = new LinkedHashMap<Long, EnumMap<IntegrationKind, ConnectionRepository.AdminHealthRow>>();
        for (var row : connectionRepository.findAdminHealthRows(workspaceIds, tools.readableKinds(), clock.instant())) {
            byWorkspace
                    .computeIfAbsent(row.workspaceId(), ignored -> new EnumMap<>(IntegrationKind.class))
                    .merge(
                            row.kind(),
                            row,
                            (previous, next) ->
                                    next.state() == ConnectionState.ACTIVE || previous.state() != ConnectionState.ACTIVE
                                            ? next
                                            : previous);
        }
        var result = new LinkedHashMap<Long, List<AdminIntegrationHealthDTO>>();
        byWorkspace.forEach((workspaceId, rows) -> result.put(
                workspaceId,
                rows.values().stream()
                        .map(row -> {
                            var facts = new ConnectionProblems.Facts(
                                    row.state(), row.config().credentialUse(), row.rotationFailedAt(), row.reported());
                            var problems = ConnectionProblems.of(facts).stream()
                                    .map(ConnectionProblem::type)
                                    .toList();
                            boolean refused = problems.stream().anyMatch(ConnectionCatalog::isRefusal)
                                    || row.reported().containsKey(ConnectionProblemType.CREDENTIAL_REFUSED);
                            var refusedSince = row.reported().entrySet().stream()
                                    .filter(report -> isRefusal(report.getKey()))
                                    .map(report -> report.getValue().since())
                                    .filter(Objects::nonNull)
                                    .min(Instant::compareTo)
                                    .orElse(null);
                            return new AdminIntegrationHealthDTO(
                                    row.kind(), row.state(), problems, refused, refusedSince);
                        })
                        .toList()));
        return result;
    }

    private static boolean isRefusal(ConnectionProblemType problem) {
        return problem == ConnectionProblemType.CREDENTIAL_REFUSED
                || problem == ConnectionProblemType.PROVIDER_REFUSED
                || problem == ConnectionProblemType.PROVIDER_SUSPENDED;
    }

    public record AdminIntegrationHealthDTO(
            @NonNull IntegrationKind kind,
            @NonNull ConnectionState state,
            @NonNull List<ConnectionProblemType> problems,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean refused,

            @Nullable Instant refusedSince) {}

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
                row == null ? null : problem(workspaceId, row.problem()),
                row == null ? null : disconnectEffects(row, tokenEnds),
                row == null ? null : row.eraseAfter(),
                row == null
                        ? null
                        : EntityTagPrecondition.format(
                                EndingTokens.disconnectTag(row.lifecycleGeneration(), tokenEnds)));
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
        boolean offered = connectable.all().contains(kind);
        if (row != null && row.state() == ConnectionState.ACTIVE) {
            // Source control still syncs its connection when an admin cannot connect it here any more.
            if (!offered && kind.family() != IntegrationFamily.SCM) return IntegrationNoActionReason.NOT_ENABLED;
            boolean stopped =
                    row.problems().stream().anyMatch(problem -> problem.type().stopsSync());
            return stopped ? IntegrationNoActionReason.PROBLEM : null;
        }
        boolean source = kind.family() == IntegrationFamily.SCM;
        // The way back can need less than a new workspace: a token needs no app of the provider.
        if (source && row != null && connectable.reconnects(kind, row.managedAtProvider())) return null;
        if (!offered) return IntegrationNoActionReason.NOT_ENABLED;
        return source ? IntegrationNoActionReason.CHOSEN_WITH_WORKSPACE : null;
    }

    private static IntegrationNextAction nextAction(IntegrationKind kind, @Nullable SummaryRow row) {
        if (row != null && row.state() == ConnectionState.ACTIVE) return IntegrationNextAction.SYNC;
        return kind.family() == IntegrationFamily.SCM ? IntegrationNextAction.RECONNECT : IntegrationNextAction.CONNECT;
    }

    @Transactional(readOnly = true)
    public List<ConnectionSummaryDTO> listForWorkspace(long workspaceId) {
        return connectionRepository.findSummaryRows(workspaceId, tools.readableKinds()).stream()
                .map(row -> ConnectionSummaryDTO.from(row, tokenEnds(row), problem(workspaceId, row.problem())))
                .toList();
    }

    @Transactional(readOnly = true)
    public ConnectionDetailDTO read(long workspaceId, long id) {
        Connection connection = connectionRepository
                .findByIdAndWorkspaceId(id, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Connection", id));
        boolean tokenEnds = connection.getState() == ConnectionState.ACTIVE
                && endingTokens.endsWith(id, connection.getKind(), connection.getConfig());
        return ConnectionDetailDTO.from(connection, tokenEnds, problem(workspaceId, connection.problem()));
    }

    /** The connection stores only the ids of projects. Their names belong to the workspace, which renames and erases them. */
    private @Nullable ConnectionProblemDTO problem(long workspaceId, @Nullable ConnectionProblem problem) {
        Set<Long> projects = problem == null ? Set.of() : problem.projectIds();
        return ConnectionProblemDTO.from(
                problem, projects.isEmpty() ? List.of() : repositories.names(workspaceId, projects));
    }
}
