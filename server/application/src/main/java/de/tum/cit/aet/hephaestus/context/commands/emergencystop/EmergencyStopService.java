package de.tum.cit.aet.hephaestus.context.commands.emergencystop;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.context.commands.silentmode.SilentModeService;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Not gated on the runtime role: each write to a provider asks it, on every role. */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("The emergency stop ends the work of the whole instance")
public class EmergencyStopService implements EmergencyStop {
    private static final Logger log = LoggerFactory.getLogger(EmergencyStopService.class);
    private static final String ON = "Emergency stop ON — reviews, model calls and sends stop";

    private final EmergencyStopRepository repository;
    private final AccountIssuanceHolds accounts;
    private final AuditLog audit;
    private final SilentModeService silentMode;

    /** @param revision the value that a request to release the stop names; null while no row exists */
    public record State(
            boolean on, @Nullable Instant lastOn, @Nullable UUID revision) {
        String tag() {
            return revision == null ? "none" : revision.toString();
        }
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isOn() {
        return repository.readEngaged();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Instant> holdOff() {
        // The time is read behind the lock, so it is later than each stop that was released.
        return repository.shareEngaged().orElse(false) ? Optional.empty() : Optional.of(repository.now());
    }

    @Override
    @Transactional(readOnly = true)
    public @Nullable Instant lastOn() {
        return read().lastOn();
    }

    @Transactional(readOnly = true)
    public State current() {
        return read();
    }

    private State read() {
        return repository
                .find()
                .map(row -> new State(row.isEngaged(), row.getStoppedAt(), row.getRevision()))
                .orElse(new State(false, null, null));
    }

    /**
     * An admin stops the work of the instance. It needs no precondition, so a stale page can always do it. Silent mode
     * goes on in the same transaction.
     */
    @Transactional
    public State turnOn(long actor) {
        lockActingAdmin(actor);
        // The next statement reads the time behind this lock, so it is not before the start of each work that held the
        // stop off.
        var _ = repository.lock();
        repository.turnOn();
        silentMode.turnOnWithEmergencyStop(actor);
        return changed(true, actor);
    }

    /**
     * Turns the stop on in the transaction of a new restore hold, without an admin. The backup does not know a stop from
     * after it, so each restore stops the work until an admin releases it. The hold turns silent mode on too. No
     * organization is bound here, so the database writes the audit event, and a stop without one does not commit.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void turnOnAfterRestore() {
        var _ = repository.lock();
        repository.turnOn();
        log.warn("{}: after a restore", ON);
        var _ = repository.recordStopAfterRestore();
    }

    /** Ends only the stop: silent mode stays on until an admin allows the sends again. */
    @Transactional
    public State turnOff(long actor, @Nullable EntityTagPrecondition precondition) {
        lockActingAdmin(actor);
        var read = read();
        EntityTagPrecondition.requireExact(precondition, read.tag());
        if (read.revision() == null || repository.turnOff(read.revision()) == 0)
            throw new PreconditionFailedException();
        return changed(false, actor);
    }

    private State changed(boolean on, long actor) {
        log.warn("{}: actor={}", on ? ON : "Emergency stop OFF", actor);
        audit.adminAction(new AdminAction.EmergencyStopChanged(on));
        return read();
    }

    /** The lock order of silent mode: the account of the admin before the row. */
    private void lockActingAdmin(long actor) {
        if (!accounts.holdActiveAccount(actor))
            throw new AccessDeniedException("The acting account is no longer active");
    }
}
