package de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Finds the other provider users that belong to the same person. */
@Component
@RequiredArgsConstructor
public class OtherLinks {
    private final GitProviderRegistry providers;
    private final ProviderUserRepository users;
    // PeopleRegistryService exists in the server role only, so the lookup reads it when it needs it.
    private final ObjectProvider<PeopleRegistry> people;

    /** The person's other human users at the provider of {@code userId}, from disconnected links too. */
    public List<Long> find(long userId) {
        var actor = Optional.ofNullable(providers.actors(List.of(userId)).get(userId))
                .filter(GitProviderRegistry.ActorProfile::human);
        if (actor.isEmpty()) return List.of();
        long serverId = actor.get().serverId();
        String subject = actor.get().providerUserKey();
        List<Long> nativeIds = people.getObject().linkedSubjects(new PersonIdentity(serverId, subject, null)).stream()
                .filter(other -> !other.equals(subject))
                .flatMap(other -> exactNativeId(other).stream())
                .toList();
        return nativeIds.isEmpty() ? List.of() : users.findHumanIdsByServerIdAndNativeIds(serverId, nativeIds);
    }

    /** The native id that the subject names exactly; another spelling of the same number names another key. */
    private static Optional<Long> exactNativeId(String subject) {
        try {
            long id = Long.parseLong(subject);
            return Long.toString(id).equals(subject) ? Optional.of(id) : Optional.empty();
        } catch (NumberFormatException notANativeId) {
            return Optional.empty();
        }
    }
}
