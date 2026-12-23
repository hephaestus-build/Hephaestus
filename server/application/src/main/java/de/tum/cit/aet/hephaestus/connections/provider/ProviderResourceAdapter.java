package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

/**
 * Exact provider targets, independent of a connection's subsequent configuration (ADR 0101).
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
    Removal remove(Resource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch);

    /** A complete listing discovers only the immutable ownership marker of this creation attempt. */
    default Discovery discoverRegistration(Resource registration, List<WorkspaceConnectionRef> owners) {
        throw new IllegalArgumentException("This provider registers no webhooks");
    }

    /** What a look for the resources of a registration found. */
    sealed interface Discovery {
        /** The provider gave its complete listing. An empty list means that none of it belongs to the registration. */
        record Found(List<Resource> resources) implements Discovery {}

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
        ADMIN_CONFIRMATION,
        CANCELLED
    }

    enum ResourceType {
        INSTALLATION,
        GROUP_HOOK,
        /** A webhook on one project. Its parent names that project. */
        PROJECT_HOOK,
        BOT_TOKEN,
        BOT_USER,
        SUBSCRIPTION,
        REGISTRATION;

        /** What a webhook of this type is attached to, or empty for a resource that is no webhook. */
        public Optional<WebhookSet.Target> hookTarget() {
            return switch (this) {
                case GROUP_HOOK -> Optional.of(WebhookSet.Target.GROUP);
                case PROJECT_HOOK -> Optional.of(WebhookSet.Target.PROJECT);
                case SUBSCRIPTION -> Optional.of(WebhookSet.Target.SUBSCRIPTION);
                case INSTALLATION, BOT_TOKEN, BOT_USER, REGISTRATION -> Optional.empty();
            };
        }
    }

    record Resource(
            IntegrationKind kind,
            String origin,
            ResourceType type,
            String parentId,
            String resourceId,
            @Nullable String ownershipHash) {
        public Resource {
            origin = ScmOrigin.of(origin)
                    .orElseThrow(() -> new IllegalArgumentException("A provider resource requires an origin"));
            if (parentId.contains("\n") || resourceId.contains("\n"))
                throw new IllegalArgumentException("A provider identity cannot contain a line separator");
        }

        public String identity() {
            return fingerprint(kind.name() + "\n" + origin + "\n" + type.name() + "\n" + parentId + "\n" + resourceId);
        }
    }

    static String fingerprint(String value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", impossible);
        }
    }
}
