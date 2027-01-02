package de.tum.cit.aet.hephaestus.context.connections.integrations;

import org.jspecify.annotations.Nullable;

/**
 * Which webhooks at a provider belong to this instance, by the address that they post to. A copy of the database
 * holds the webhooks and the tokens of its source, so a recorded webhook can be one that a live instance uses.
 *
 * <p>An instance is undecided while it has a recorded webhook and no stored address, as after an upgrade. It then
 * changes nothing at a provider ({@link #providerChangesAllowed}) until a check finds a recorded webhook at the provider
 * and {@link #decideBy} stores the address of that webhook, or until an instance admin confirms this server's address.
 */
public interface InstanceWebhooks {
    /**
     * Whether this instance may change something at a provider now: register, remove, revoke or rotate a webhook, a
     * token or an installation, or ask for a redelivery. It may only while its database belongs to its public address.
     * Otherwise another server can still use what a change would replace.
     *
     * <p>Deliveries and reads never ask. The answer is read from the database each time, as the restore hold is: a cache would
     * let a change through just after an instance admin held changes. Ask again directly before a request that a claim
     * prepared. A failed read throws, and the caller then sends nothing.
     */
    boolean providerChangesAllowed();

    /**
     * Whether a recorded webhook that posts to {@code url} is this instance's, so it can be replaced or removed. A
     * webhook at this server's address is. One at another address is too after an instance admin confirmed this server's
     * address, while provider changes are allowed. A URL without a readable address never is.
     */
    boolean recognizes(@Nullable String url);

    /**
     * Whether a claimed removal may go on to its dispatch permit for a recorded webhook that posts to {@code url}: one at
     * this server's address, or at any readable address after an instance admin confirmed a move. Unlike
     * {@link #recognizes}, it does not ask whether changes are allowed now. The permit asks that, and only the permit
     * takes the claim back.
     */
    boolean isRemovable(@Nullable String url);

    /** Whether no address is stored and nothing is held, so that a check must read the webhooks at the provider. */
    boolean isUndecided();

    /**
     * Stores the address of a recorded webhook that the provider reports, while the instance is undecided. The first
     * webhook decides: a stored address or a hold stays, and a URL without a readable address decides nothing.
     */
    void decideBy(@Nullable String url);
}
