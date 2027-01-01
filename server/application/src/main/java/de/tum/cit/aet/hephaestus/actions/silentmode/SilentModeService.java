package de.tum.cit.aet.hephaestus.actions.silentmode;

import de.tum.cit.aet.hephaestus.accounts.access.RequireOrganizationAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Not gated on the runtime role: the server serves the admin API, and each write to a provider consults
 * {@link SilentModeQuery}.
 */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Silent mode stops the sends of the whole instance")
public class SilentModeService implements SilentModeQuery {
    private static final Logger log = LoggerFactory.getLogger(SilentModeService.class);
    private static final String RESTORE_REASON = "Database restore";
    private static final String STOP_REASON = "Emergency stop";

    private final SilentModeRepository repository;
    private final AccountIssuanceHolds accounts;
    private final AuditLog audit;

    @Override
    @Transactional(readOnly = true)
    public boolean isSilentModeEngaged() {
        return repository.readEngaged();
    }

    /** The stored state, or silent mode on while no row exists. Inserts no row. */
    @Transactional(readOnly = true)
    public SilentModeState current() {
        return read();
    }

    /**
     * Whether a new text may go out for something that happened at {@code cause}. What silent mode held back is not sent
     * later, and a new text for a cause from before its end can repeat it.
     */
    @Transactional(readOnly = true)
    public boolean allowsSendFor(Instant cause) {
        SilentModeState state = read();
        Instant changed = state.changedAt();
        return !state.engaged() && (changed == null || changed.isBefore(cause));
    }

    /** An admin stops every send. It needs no precondition, so a stale page can always do it. */
    @Transactional
    public SilentModeState turnOn(@Nullable String reason, long actor) {
        lockActingAdmin(actor);
        String stored = reason == null || reason.isBlank() ? null : reason.trim();
        repository.turnOn(stored, Instant.now(), actor);
        return changed(true, stored, actor);
    }

    /**
     * An admin turns silent mode off: every workspace in this organization can write to people again, so a stale session cannot do it. The
     * handler accepts an earlier passkey check, because it also turns silent mode on. The role requirement here asks for
     * a new one. While the emergency stop is on, nobody can do it. Both changes lock the row of the stop first. A stop
     * that comes first is seen here, and a stop that comes later turns silent mode on again.
     */
    @Transactional
    @RequireOrganizationAdmin
    @RequiresRecentSignIn(refusal = "SILENT_MODE_CHANGED")
    public SilentModeState turnOff(long actor, @Nullable EntityTagPrecondition precondition) {
        lockActingAdmin(actor);
        if (repository.shareEmergencyStop().orElse(false))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The emergency stop is on. Release it before you turn off silent mode.");
        SilentModeState read = read();
        EntityTagPrecondition.requireExact(precondition, read.tag());
        int written =
                read.revision() == null ? repository.insertOff(actor) : repository.turnOff(read.revision(), actor);
        if (written == 0) throw new PreconditionFailedException();
        return changed(false, null, actor);
    }

    /** A repeated check of the same restore hold preserves the revision of an already silent organization. */
    @Transactional
    public void turnOnAfterRestore(boolean newHold) {
        repository.silenceOrganizations(RESTORE_REASON, Instant.now(), null, newHold);
    }

    /** The stop and the change to every organization commit together. Release keeps every organization silent. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void turnOnWithEmergencyStop(long actor) {
        boolean wasSending = !repository.readEngaged();
        repository.silenceOrganizations(STOP_REASON, Instant.now(), actor, true);
        if (wasSending) changed(true, STOP_REASON, actor);
    }

    private SilentModeState changed(boolean engaged, @Nullable String reason, @Nullable Long actor) {
        log.warn(
                "Organization silent mode {}: actor={}, reason={}",
                engaged ? "ENGAGED — all outbound delivery suppressed" : "RELEASED — outbound delivery resumed",
                actor,
                reason);
        audit.adminAction(new AdminAction.SilentModeChanged(engaged, reason));
        return read();
    }

    private SilentModeState read() {
        return repository
                .findState(OrganizationContext.current().orElseThrow().id())
                .orElse(SilentModeState.WITHOUT_ROW);
    }

    /**
     * Share-locks the acting admin's account before the row of silent mode, the order in which an erasure takes them,
     * and refuses the change unless the account is still active.
     */
    private void lockActingAdmin(long actor) {
        if (!accounts.holdActiveAccount(actor)) {
            throw new AccessDeniedException("The acting account is no longer active");
        }
    }
}
