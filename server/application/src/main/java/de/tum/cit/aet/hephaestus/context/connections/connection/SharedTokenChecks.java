package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;

/**
 * Compares the tokens as soon as something can change who shares one, so a workspace learns at once that it is the only
 * holder again.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Slf4j
public class SharedTokenChecks {
    private final ConnectionRepository connections;
    private final SharedTokens sharedTokens;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionCredentialsReplacedEvent replaced) {
        compare(replaced.connectionId(), replaced.workspaceId(), replaced.kind());
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void on(ConnectionLifecycleEvent.Deactivated ended) {
        compare(ended.connectionId(), ended.workspaceId(), ended.kind());
    }

    /** A failure needs no other try: {@link ConnectionUpkeep#checkAll} compares again, and so does each renewal before it starts. */
    private void compare(long connectionId, long workspaceId, IntegrationKind kind) {
        try {
            boolean renewed = connections
                    .findByIdAndWorkspaceId(connectionId, workspaceId)
                    .map(connection -> connection.getConfig().renewsToken())
                    .orElse(false);
            if (renewed) sharedTokens.compare(kind);
        } catch (RuntimeException failure) {
            log.warn(
                    "Comparison of the tokens failed: kind={}, error={}",
                    kind,
                    failure.getClass().getSimpleName());
        }
    }
}
