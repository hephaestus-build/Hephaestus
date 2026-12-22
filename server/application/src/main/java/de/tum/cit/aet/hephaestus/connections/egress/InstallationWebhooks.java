package de.tum.cit.aet.hephaestus.connections.egress;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Which webhooks at a provider belong to this installation, by the address that they post to. A copy of the database
 * holds the webhooks and the tokens of its source, so a recorded webhook can be one that a live installation uses.
 *
 * <p>An installation is undecided while it has a recorded webhook and no stored address, as after an upgrade. It then
 * changes nothing at a provider ({@link ProviderChangesQuery}) until a check finds a recorded webhook at the provider
 * and {@link #decideBy} stores the address of that webhook, or until an instance admin confirms this server's address.
 */
@NamedInterface(name = "provider", propagate = false)
public interface InstallationWebhooks {
    /**
     * Whether a recorded webhook that posts to {@code url} is this installation's, so it can be replaced or removed. A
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
     * Stores the address of a recorded webhook that the provider reports, while the installation is undecided. The first
     * webhook decides: a stored address or a hold stays, and a URL without a readable address decides nothing.
     */
    void decideBy(@Nullable String url);
}
