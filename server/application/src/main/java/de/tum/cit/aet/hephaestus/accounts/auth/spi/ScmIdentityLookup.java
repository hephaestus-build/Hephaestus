package de.tum.cit.aet.hephaestus.accounts.auth.spi;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry.ActorProfile;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The SCM user mirror, as identity resolution outside the SCM module reads it. */
public interface ScmIdentityLookup {
    /** Profiles keyed by mirror user ID. Missing users have no entry. */
    Map<Long, ActorProfile> actors(Collection<Long> actorIds);

    /**
     * The mirrored human users whose provider is one of {@code providerIds} and whose native id is one of {@code
     * nativeIds}, in no order.
     */
    List<ActorProfile> humanActors(Collection<Long> providerIds, Collection<Long> nativeIds);

    /** The mirrored users whose provider is one of {@code providerIds} and whose native id is one of {@code nativeIds}. */
    List<UserProfile> profiles(Collection<Long> providerIds, Collection<Long> nativeIds);

    record UserProfile(
            long providerId,
            long nativeId,
            String login,
            @Nullable String displayName,
            String avatarUrl,
            String profileUrl) {}
}
