package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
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
     * Reads ownership before removal. A successful DELETE alone is not terminal proof. A hook that posts to another
     * public address stays, and a person decides: this can be a restored copy that holds the hook of a live installation.
     * After an instance admin confirmed a move to this address, such a hook with a matching ownership hash is removed.
     */
    Removal remove(Resource resource, @Nullable CredentialBundle credential, BooleanSupplier beforeDispatch);

    /** A complete listing discovers only the immutable ownership marker of this creation attempt. */
    default Discovery discoverRegistration(Resource registration, @Nullable CredentialBundle credential) {
        throw new IllegalArgumentException("This provider registers no hooks");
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
        /** Hephaestus has no client or credential for the target, or the provider refuses the credential. */
        NEEDS_AUTHORIZATION,
        TERMINAL_SUCCESS,
        ADMIN_CONFIRMATION,
        CANCELLED
    }

    enum ResourceType {
        INSTALLATION,
        GROUP_HOOK,
        /** A hook on one project. Its parent names that project. */
        PROJECT_HOOK,
        BOT_TOKEN,
        BOT_USER,
        SUBSCRIPTION,
        REGISTRATION;

        /** What a hook of this type is attached to, or empty for a resource that is no hook. */
        public Optional<HookSet.Target> hookTarget() {
            return switch (this) {
                case GROUP_HOOK -> Optional.of(HookSet.Target.GROUP);
                case PROJECT_HOOK -> Optional.of(HookSet.Target.PROJECT);
                case SUBSCRIPTION -> Optional.of(HookSet.Target.SUBSCRIPTION);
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
