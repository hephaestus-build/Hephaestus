package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ProviderNamespace;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
 * {@link TeamPersonAddresses} and {@link PersonRemovals}: {@code LinkedPersonAiChoicesIntegrationTest} asks
 * both the same cases.
 */
@Component
@ConditionalOnServerRole
class LinkedPersonAiChoices implements PersonAiChoices {
    private final JdbcTemplate jdbc;

    LinkedPersonAiChoices(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** One address of a provider. Several rows can spell the same address differently. */
    private record Address(long id, String type, Optional<String> origin) {
        boolean of(PersonCopyIdentity person) {
            return type.equals(person.providerType())
                    && origin.filter(person.providerOrigin()::equals).isPresent();
        }

        /** The same team and user are one person at each address of the team. */
        boolean ofTheTeam(PersonCopyIdentity person) {
            return type.equals(person.providerType()) && person.teamId() != null && optionalTeam(person);
        }
    }

    /**
     * What one identity leads to: the account that links it, or its own restriction when {@code accountId} is null.
     *
     * @param ended the person is or was erased, by this identity or by another one of the account
     */
    private record Link(
            Address address,
            String subject,
            @Nullable String teamId,
            @Nullable Long accountId,
            boolean noAi,
            boolean ended,
            boolean activeOrUnclaimed) {}

    private record Facts(Collection<Address> addresses, Map<String, List<Link>> links) {
        boolean refuses(PersonCopyIdentity person, boolean writer) {
            return LinkedPersonAiChoices.refuses(person, links.getOrDefault(person.subject(), List.of()), writer);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Set<PersonCopyIdentity> permittedWriters(Collection<PersonCopyIdentity> people) {
        if (people.isEmpty()) return Set.of();
        var facts = facts(people, false);
        return people.stream()
                .filter(person -> facts.addresses().stream().anyMatch(address -> address.of(person)))
                .filter(person -> !facts.refuses(person, true))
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
        var facts = facts(people, hold);
        return people.stream().anyMatch(person -> facts.refuses(person, false));
    }

    private Facts facts(Collection<PersonCopyIdentity> people, boolean hold) {
        var addresses = jdbc
                .query("SELECT id,type,server_url FROM integration_server", (rs, row) -> {
                    String type = Objects.requireNonNull(rs.getString(2));
                    return new Address(rs.getLong(1), type, ProviderNamespace.of(type, rs.getString(3)));
                })
                .stream()
                .filter(address -> people.stream().anyMatch(person -> address.of(person) || address.ofTheTeam(person)))
                .collect(Collectors.toMap(Address::id, Function.identity()));
        var ids = new SqlArrayValue("bigint", addresses.keySet().toArray());
        var subjects = new SqlArrayValue(
                "text",
                people.stream().map(PersonCopyIdentity::subject).distinct().toArray());
        if (hold) jdbc.queryForList("""
            SELECT a.id FROM account a
            WHERE EXISTS (SELECT 1 FROM identity i WHERE i.account_id=a.id
              AND i.provider_id=ANY(?) AND i.provider_user_key=ANY(?))
            ORDER BY a.id FOR SHARE OF a NOWAIT
            """, Long.class, ids, subjects);
        var links = jdbc.query(
                """
                SELECT i.provider_id,i.provider_user_key,NULLIF(i.provider_team_id,''),a.id,
                  COALESCE(a.ai_choice='NO_AI',FALSE),
                  a.status IN ('DELETING','DELETED') OR EXISTS (SELECT 1 FROM identity own WHERE own.account_id=a.id
                    AND public.person_identity_erased(own.provider_id,own.provider_user_key,own.provider_team_id)),
                  a.status IN ('ACTIVE','UNCLAIMED')
                FROM identity i JOIN account a ON a.id=i.account_id
                WHERE i.provider_id=ANY(?) AND i.provider_user_key=ANY(?)
                UNION ALL
                SELECT r.provider_id,r.provider_user_key,NULLIF(r.provider_team_id,''),NULL,FALSE,TRUE,FALSE
                FROM identity_restriction r
                WHERE r.kind='ERASED' AND r.provider_id=ANY(?) AND r.provider_user_key=ANY(?)
                """,
                (rs, row) -> new Link(
                        Objects.requireNonNull(addresses.get(rs.getLong(1))),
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
        return new Facts(addresses.values(), links.stream().collect(Collectors.groupingBy(Link::subject)));
    }

    private static boolean refuses(PersonCopyIdentity person, List<Link> links, boolean writer) {
        var accounts = new HashSet<Long>();
        for (var link : links) {
            boolean here = link.address().of(person);
            boolean sameTeam = Objects.equals(person.teamId(), link.teamId());
            if (link.accountId() == null) {
                if (here && (sameTeam || (optionalTeam(person) && link.teamId() == null))) return true;
                continue;
            }
            // At another address of the team only their choice counts.
            if (link.noAi() && link.address().ofTheTeam(person) && sameTeam) return true;
            if (!here || !(sameTeam || (optionalTeam(person) && person.teamId() == null))) continue;
            if (link.noAi() || link.ended() || (writer && !link.activeOrUnclaimed())) return true;
            accounts.add(link.accountId());
        }
        // Links to more than one account conflict, so nobody can tell whose choice counts.
        return accounts.size() > 1;
    }

    private static boolean optionalTeam(PersonCopyIdentity person) {
        return IdentityProviderType.providerTeamIdFor(person.providerType())
                == IdentityProviderType.ProviderTeamId.OPTIONAL;
    }
}
