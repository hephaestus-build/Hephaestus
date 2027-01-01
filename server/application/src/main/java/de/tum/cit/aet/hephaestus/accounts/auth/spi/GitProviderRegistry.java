package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Accounts resolves provider identities. Work supplies display data from the current mirror. */
public interface GitProviderRegistry {
    long resolveProviderId(String providerTypeName, String baseUrl);

    /** Returns an existing exact provider namespace without creating one. */
    Optional<Long> findProviderId(String providerTypeName, String baseUrl);

    String providerTypeName(@Nullable Long gitProviderId);

    boolean workspaceOnly(long providerId);

    @Nullable
    String providerServerUrl(@Nullable Long gitProviderId);

    /** Profiles keyed by mirror user ID. Missing users have no entry. */
    Map<Long, ActorProfile> actors(Collection<Long> actorIds);

    /** The human actors behind the account's enabled git provider links, oldest link first, in one read. */
    List<ActorProfile> accountActors(long accountId);

    record ActorProfile(
            long actorId,
            long providerId,
            String providerType,
            String serverUrl,
            String providerUserKey,
            String login,
            String displayName,
            boolean human) {}

    Map<IdentityKey, ProviderReference.Origin> visibleOrigins(long workspaceId, Collection<IdentityKey> keys);

    Map<IdentityKey, IdentityProfile> profiles(Collection<IdentityKey> identities);

    record IdentityKey(long providerId, String providerUserKey, String providerTeamId) {}

    record IdentityProfile(
            long actorId,
            @Nullable String login,
            @Nullable String displayName,
            @Nullable String avatarUrl,
            @Nullable String profileUrl) {}

    /** The id of the reference that names a linked account: its mirrored profile, or else the link itself. */
    static String referenceId(AccountIdentityQuery.IdentityView identity, @Nullable IdentityProfile profile) {
        return profile == null ? linkReferenceId(identity.identityId()) : Long.toString(profile.actorId());
    }

    static String linkReferenceId(long identityId) {
        return "identity:" + identityId;
    }
}
