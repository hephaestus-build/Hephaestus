package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.support.SqlArrayValue;

/**
 * One team can have several server addresses, for example before and after a move. For a provider whose identities can
 * carry a team ID, the same team ID and the same user ID name the same person at each address of this instance. An
 * identity without a team stays at its own address.
 *
 * <p>The rule counts only for what restricts or erases: the restriction of an erasure, the rows that an erasure
 * selects, and the No AI choice. It never grants a sign-in, an account link, an export or a read of data: the server
 * itself states the team ID, so another server can claim it. A restriction refuses the first two at each address.
 *
 * <p>An erasure leaves out an address where another account that someone signed in to links the same person. That
 * account ends only with its own erasure.
 */
final class TeamPersonAddresses {
    /**
     * Whether someone signed in to the account or linked an identity to it. A restore recovery can block an account that
     * nobody claimed, so the status alone does not say it ({@code AccountRepository#neverClaimed}).
     */
    private static final String CLAIMED = "EXISTS (SELECT 1 FROM identity proof WHERE proof.account_id = a.id"
            + " AND (proof.last_login_at IS NOT NULL OR proof.linked_via <> 'ROSTER'))";

    /** An account that someone signed in to and that no erasure ends yet. */
    private static final String SIGNED_IN = "(a.status = 'ACTIVE' OR (a.status = 'BLOCKED' AND " + CLAIMED + "))";

    private static final String NEVER_SIGNED_IN =
            "(a.status = 'UNCLAIMED' OR (a.status = 'BLOCKED' AND NOT " + CLAIMED + "))";

    /**
     * The links of the person at the address of the provider row {@code there}. One address can have several rows, because
     * a row keeps the spelling that the administrator typed. Takes the user ID and the team ID.
     */
    private static final String LINK_THERE = """
            SELECT 1 FROM identity i JOIN account a ON a.id = i.account_id
            JOIN integration_server same ON same.id = there.id
                OR (same.type = there.type AND same.outline_origin = there.outline_origin)
            WHERE i.provider_id = same.id AND i.provider_user_key = ? AND i.provider_team_id = ? AND\s""";

    private TeamPersonAddresses() {}

    private static boolean carriesTeam(String providerType, String providerTeamId) {
        return !providerTeamId.isEmpty()
                && IdentityProviderType.providerTeamIdFor(providerType) == IdentityProviderType.ProviderTeamId.OPTIONAL;
    }

    private record Address(String type, PersonIdentity identity) {}

    /**
     * The person's identities at the other addresses, in the order of the provider IDs, for an erasure of
     * {@code accountId} or of an identity without an account.
     */
    static List<PersonIdentity> others(JdbcOperations jdbc, PersonIdentity identity, @Nullable Long accountId) {
        if (identity.teamId() == null) return List.of();
        return jdbc
                .query(
                        """
                SELECT there.id, there.type FROM integration_server own
                JOIN integration_server there ON there.type = own.type AND there.id <> own.id
                WHERE own.id = ? AND NOT EXISTS (""" + LINK_THERE + "i.account_id <> ? AND " + SIGNED_IN + ") ORDER BY there.id",
                        (rs, row) -> new Address(
                                Objects.requireNonNull(rs.getString(2)),
                                new PersonIdentity(rs.getLong(1), identity.subject(), identity.teamId())),
                        identity.providerId(),
                        identity.subject(),
                        identity.providerTeamId(),
                        Objects.requireNonNullElse(accountId, -1L))
                .stream()
                .filter(address -> carriesTeam(address.type(), identity.providerTeamId()))
                .map(Address::identity)
                .toList();
    }

    /**
     * The person's identities at each address of a restored database. It leaves out an address where someone signed in to
     * an account of theirs, or where {@code accountId} links them: the erasure of that account covers it.
     */
    static List<PersonIdentity> known(
            JdbcOperations jdbc, String providerType, String subject, String providerTeamId, @Nullable Long accountId) {
        if (!carriesTeam(providerType, providerTeamId)) return List.of();
        return jdbc.query(
                """
                SELECT there.id FROM integration_server there
                WHERE there.type = ? AND NOT EXISTS (""" + LINK_THERE + "(i.account_id = ? OR " + SIGNED_IN + ")) ORDER BY there.id",
                (rs, row) -> new PersonIdentity(rs.getLong(1), subject, providerTeamId),
                providerType,
                subject,
                providerTeamId,
                Objects.requireNonNullElse(accountId, -1L));
    }

    /** The accounts that link the person at the other addresses, in ID order. */
    static List<Long> accounts(JdbcOperations jdbc, PersonIdentity identity) {
        if (identity.teamId() == null) return List.of();
        return jdbc
                .query(
                        """
                SELECT DISTINCT p.type, i.account_id
                FROM identity i JOIN integration_server p ON i.provider_id = p.id
                JOIN integration_server own ON own.type = p.type AND own.id <> p.id
                WHERE own.id = ? AND i.provider_user_key = ? AND i.provider_team_id = ? ORDER BY i.account_id
                """,
                        (rs, row) -> Map.entry(Objects.requireNonNull(rs.getString(1)), rs.getLong(2)),
                        identity.providerId(),
                        identity.subject(),
                        identity.providerTeamId())
                .stream()
                .filter(link -> carriesTeam(link.getKey(), identity.providerTeamId()))
                .map(Map.Entry::getValue)
                .toList();
    }

    /**
     * The person's accounts at {@link #others} that no one signed in to, in ID order. A sync after a team's move lists the
     * same person again in such an account. It ends in the transaction that admits the person's erasure. One transaction
     * can act for only one owner, so the account's own request starts with the hourly purge of each deleting account.
     *
     * <p>It leaves out such an account at an address that the erasure leaves out.
     */
    static List<Long> unclaimedAccounts(JdbcOperations jdbc, PersonScope person) {
        return person.identities().stream()
                .flatMap(identity -> others(jdbc, identity, person.accountId()).stream())
                .flatMap(other -> jdbc
                        .queryForList(
                                """
                        SELECT a.id FROM identity i JOIN account a ON a.id = i.account_id
                        WHERE i.provider_id = ? AND i.provider_user_key = ? AND i.provider_team_id = ? AND\s""" + NEVER_SIGNED_IN,
                                Long.class,
                                other.providerId(),
                                other.subject(),
                                other.providerTeamId())
                        .stream())
                .map(Objects::requireNonNull)
                .filter(account -> !account.equals(person.accountId()))
                .distinct()
                .sorted()
                .toList();
    }

    /**
     * Locks every account that the start of an erasure changes or relies on, all at once and in the order of their ids. The block
     * or the demotion of an account does the same, so one can wait for the other, but they cannot deadlock.
     */
    static void lockAccounts(JdbcOperations jdbc, Set<Long> ids) {
        jdbc.queryForList(
                "SELECT id FROM account WHERE id=ANY(?) ORDER BY id FOR NO KEY UPDATE",
                Long.class,
                new SqlArrayValue("bigint", ids.toArray()));
    }

    /** The identities whose writers an erasure waits for: the person's, and those of {@link #unclaimedAccounts}. */
    static List<PersonIdentity> heldForErasure(JdbcOperations jdbc, PersonScope person) {
        return Stream.concat(person.identities().stream(), identitiesOf(jdbc, unclaimedAccounts(jdbc, person)).stream())
                .distinct()
                .toList();
    }

    private static List<PersonIdentity> identitiesOf(JdbcOperations jdbc, List<Long> accountIds) {
        if (accountIds.isEmpty()) return List.of();
        return jdbc.query(
                "SELECT provider_id, provider_user_key, provider_team_id FROM identity WHERE account_id = ANY(?)",
                (rs, row) -> PersonIdentity.of(
                        rs.getLong(1),
                        Objects.requireNonNull(rs.getString(2)),
                        Objects.requireNonNull(rs.getString(3))),
                new SqlArrayValue("bigint", accountIds.toArray()));
    }

    /**
     * Writes the restrictions that an erasure placed at another address of a team to this address too. It needs no
     * active request: only the identity that the request names belongs to it.
     */
    static void inheritRestrictions(JdbcOperations jdbc, long providerId, String providerType) {
        if (IdentityProviderType.providerTeamIdFor(providerType) != IdentityProviderType.ProviderTeamId.OPTIONAL)
            return;
        var erased = jdbc.query(
                """
                SELECT DISTINCT r.provider_user_key, r.provider_team_id FROM identity_restriction r
                JOIN integration_server p ON r.provider_id = p.id
                WHERE p.type = ? AND p.id <> ? AND r.kind = 'ERASED' AND r.provider_team_id <> ''
                """,
                (rs, row) -> PersonIdentity.of(
                        providerId, Objects.requireNonNull(rs.getString(1)), Objects.requireNonNull(rs.getString(2))),
                providerType,
                providerId);
        for (var identity : erased)
            jdbc.update(
                    """
                INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)
                SELECT gen_random_uuid(),there.id,?,?,'ERASED' FROM integration_server there
                WHERE there.id = ? AND NOT EXISTS (""" + LINK_THERE + SIGNED_IN
                            + ") ON CONFLICT(provider_id,provider_user_key,provider_team_id,kind) DO NOTHING",
                    identity.subject(),
                    identity.providerTeamId(),
                    providerId,
                    identity.subject(),
                    identity.providerTeamId());
    }

    /** Writes the restriction of {@code identity} to the person's other addresses, for an erasure of {@code accountId}. */
    static void restrictOthers(JdbcOperations jdbc, PersonIdentity identity, @Nullable Long accountId) {
        for (var other : others(jdbc, identity, accountId)) restrict(jdbc, other);
    }

    static void restrict(JdbcOperations jdbc, PersonIdentity identity) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (gen_random_uuid(),?,?,?,'ERASED')"
                        + " ON CONFLICT(provider_id,provider_user_key,provider_team_id,kind) DO NOTHING",
                identity.providerId(),
                identity.subject(),
                identity.providerTeamId());
    }
}
