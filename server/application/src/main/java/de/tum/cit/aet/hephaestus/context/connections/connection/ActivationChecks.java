package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ActivationCheck;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/** Asks the tool of a connection to read its provider again after the connection became active. */
@Component
@ConditionalOnServerRole
class ActivationChecks {
    private final List<ActivationCheck> checks;

    ActivationChecks(List<ActivationCheck> checks) {
        this.checks = checks;
    }

    /** If the provider does not answer, the event publication registry delivers the event again. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionLifecycleEvent.Activated event) {
        OrganizationJobs.workspace(event.workspaceId())
                .run(() -> checks.stream()
                        .filter(check -> check.kind().equals(event.kind()))
                        .forEach(check -> check.check(event.workspaceId(), event.connectionId())));
    }
}
