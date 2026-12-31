package de.tum.cit.aet.hephaestus.actions.silentmode;

import de.tum.cit.aet.hephaestus.accounts.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStopQuery;
import de.tum.cit.aet.hephaestus.platform.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The emergency stop of the instance. It never changes silent mode, so its end does not start sends that silent mode
 * holds back.
 */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("The emergency stop stops the whole instance")
public class EmergencyStopService implements EmergencyStopQuery {
    private static final Logger log = LoggerFactory.getLogger(EmergencyStopService.class);

    private final SilentModeRepository repository;
    private final SilentModeService silentMode;
    private final AuditLog audit;
    private final Clock clock;

    @Override
    @Transactional(readOnly = true)
    public boolean isStopped() {
        return read().stopped();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Instant> endedUntil() {
        var state = read();
        return Optional.ofNullable(state.stopped() ? clock.instant() : state.releasedAt());
    }

    @Transactional(readOnly = true)
    EmergencyStopState current() {
        return read();
    }

    /** It needs no precondition, so a stale page can always do it. A stop that is on keeps its start. */
    @Transactional
    EmergencyStopState stop(long actor) {
        silentMode.lockActingAdmin(actor);
        return repository.stop(clock.instant()) == 0 ? read() : changed(true, actor);
    }

    /** Reviews and model calls can start again, so it asks for a new passkey check and the state that the admin saw. */
    @Transactional
    @RequireInstanceAdmin
    @RequiresRecentSignIn(refusal = "EMERGENCY_STOP_CHANGED")
    public EmergencyStopState release(long actor, @Nullable EntityTagPrecondition precondition) {
        silentMode.lockActingAdmin(actor);
        var state = read();
        EntityTagPrecondition.requireExact(precondition, state.tag());
        if (!state.stopped()) return state;
        if (repository.release(state.revision(), clock.instant()) == 0) throw new PreconditionFailedException();
        return changed(false, actor);
    }

    private EmergencyStopState changed(boolean stopped, long actor) {
        log.atWarn()
                .addKeyValue("event.name", "instance.emergency_stop.changed")
                .addKeyValue("instance.stopped", stopped)
                .addKeyValue("account.id", actor)
                .log(stopped ? "An admin stopped the instance" : "An admin ended the emergency stop");
        audit.adminAction(new AdminAction.EmergencyStopChanged(stopped));
        return read();
    }

    private EmergencyStopState read() {
        return repository.findStop().orElse(EmergencyStopState.NEVER);
    }
}
