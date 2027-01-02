package de.tum.cit.aet.hephaestus.context.connections.connection.oauth;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Whether a person is connecting a workspace to a provider now, in any workspace of the instance. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OpenConnectAttempts {

    /** The time that a callback at the end of the state's life needs to read the provider and store the connection. */
    static final Duration COMPLETION_MARGIN = Duration.ofMinutes(2);

    private final OAuthStateNonceRepository nonces;
    private final OAuthStateProperties properties;
    private final Clock clock;

    /**
     * An attempt also counts after its state was consumed, because the callback consumes the state before it reads the
     * provider and stores the connection.
     */
    public boolean exist(IntegrationKind kind) {
        return nonces.existsByKindAndIssuedAtAfter(
                kind.name(), clock.instant().minus(properties.ttl()).minus(COMPLETION_MARGIN));
    }
}
