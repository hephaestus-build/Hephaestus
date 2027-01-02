package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderPersonLookup;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Exact provider-key closure, including disabled links. Cached actor ids are never ownership proof. */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
public class ExactPersonIdentityResolver implements PersonIdentityResolver {

    private final JdbcTemplate jdbc;
    private final OwnerScope binding;
    private final List<ProviderPersonLookup> mirrors;

    // Source attribution can consult this resolver for current account controls.
    private final ObjectProvider<PersonDataRegistry> modules;

    public ExactPersonIdentityResolver(
            JdbcTemplate jdbc,
            OwnerScope binding,
            ObjectProvider<PersonDataRegistry> modules,
            List<ProviderPersonLookup> mirrors) {
        this.jdbc = jdbc;
        this.binding = binding;
        this.mirrors = List.copyOf(mirrors);
        this.modules = modules;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Provider> providers() {
        return jdbc.query(
                "SELECT id,type,server_url FROM integration_server ORDER BY type,server_url,id",
                ExactPersonIdentityResolver::provider);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Provider> providersOf(PersonScope person) {
        return providersFor(person.identities());
    }

    private List<Provider> providersFor(Collection<PersonIdentity> identities) {
        return jdbc.query(
                "SELECT id,type,server_url FROM integration_server WHERE id = ANY(?)",
                ExactPersonIdentityResolver::provider,
                serverIds(identities));
    }

    private static SqlArrayValue serverIds(Collection<PersonIdentity> identities) {
        return new SqlArrayValue(
                "bigint",
                identities.stream().map(PersonIdentity::serverId).distinct().toArray());
    }

    private static Provider provider(ResultSet rs, int row) throws SQLException {
        return new Provider(
                rs.getLong(1), Objects.requireNonNull(rs.getString(2)), Objects.requireNonNull(rs.getString(3)));
    }

    // A caller takes the conflict as an answer and goes on in its own transaction. Nothing is written here to undo.
    @Override
    @Transactional(
            readOnly = true,
            isolation = Isolation.REPEATABLE_READ,
            noRollbackFor = ResponseStatusException.class)
    public Optional<Long> accountFor(PersonIdentity identity) {
        var owners = linkedOwners(identity, List.of(providerRow(identity.serverId())));
        if (owners.size() > 1) throw conflict("The exact provider identity is linked to different accounts.");
        return owners.stream().findFirst();
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PersonScope resolve(@Nullable Long accountId, List<PersonIdentity> supplied) {
        if (accountId == null && supplied.isEmpty()) {
            throw invalid("Supply an account id or at least one exact provider identity");
        }
        if (supplied.size() > MAX_SUPPLIED_IDENTITIES) {
            throw invalid("Supply no more than " + MAX_SUPPLIED_IDENTITIES + " provider identities");
        }
        if (accountId != null && (accountId <= 0 || !accountExists(accountId))) {
            throw invalid("The account id does not exist");
        }
        Set<PersonIdentity> identities = new LinkedHashSet<>(supplied);
        var providers = providersFor(identities);
        Set<Long> owners = new LinkedHashSet<>();
        if (accountId != null) {
            owners.add(accountId);
        }
        for (PersonIdentity identity : identities) {
            owners.addAll(linkedOwners(identity, providers));
        }
        if (owners.size() > 1) {
            throw conflict("The supplied identities belong to different accounts. Correct the exact identity scope.");
        }
        Long resolvedAccount = owners.stream().findFirst().orElse(null);
        if (resolvedAccount != null) {
            identities.addAll(jdbc.query(
                    "SELECT server_id, provider_user_key, NULLIF(provider_team_id,'') AS team_id FROM identity WHERE account_id = ?",
                    (rs, row) -> new PersonIdentity(
                            rs.getLong("server_id"),
                            Objects.requireNonNull(rs.getString("provider_user_key")),
                            rs.getString("team_id")),
                    resolvedAccount));
        }
        providers = providersFor(identities);
        // An account-only request also covers Outline mirrors without a team key.
        // A supplied scope, including one used to revalidate a preview, keeps its team keys.
        if (supplied.isEmpty()) {
            for (PersonIdentity identity : List.copyOf(identities)) {
                if (IdentityProviderType.providerTeamIdFor(validateProvider(identity, providers))
                        == IdentityProviderType.ProviderTeamId.OPTIONAL)
                    identities.add(new PersonIdentity(identity.serverId(), identity.subject(), null));
            }
        }
        List<Long> users = new ArrayList<>();
        for (PersonIdentity identity : identities) {
            validateProvider(identity, providers);
            for (var mirror : mirrors) users.addAll(mirror.mirrorIds(identity));
            // Check every link again, including closure additions and disabled links. An account
            // with an internally conflicting link must not widen an erasure request silently.
            List<Long> linked = linkedOwners(identity, providers);
            if (linked.stream().anyMatch(owner -> !owner.equals(resolvedAccount))) {
                throw conflict("A provider identity is linked to another account. Resolve the link conflict first.");
            }
        }
        List<PersonIdentity> ordered = identities.stream()
                .sorted(Comparator.comparingLong(PersonIdentity::serverId)
                        .thenComparing(PersonIdentity::subject)
                        .thenComparing(i -> Objects.requireNonNullElse(i.teamId(), "")))
                .toList();
        var userIds = users.stream().distinct().sorted().toList();
        var names = mirrors.stream()
                .flatMap(mirror -> mirror.names(userIds).stream())
                .distinct()
                .sorted()
                .toList();
        // The stores of an integration show a person's rows only after this, and an integration never binds an owner.
        binding.ofPerson(resolvedAccount, ordered);
        return modules.getObject().withSources(Owner.WORK, new PersonScope(resolvedAccount, ordered, userIds, names));
    }

    private List<Long> linkedOwners(PersonIdentity identity, List<Provider> providers) {
        String type = validateProvider(identity, providers);
        // An instance-only Outline request checks all verified teams; a supplied team stays exact.
        boolean instanceIdentity =
                IdentityProviderType.providerTeamIdFor(type) == IdentityProviderType.ProviderTeamId.OPTIONAL
                        && identity.teamId() == null;
        return jdbc.query(
                "SELECT DISTINCT account_id FROM identity WHERE server_id=? AND provider_user_key=? AND (provider_team_id=COALESCE(?,'') OR ?)",
                (rs, row) -> rs.getLong(1),
                identity.serverId(),
                identity.subject(),
                identity.teamId(),
                instanceIdentity);
    }

    private boolean accountExists(long accountId) {
        return !jdbc.queryForList("SELECT id FROM account WHERE id = ?", Long.class, accountId)
                .isEmpty();
    }

    private String validateProvider(PersonIdentity identity, List<Provider> providers) {
        var provider = providers.stream()
                .filter(candidate -> candidate.id() == identity.serverId())
                .findFirst()
                .orElseThrow(() -> invalid("The provider instance id does not exist"));
        String type = provider.type();
        var providerTeamId = IdentityProviderType.providerTeamIdFor(type);
        if (providerTeamId == IdentityProviderType.ProviderTeamId.REQUIRED) {
            if (!ServerAddress.same(provider.serverUrl(), "https://slack.com"))
                throw invalid("A Slack identity requires the configured https://slack.com provider instance");
            if (identity.teamId() == null) {
                throw invalid("A Slack identity requires its native Slack workspace id");
            }
        } else if (providerTeamId == IdentityProviderType.ProviderTeamId.NONE && identity.teamId() != null) {
            throw invalid("Only Slack and Outline identities accept a native workspace id");
        }
        if (Set.of("GITHUB", "GITLAB").contains(type) && !isAccountNumber(identity.subject()))
            throw invalid("A GitHub or GitLab identity requires a canonical native numeric user id");
        return type;
    }

    private static boolean isAccountNumber(String subject) {
        try {
            long number = Long.parseLong(subject);
            return number > 0 && Long.toString(number).equals(subject);
        } catch (NumberFormatException notANumber) {
            return false;
        }
    }

    private Provider providerRow(long serverId) {
        List<Provider> rows = jdbc.query(
                "SELECT id,type,server_url FROM integration_server WHERE id = ?",
                ExactPersonIdentityResolver::provider,
                serverId);
        if (rows.size() != 1) throw invalid("The provider instance id does not exist");
        return rows.getFirst();
    }

    private static ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }
}
