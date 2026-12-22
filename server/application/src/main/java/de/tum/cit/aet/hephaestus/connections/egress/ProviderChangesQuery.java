package de.tum.cit.aet.hephaestus.connections.egress;

import org.springframework.modulith.NamedInterface;

/**
 * Whether this installation may change something at a provider now: register, remove, revoke or rotate a webhook, a
 * token or an installation, or ask for a redelivery. It may only while its database belongs to its public address.
 * Otherwise another server can still use what a change would replace.
 *
 * <p>Deliveries and reads never ask. The answer is read from the database each time, as Silent Mode's is: a cache would
 * let a change through just after an instance admin held changes. Ask again directly before a request that a claim
 * prepared. A failed read throws, and the caller then sends nothing.
 */
@NamedInterface(name = "provider", propagate = false)
public interface ProviderChangesQuery {
    boolean providerChangesAllowed();
}
