package de.tum.cit.aet.hephaestus.context.connections.integrations;

import java.time.Instant;

/** The state that ties a provider's callback to one request to connect, and the last moment at which it is accepted. */
public record SignedState(String value, Instant expiresAt) {
    @Override
    public String toString() {
        return "SignedState[value=***, expiresAt=" + expiresAt + "]";
    }
}
