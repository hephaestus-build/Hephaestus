package de.tum.cit.aet.hephaestus.delivery.scm.feedback;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.delivery.egress.OutboundEgressSuppressedException;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.GraphQlTransportException;

/**
 * One write through a provider's GraphQL client. The client reports a refusal by the guard as a failed transport.
 * {@link #send} throws the refusal itself, so the writer records a held write and not a failed one.
 */
@RequiredArgsConstructor
public final class GraphQlWrite implements ProviderWriteGuard {

    private final OutboundEgressGuard guard;

    @Override
    public void requireAllowed(String operation) {
        guard.requireDeliveryAllowed(operation);
    }

    /**
     * Throws {@link OutboundEgressSuppressedException} only if nothing left the server. The client sends a write at most
     * once, so after any other failure it may have arrived and the outcome is unknown.
     */
    @SuppressWarnings("PMD.PreserveStackTrace") // The refusal is the cause of the failure, not a new exception.
    public @Nullable ClientGraphQlResponse send(GraphQlClient.RequestSpec request, Duration timeout) {
        try {
            return request.execute().block(timeout);
        } catch (GraphQlTransportException failure) {
            if (failure.getCause() instanceof OutboundEgressSuppressedException refusal) throw refusal;
            throw failure;
        }
    }
}
