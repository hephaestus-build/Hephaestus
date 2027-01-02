package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Removes a resource at its provider, and finds the webhooks of a registration (ADR 0101).
 *
 * <p>An adapter knows what its client throws when the provider refuses, fails or does not answer, and it returns that
 * as a result. Any exception that leaves an adapter is thus a fault of Hephaestus.
 */
public interface ProviderResourceAdapter {
    IntegrationKind kind();

    /**
     * Reads ownership before removal. A successful DELETE alone is not terminal proof. A webhook that posts to another
     * public address stays, and a person decides: this can be a restored copy that holds the webhook of a live instance.
     * After an instance admin confirmed a move to this address, such a webhook with a matching ownership hash is removed.
     *
     * @param owners the connections whose credential may remove it, in the order to ask them. Each can have ended, and
     *     there is none when their workspaces were removed. The adapter reads the credential itself
     */
    Removal remove(ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch);

    /**
     * Whether {@code resource} is an access token that a person made at the provider. Its end cannot be undone and stops
     * whoever uses it. So the request is sent after the removals that need the token, the restore hold blocks it, and it is sent
     * again only if a rate limit stopped it.
     */
    default boolean isPastedToken(ProviderResource resource) {
        return false;
    }

    /** A complete listing discovers only the immutable ownership marker of this creation attempt. */
    default Discovery discoverRegistration(ProviderResource registration, List<WorkspaceConnectionRef> owners) {
        throw new IllegalArgumentException("This provider registers no webhooks");
    }

    /** What a look for the resources of a registration found. */
    sealed interface Discovery {
        /** The provider gave its complete listing. An empty list means that none of it belongs to the registration. */
        record Found(List<ProviderResource> resources) implements Discovery {}

        /** Hephaestus could not look: it has no client or credential, or the provider refuses the credential. */
        record NotAuthorized() implements Discovery {}

        /** The provider gave no usable answer. */
        record Unconfirmed() implements Discovery {}
    }

    enum Removal {
        VERIFIED_ABSENT,
        DIFFERENT_OWNER,
        /** The provider gave no usable answer, or it accepted the removal without a receipt. */
        AWAITING_CONFIRMATION,
        /** A limit of the provider refused or held a call, so the resource is as it was. */
        LIMITED,
        /** Hephaestus refuses the address of the provider, so the removal was not sent. */
        ADDRESS_REFUSED,
        /** Hephaestus has no client or credential for the target, or the provider refuses the credential. */
        NEEDS_AUTHORIZATION,
        TERMINAL_SUCCESS,
        /** The provider no longer accepts the token. Nothing undoes that, so it also settles an earlier lost answer. */
        ENDED,
        ADMIN_CONFIRMATION,
        CANCELLED
    }
}
