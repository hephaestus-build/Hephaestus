package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry.ActorProfile;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** The SCM user mirror, as identity resolution outside the SCM module reads it. */
public interface ScmIdentityLookup {
    /** Profiles keyed by mirror user ID. Missing users have no entry. */
    Map<Long, ActorProfile> actors(Collection<Long> actorIds);

    /** The human actors behind the account's enabled git provider links, oldest link first, in one read. */
    List<ActorProfile> accountActors(long accountId);

    /** The mirrored users whose provider is one of {@code serverIds} and whose native id is one of {@code nativeIds}. */
    List<UserProfile> profiles(Collection<Long> serverIds, Collection<Long> nativeIds);

    record UserProfile(
            long id,
            long serverId,
            long nativeId,
            String login,
            @Nullable String displayName,
            String avatarUrl,
            String profileUrl) {}
}
