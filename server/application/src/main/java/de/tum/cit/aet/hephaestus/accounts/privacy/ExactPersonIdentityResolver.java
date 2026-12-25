package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderPersonLookup;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.ProviderNamespace;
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
import java.util.stream.Stream;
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
public class ExactPersonIdentityResolver implements PersonIdentityResolver {

    private final JdbcTemplate jdbc;
    private final List<ProviderPersonLookup> mirrors;

    // Source attribution can consult this resolver for current account controls.
    private final ObjectProvider<PersonSourceIdentityContributor> sourceOwners;

    public ExactPersonIdentityResolver(
            JdbcTemplate jdbc,
            ObjectProvider<PersonSourceIdentityContributor> sourceOwners,
            List<ProviderPersonLookup> mirrors) {
        this.jdbc = jdbc;
        this.mirrors = List.copyOf(mirrors);
        this.sourceOwners = sourceOwners;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Provider> providers() {
        return jdbc.query(
                "SELECT id,type,server_url FROM identity_provider ORDER BY type,server_url,id",
                ExactPersonIdentityResolver::provider);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Provider> providersOf(PersonScope person) {
        return jdbc.query(
                "SELECT id,type,server_url FROM identity_provider WHERE id = ANY(?)",
                ExactPersonIdentityResolver::provider,
                providerIds(person.identities()));
    }

    /** Every provider of a type that {@code identities} have: only these can be another row of the same provider. */
    private List<Provider> providersLike(Collection<PersonIdentity> identities) {
        return jdbc.query(
                "SELECT id,type,server_url FROM identity_provider"
                        + " WHERE type IN (SELECT type FROM identity_provider WHERE id = ANY(?))",
                ExactPersonIdentityResolver::provider,
                providerIds(identities));
    }

    private static SqlArrayValue providerIds(Collection<PersonIdentity> identities) {
        return new SqlArrayValue(
                "bigint",
                identities.stream().map(PersonIdentity::providerId).distinct().toArray());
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
        Set<PersonIdentity> identities = new LinkedHashSet<>(List.of(identity));
        var providers = providersLike(identities);
        includeEquivalentProviders(identities, providers);
        Set<Long> owners = new LinkedHashSet<>();
        for (var exact : identities) owners.addAll(linkedOwners(exact, providers));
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
        var providers = providersLike(identities);
        includeEquivalentProviders(identities, providers);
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
                    "SELECT provider_id, provider_user_key, NULLIF(provider_team_id,'') AS team_id FROM identity WHERE account_id = ?",
                    (rs, row) -> new PersonIdentity(
                            rs.getLong("provider_id"),
                            Objects.requireNonNull(rs.getString("provider_user_key")),
                            rs.getString("team_id")),
                    resolvedAccount));
        }
        // A provider alias committed since the first read joins the scope. Provider rows are only ever added, and their
        // type and origin never change, so every later check against these rows answers as a lookup of its row would.
        providers = providersLike(identities);
        includeEquivalentProviders(identities, providers);
        // An account-only request also covers Outline mirrors without a team key.
        // A supplied scope, including one used to revalidate a preview, keeps its team keys.
        if (supplied.isEmpty()) {
            for (PersonIdentity identity : List.copyOf(identities)) {
                if (IdentityProviderType.providerTeamIdFor(validateProvider(identity, providers))
                        == IdentityProviderType.ProviderTeamId.OPTIONAL)
                    identities.add(new PersonIdentity(identity.providerId(), identity.subject(), null));
            }
        }
        List<Long> users = new ArrayList<>();
        for (PersonIdentity identity : identities) {
            String type = validateProvider(identity, providers);
            for (var mirror : mirrors)
                if (mirror.providerTypes().contains(type)) users.addAll(mirror.mirrorIds(identity));
            // Check every link again, including closure additions and disabled links. An account
            // with an internally conflicting link must not widen an erasure request silently.
            List<Long> linked = linkedOwners(identity, providers);
            if (linked.stream().anyMatch(owner -> !owner.equals(resolvedAccount))) {
                throw conflict("A provider identity is linked to another account. Resolve the link conflict first.");
            }
        }
        List<PersonIdentity> ordered = identities.stream()
                .sorted(Comparator.comparingLong(PersonIdentity::providerId)
                        .thenComparing(PersonIdentity::subject)
                        .thenComparing(i -> Objects.requireNonNullElse(i.teamId(), "")))
                .toList();
        var userIds = users.stream().distinct().sorted().toList();
        var names = mirrors.stream()
                .flatMap(mirror -> mirror.names(userIds).stream())
                .distinct()
                .sorted()
                .toList();
        return withSources(new PersonScope(resolvedAccount, ordered, userIds, names));
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PersonScope atEveryAddress(PersonScope person) {
        var others = person.identities().stream()
                .flatMap(identity -> TeamPersonAddresses.others(jdbc, identity, person.accountId()).stream())
                .filter(identity -> !person.identities().contains(identity))
                .distinct()
                .toList();
        if (others.isEmpty()) return person;
        var sources = withSources(new PersonScope(null, others, List.of()));
        return new PersonScope(
                person.accountId(),
                union(person.identities(), others),
                person.userIds(),
                union(person.conversationIds(), sources.conversationIds()),
                union(person.outlineDocumentIds(), sources.outlineDocumentIds()),
                union(person.scmArtifactIds(), sources.scmArtifactIds()),
                person.derivedJobIds(),
                person.names(),
                person.derivedResultIds());
    }

    private static <T> List<T> union(List<T> first, List<T> second) {
        return Stream.concat(first.stream(), second.stream()).distinct().toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> accountsAtOtherAddresses(PersonIdentity identity) {
        return TeamPersonAddresses.accounts(jdbc, identity);
    }

    /** Adds the sources that name the identities of {@code primary}. */
    private PersonScope withSources(PersonScope primary) {
        Set<Long> conversations = new LinkedHashSet<>();
        Set<Long> documents = new LinkedHashSet<>();
        Set<Long> scmSources = new LinkedHashSet<>();
        for (var owner : sourceOwners.orderedStream().toList()) {
            var ids = owner.sourceIds(primary);
            switch (owner.scope()) {
                case CONVERSATIONS -> conversations.addAll(ids);
                case DOCUMENTS -> documents.addAll(ids);
                case SCM_SOURCES -> scmSources.addAll(ids);
                // The work stays with the team after an erasure. A person's scope has no team item bucket.
                case TEAM_ITEMS -> {}
                // The store of captured work finds it by the account.
                case CAPTURED_WORK -> {}
            }
        }
        return new PersonScope(
                primary.accountId(),
                primary.identities(),
                primary.userIds(),
                conversations.stream().sorted().toList(),
                documents.stream().sorted().toList(),
                scmSources.stream().sorted().toList(),
                List.of(),
                primary.names(),
                List.of());
    }

    /** Provider rows may retain different spellings of the same exact network origin. */
    private void includeEquivalentProviders(Set<PersonIdentity> identities, List<Provider> instances) {
        for (var identity : List.copyOf(identities)) {
            validateProvider(identity, instances);
            var selected = instances.stream()
                    .filter(provider -> provider.id() == identity.providerId())
                    .findFirst()
                    .orElseThrow(() -> invalid("The provider instance id does not exist"));
            var origin = ProviderNamespace.of(selected.type(), selected.serverUrl());
            if (origin.isEmpty())
                throw conflict("The provider instance has no valid origin. Repair its exact instance key.");
            // Copies of a person's words are keyed by origin. Two paths can address the same copies
            // even if no login ever registered the bare origin.
            var aliases = instances.stream()
                    .filter(candidate -> candidate.type().equals(selected.type())
                            && origin.equals(ProviderNamespace.of(candidate.type(), candidate.serverUrl())))
                    .toList();
            if (aliases.stream()
                    .anyMatch(alias -> aliases.stream()
                            .anyMatch(other ->
                                    !ProviderNamespace.same(selected.type(), alias.serverUrl(), other.serverUrl())))) {
                throw conflict("The login origin matches multiple paths. Check the stored provider URLs.");
            }
            for (var alias : aliases) {
                identities.add(new PersonIdentity(alias.id(), identity.subject(), identity.teamId()));
            }
        }
    }

    private List<Long> linkedOwners(PersonIdentity identity, List<Provider> providers) {
        String type = validateProvider(identity, providers);
        // An instance-only Outline request checks all verified teams; a supplied team stays exact.
        boolean instanceIdentity =
                IdentityProviderType.providerTeamIdFor(type) == IdentityProviderType.ProviderTeamId.OPTIONAL
                        && identity.teamId() == null;
        return jdbc.query(
                "SELECT DISTINCT account_id FROM identity WHERE provider_id=? AND provider_user_key=? AND (provider_team_id=COALESCE(?,'') OR ?)",
                (rs, row) -> rs.getLong(1),
                identity.providerId(),
                identity.subject(),
                identity.teamId(),
                instanceIdentity);
    }

    private boolean accountExists(long accountId) {
        return !jdbc.queryForList("SELECT id FROM account WHERE id = ?", Long.class, accountId)
                .isEmpty();
    }

    /**
     * Validates {@code identity} against provider rows that the read already holds. A row is only ever added, and its type
     * and origin never change, so this answers as a lookup of the identity's own row would. A row those rows lack may
     * have committed since they were read, so it is looked up on its own, as every check did before.
     */
    private String validateProvider(PersonIdentity identity, List<Provider> providers) {
        var provider = providers.stream()
                .filter(candidate -> candidate.id() == identity.providerId())
                .findFirst()
                .orElseGet(() -> providerRow(identity.providerId()));
        String type = provider.type();
        var providerTeamId = IdentityProviderType.providerTeamIdFor(type);
        if (providerTeamId == IdentityProviderType.ProviderTeamId.REQUIRED) {
            if (!provider.serverUrl().equals("https://slack.com"))
                throw invalid("A Slack identity requires the configured https://slack.com provider instance");
            if (identity.teamId() == null) {
                throw invalid("A Slack identity requires its native Slack workspace id");
            }
        } else if (providerTeamId == IdentityProviderType.ProviderTeamId.NONE && identity.teamId() != null) {
            throw invalid("Only Slack and Outline identities accept a native workspace id");
        }
        return type;
    }

    private Provider providerRow(long providerId) {
        List<Provider> rows = jdbc.query(
                "SELECT id,type,server_url FROM identity_provider WHERE id = ?",
                ExactPersonIdentityResolver::provider,
                providerId);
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
