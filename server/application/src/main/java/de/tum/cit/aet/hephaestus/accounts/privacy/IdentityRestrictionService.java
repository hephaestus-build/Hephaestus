package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProviderInstanceRegistered;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.security.ProviderNamespace;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@WorkspaceAgnostic("An instance-wide exact provider identity processing fence")
public class IdentityRestrictionService {
    private final JdbcTemplate jdbc;
    private final PersonDataCopyFence copies;
    private final PrivacyJournal journal;
    private final ErasedAddresses erasedAddresses;
    private final List<PersonAddresses> addressSources;

    public IdentityRestrictionService(
            JdbcTemplate jdbc,
            PersonDataCopyFence copies,
            PrivacyJournal journal,
            ErasedAddresses erasedAddresses,
            List<PersonAddresses> addressSources) {
        this.jdbc = jdbc;
        this.copies = copies;
        this.journal = journal;
        this.erasedAddresses = erasedAddresses;
        this.addressSources = addressSources;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onProviderInstanceRegistered(PersonProviderInstanceRegistered event) {
        copies.holdForCapture();
        inheritProviderControls(jdbc, event.providerId());
    }

    /** The URL backfill must check which controls a new origin would inherit before registering it. */
    public static boolean hasConflictingServer(JdbcOperations jdbc, String kind, String origin) {
        var type = IdentityProviderType.valueOf(kind);
        return jdbc.queryForList("SELECT server_url FROM identity_provider WHERE type = ?", String.class, kind).stream()
                .anyMatch(url -> type.conflictsWithOrigin(origin, url));
    }

    public static void inheritProviderControls(JdbcOperations jdbc, long providerId) {
        // A registered provider row needs an exact origin, so its controls can be compared with its aliases.
        var provider = instance(jdbc, providerId);
        if (ProviderNamespace.of(provider.type(), provider.serverUrl()).isEmpty())
            throw new IllegalStateException("Provider controls require an exact valid origin");
        for (long alias : equivalentProviders(jdbc, providerId)) {
            jdbc.update("""
                INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind,active_request_id)
                SELECT gen_random_uuid(),?,provider_user_key,provider_team_id,kind,active_request_id
                FROM identity_restriction WHERE provider_id=?
                ON CONFLICT(provider_id,provider_user_key,provider_team_id,kind) DO NOTHING
                """, providerId, alias);
        }
        TeamPersonAddresses.inheritRestrictions(jdbc, providerId, provider.type());
    }

    /**
     * The other provider rows of the same type whose namespace equals this row's, in ID order. A restriction exists on
     * each of them, so an exact match on {@code provider_id} finds it whichever alias a writer or reader holds (#6185).
     * A row with no valid origin is equivalent to no other row.
     */
    public static List<Long> equivalentProviders(JdbcOperations jdbc, long providerId) {
        var target = instance(jdbc, providerId);
        return jdbc
                .query(
                        "SELECT id,server_url FROM identity_provider WHERE type=? AND id<>? ORDER BY id",
                        (rs, row) -> new ProviderAlias(rs.getLong(1), rs.getString(2)),
                        target.type(),
                        providerId)
                .stream()
                .filter(alias -> ProviderNamespace.same(target.type(), target.serverUrl(), alias.serverUrl()))
                .map(ProviderAlias::id)
                .toList();
    }

    private static ProviderInstance instance(JdbcOperations jdbc, long providerId) {
        var instance = jdbc.query(
                "SELECT type,server_url FROM identity_provider WHERE id=?",
                (rs, row) -> new ProviderInstance(Objects.requireNonNull(rs.getString(1)), rs.getString(2)),
                providerId);
        if (instance.size() != 1) throw new IllegalStateException("The exact provider namespace does not exist");
        return instance.getFirst();
    }

    private record ProviderInstance(String type, @Nullable String serverUrl) {}

    private record ProviderAlias(long id, @Nullable String serverUrl) {}

    public void suppress(
            PersonScope scope, UUID requestId, boolean externalCopiesRemoved, boolean externalCopiesUnconfirmed) {
        for (PersonIdentity i : scope.identities()) {
            String team = Objects.requireNonNullElse(i.teamId(), "");
            // Every equivalent provider row carries the restriction, so exact-match checks see it on any alias.
            var providers = new ArrayList<Long>();
            providers.add(i.providerId());
            providers.addAll(equivalentProviders(jdbc, i.providerId()));
            providers.sort(null);
            for (long provider : providers) {
                jdbc.update(
                        "INSERT INTO identity_restriction(id, provider_id, provider_user_key, provider_team_id,"
                                + " kind) VALUES (?,?,?,?,'ERASED') ON"
                                + " CONFLICT(provider_id,provider_user_key,provider_team_id,kind) DO NOTHING",
                        UUID.randomUUID(),
                        provider,
                        i.subject(),
                        team);
                UUID owner = jdbc.queryForObject(
                        "SELECT active_request_id FROM identity_restriction WHERE provider_id=?"
                                + " AND provider_user_key=? AND provider_team_id=? AND kind='ERASED' FOR"
                                + " UPDATE",
                        UUID.class,
                        provider,
                        i.subject(),
                        team);
                if (owner != null && !owner.equals(requestId))
                    throw new ResponseStatusException(
                            HttpStatus.CONFLICT, "An erasure request already owns an identity. Resume that request.");
                jdbc.update(
                        "UPDATE identity_restriction SET active_request_id=? WHERE provider_id=? AND"
                                + " provider_user_key=? AND provider_team_id=? AND kind='ERASED'",
                        requestId,
                        provider,
                        i.subject(),
                        team);
            }
            TeamPersonAddresses.restrictOthers(jdbc, i, scope.accountId());
        }
        // Now, because the erasure removes the addresses from the sources.
        for (var source : addressSources)
            source.onlyOf(scope)
                    .forEach((provider, addresses) ->
                            addresses.forEach(address -> erasedAddresses.keep(provider, address)));
        // The permanent restriction is the erasure decision, so its fact commits with it.
        Long accountId = scope.accountId();
        if (accountId != null || !scope.identities().isEmpty()) {
            Map<String, Object> refs = new HashMap<>();
            if (accountId != null) refs.put("accountId", accountId);
            refs.put("identities", scope.identities());
            if (externalCopiesRemoved) refs.put("externalCopiesRemoved", true);
            if (externalCopiesUnconfirmed) refs.put("externalCopiesUnconfirmed", true);
            journal.record(requestId, PrivacyJournalKind.PERSON_ERASED, refs);
        }
    }

    public void release(UUID requestId) {
        jdbc.update("UPDATE identity_restriction SET active_request_id=NULL WHERE active_request_id=?", requestId);
    }
}
