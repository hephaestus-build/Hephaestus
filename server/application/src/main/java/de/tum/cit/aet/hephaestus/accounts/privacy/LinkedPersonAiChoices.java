package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The same two queries however many people a copy names, because it is asked before each call to a model. It decides
 * about each person as a capture does through {@link ExactPersonIdentityResolver#accountFor},
 * and {@link PersonRemovals}: {@code LinkedPersonAiChoicesIntegrationTest} asks
 * both the same cases.
 */
@Component
class LinkedPersonAiChoices implements PersonAiChoices {
    private final JdbcTemplate jdbc;

    LinkedPersonAiChoices(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record Server(long id, String type) {
        boolean of(Person person) {
            return id == person.serverId() && (person.type() == null || type.equals(person.type()));
        }

        boolean optionalTeam() {
            return IdentityProviderType.providerTeamIdFor(type) == IdentityProviderType.ProviderTeamId.OPTIONAL;
        }
    }

    /** One identity at a provider. A copy also says the type, which must then be the type of the provider. */
    private record Person(
            long serverId,
            @Nullable String type,
            String subject,
            @Nullable String teamId) {
        static Person of(PersonCopyIdentity copy) {
            return new Person(copy.serverId(), copy.providerType(), copy.subject(), copy.teamId());
        }

        static Person of(PersonIdentity identity) {
            return new Person(identity.serverId(), null, identity.subject(), identity.teamId());
        }
    }

    /**
     * What one identity leads to: the account that links it, or its own restriction when {@code accountId} is null.
     *
     * @param ended the person is or was erased, by this identity or by another one of the account
     */
    private record Link(
            Server server,
            String subject,
            @Nullable String teamId,
            @Nullable Long accountId,
            boolean noAi,
            boolean ended,
            boolean activeOrUnclaimed) {}

    private record Facts(Collection<Server> servers, Map<String, List<Link>> links) {
        boolean known(Person person) {
            return servers.stream().anyMatch(server -> server.of(person));
        }

        boolean refuses(Person person, boolean writer) {
            return LinkedPersonAiChoices.refuses(person, links.getOrDefault(person.subject(), List.of()), writer);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Set<PersonCopyIdentity> permittedWriters(Collection<PersonCopyIdentity> people) {
        if (people.isEmpty()) return Set.of();
        var facts = facts(people.stream().map(Person::of).toList(), false);
        return people.stream()
                .filter(person -> facts.known(Person.of(person)) && !facts.refuses(Person.of(person), true))
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional(readOnly = true)
    public Set<PersonIdentity> refusing(Collection<PersonIdentity> people) {
        if (people.isEmpty()) return Set.of();
        var facts = facts(people.stream().map(Person::of).toList(), false);
        return people.stream()
                .filter(person -> !facts.known(Person.of(person)) || facts.refuses(Person.of(person), false))
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional(readOnly = true)
    public boolean anyRefusesAi(Collection<PersonCopyIdentity> people) {
        return refuses(people, false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean anyRefusesAiHeld(Collection<PersonCopyIdentity> people) {
        return refuses(people, true);
    }

    private boolean refuses(Collection<PersonCopyIdentity> people, boolean hold) {
        if (people.isEmpty()) return false;
        var facts = facts(people.stream().map(Person::of).toList(), hold);
        return people.stream().anyMatch(person -> facts.refuses(Person.of(person), false));
    }

    private Facts facts(Collection<Person> people, boolean hold) {
        var servers = jdbc
                .query(
                        "SELECT id,type FROM integration_server WHERE id=ANY(?)",
                        (rs, row) -> new Server(rs.getLong(1), Objects.requireNonNull(rs.getString(2))),
                        new SqlArrayValue(
                                "bigint",
                                people.stream().map(Person::serverId).distinct().toArray()))
                .stream()
                .collect(Collectors.toMap(Server::id, Function.identity()));
        var ids = new SqlArrayValue("bigint", servers.keySet().toArray());
        var subjects = new SqlArrayValue(
                "text", people.stream().map(Person::subject).distinct().toArray());
        if (hold) jdbc.queryForList("""
            SELECT a.id FROM account a
            WHERE EXISTS (SELECT 1 FROM identity i WHERE i.account_id=a.id
              AND i.server_id=ANY(?) AND i.provider_user_key=ANY(?))
            ORDER BY a.id FOR SHARE OF a NOWAIT
            """, Long.class, ids, subjects);
        var links = jdbc.query(
                """
                SELECT i.server_id,i.provider_user_key,NULLIF(i.provider_team_id,''),a.id,
                  COALESCE(a.ai_choice='NO_AI',FALSE),
                  a.status IN ('DELETING','DELETED') OR EXISTS (SELECT 1 FROM identity own WHERE own.account_id=a.id
                    AND public.person_identity_erased(own.server_id,own.provider_user_key,own.provider_team_id)),
                  a.status IN ('ACTIVE','UNCLAIMED')
                FROM identity i JOIN account a ON a.id=i.account_id
                WHERE i.server_id=ANY(?) AND i.provider_user_key=ANY(?)
                UNION ALL
                SELECT r.server_id,r.provider_user_key,NULLIF(r.provider_team_id,''),NULL,FALSE,TRUE,FALSE
                FROM identity_restriction r
                WHERE r.kind='ERASED' AND r.server_id=ANY(?) AND r.provider_user_key=ANY(?)
                """,
                (rs, row) -> new Link(
                        Objects.requireNonNull(servers.get(rs.getLong(1))),
                        Objects.requireNonNull(rs.getString(2)),
                        rs.getString(3),
                        rs.getObject(4, Long.class),
                        rs.getBoolean(5),
                        rs.getBoolean(6),
                        rs.getBoolean(7)),
                ids,
                subjects,
                ids,
                subjects);
        return new Facts(servers.values(), links.stream().collect(Collectors.groupingBy(Link::subject)));
    }

    private static boolean refuses(Person person, List<Link> links, boolean writer) {
        var accounts = new HashSet<Long>();
        for (var link : links) {
            boolean here = link.server().of(person);
            boolean sameTeam = Objects.equals(person.teamId(), link.teamId());
            if (link.accountId() == null) {
                if (here && (sameTeam || (link.server().optionalTeam() && link.teamId() == null))) return true;
                continue;
            }
            if (!here || !(sameTeam || (link.server().optionalTeam() && person.teamId() == null))) continue;
            if (link.noAi() || link.ended() || (writer && !link.activeOrUnclaimed())) return true;
            accounts.add(link.accountId());
        }
        // Links to more than one account conflict, so nobody can tell whose choice counts.
        return accounts.size() > 1;
    }
}
