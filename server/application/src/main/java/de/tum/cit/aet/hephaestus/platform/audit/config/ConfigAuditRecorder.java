package de.tum.cit.aet.hephaestus.platform.audit.config;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AdminActionRecorder;
import de.tum.cit.aet.hephaestus.platform.audit.auth.WorkspaceElevationRecorder;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditCaller;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ElevatedAccess;
import de.tum.cit.aet.hephaestus.platform.audit.spi.PersonalSpaceAuditErasure;
import de.tum.cit.aet.hephaestus.platform.web.errors.ConfigAuditUnavailableException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

/**
 * Writes {@link ConfigAuditEvent} rows. Routes instance actions to Sign-In.
 *
 * <p>Not {@code @ConditionalOnServerRole}: the trail accepts writes from every context, also one without the server
 * role.
 */
@Component
@Slf4j
@RequiredArgsConstructor
class ConfigAuditRecorder implements AuditLog, PersonalSpaceAuditErasure {

    private final ConfigAuditEventRepository repository;
    private final AuditCaller caller;
    private final Clock clock;
    private final ElevatedAccess elevatedAccess;
    private final Optional<AdminActionRecorder> actions;
    private final Optional<WorkspaceElevationRecorder> elevations;

    @Override
    public void elevatedAccess(long accountId, long workspaceId) {
        if (elevations.isEmpty()) {
            log.warn("Cannot record elevated workspace access without the server role");
            return;
        }
        elevations.get().record(accountId, workspaceId);
    }

    @Override
    public boolean adminAction(AdminAction action) {
        if (actions.isPresent()) return actions.get().record(action);
        // These settings also load on roles without Sign-In. Only the server records their history.
        return action instanceof AdminAction.ModelSettingsChanged
                || action instanceof AdminAction.SilentModeChanged
                || action instanceof AdminAction.EmergencyStopChanged
                || action instanceof AdminAction.OperatorStatementChanged
                || action instanceof AdminAction.PublicUsageChanged;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(ConfigAuditEntry entry) {
        requireWritableTransaction();

        JsonNode before = ConfigAuditSnapshotMapper.toNode(entry.before());
        JsonNode after = ConfigAuditSnapshotMapper.toNode(entry.after());
        List<String> changedKeys = ConfigAuditDiff.changedKeys(before, after);

        ConfigAuditAction action = entry.action();
        if (action == ConfigAuditAction.UPDATED && changedKeys.isEmpty()) {
            // Idempotent PATCH: recording it would bury real changes under noise in the resource's
            // history. Create/delete are never suppressed — they happened even if the state is empty.
            return;
        }

        Long workspaceId = entry.workspaceId();
        repository.save(ConfigAuditEvent.create(
                clock.instant(),
                workspaceId,
                caller.configurationActor(workspaceId == null ? null : elevatedAccess.grantId(workspaceId)),
                entry.entityType(),
                entry.entityId(),
                action,
                changedKeys,
                ConfigAuditSnapshotMapper.toJson(before),
                ConfigAuditSnapshotMapper.toJson(after)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void erasePersonalSpaceTrail(long workspaceId) {
        repository.deleteByWorkspaceId(workspaceId);
    }

    /**
     * Fail fast unless a real, writable transaction is in progress.
     *
     * <p>{@code MANDATORY} alone is not enough, and an ArchUnit rule asserting the caller carries
     * {@code @Transactional} would not be either — both check for the annotation, not for what it
     * resolves to. Under a class-level {@code @Transactional(readOnly = true)} a transaction genuinely
     * exists, so {@code MANDATORY} is satisfied and the build stays green, but Hibernate sets
     * {@code FlushMode.MANUAL} and the INSERT is silently never flushed: a config change commits with
     * no audit row and nothing anywhere goes red. Hence the check against the runtime fact.
     */
    private static void requireWritableTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new ConfigAuditUnavailableException(
                    "config audit must be recorded inside the transaction that performs the change, "
                            + "otherwise the change can commit without its audit row");
        }
        if (TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new ConfigAuditUnavailableException(
                    "config audit was called inside a read-only transaction. The insert would never be "
                            + "flushed (FlushMode.MANUAL), so the change would commit with no audit row");
        }
    }
}
