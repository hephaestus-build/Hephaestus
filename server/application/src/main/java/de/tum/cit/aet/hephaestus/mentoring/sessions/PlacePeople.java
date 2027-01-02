package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.accounts.identities.people.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Tells a session who the people of its place are whom their tool gives no name. The session gives each of them a
 * number. An erasure or a claim of the account reaches the session by the same subject.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class PlacePeople {
    private final PersonIdentityResolver identities;
    private final People accounts;
    private final TogetherCalls together;

    /** Runs in the transaction that holds the place. */
    Map<PersonIdentity, String> subjects(long workspace, String session, Collection<PersonIdentity> people) {
        var owners = new HashMap<PersonIdentity, Long>();
        for (var one : people) owner(one).ifPresent(account -> owners.put(one, account));
        var known = accounts.findAll(owners.values());
        var subjects = new HashMap<PersonIdentity, String>();
        var appear = new TreeSet<String>();
        for (var one : people) {
            var owner = owners.get(one);
            var account = owner == null ? null : known.get(owner);
            if (account == null || account.erased()) {
                subjects.put(one, writer(session, one));
                continue;
            }
            var subject = account.active()
                    ? de.tum.cit.aet.hephaestus.mentoring.conversations.together.People.person(account.id())
                    : de.tum.cit.aet.hephaestus.mentoring.conversations.together.People.toolAccount(account.id());
            subjects.put(one, subject);
            appear.add(subject);
        }
        if (!appear.isEmpty()) together.appears(workspace, session, List.copyOf(appear));
        return subjects;
    }

    private Optional<Long> owner(PersonIdentity person) {
        try {
            return identities.accountFor(person);
        } catch (ResponseStatusException unclear) {
            // Two accounts have this identity, or its server is gone.
            return Optional.empty();
        }
    }

    /** Somebody without an account. The same person has another subject in each place. */
    private static String writer(String session, PersonIdentity person) {
        return "writer:"
                + new CanonicalDigest()
                        .add(session)
                        .add(Long.toString(person.serverId()))
                        .addNullable(person.teamId())
                        .add(person.subject())
                        .hex();
    }
}
