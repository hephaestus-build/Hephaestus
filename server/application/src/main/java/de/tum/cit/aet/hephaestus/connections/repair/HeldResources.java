package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * What the connections of one kind hold at their provider, and how that kind names it. {@link #of} names what the
 * settings and the credential hold, and {@link #hook} each stored hook. Each kind has one bean without
 * a feature or role condition: a server records what a connection leaves behind also while the integration is off, and
 * a missing answer would let a removal reach what a live connection uses. The start fails without it.
 */
public interface HeldResources {
    IntegrationKind kind();

    /**
     * @param instanceKey what the connection is bound to at its provider, or null before its first completion
     * @param credential the stored credential, if it can be read. It is newer than the facts in {@code config}.
     */
    List<Resource> of(@Nullable String instanceKey, ConnectionConfig config, @Nullable CredentialBundle credential);

    /**
     * The resource of a hook that a connection with {@code config} stores in {@code set}. Only a kind whose settings
     * hold hooks ({@link ConnectionConfig#holdsHooks}) answers.
     */
    default Resource hook(ConnectionConfig config, HookSet set, HookSet.Hook hook) {
        throw new IllegalArgumentException("A connection to " + kind() + " stores no hooks");
    }

    /**
     * The bot user that a connection with {@code config} signed in, for a kind whose authorization is recorded as an
     * {@link ResourceType#OAUTH_EXCHANGE} until its result is known.
     */
    default Optional<AuthorizedBot> authorizedBot(ConnectionConfig config) {
        return Optional.empty();
    }

    /** The less exact identities under which an earlier removal can have recorded {@code resource}. */
    List<Resource> lessExact(Resource resource);

    /**
     * Whether a removal of {@code target} can also take {@code owned} away, although their identities differ. Both
     * are of this kind.
     */
    boolean overlaps(Resource owned, Resource target);

    /**
     * The credential of a connection with {@code config}, if it may remove {@code target}. Reading {@code stored}
     * records whether the credential is readable, so read it only for a configuration that {@code target} belongs to.
     */
    Optional<CredentialBundle> removalCredential(
            Resource target, ConnectionConfig config, Supplier<Optional<CredentialBundle>> stored);

    /** A bot user in its team. An older installation did not record the bot user or its token. */
    record AuthorizedBot(
            String teamId,
            @Nullable String botUserId,
            @Nullable String tokenFingerprint) {}
}
