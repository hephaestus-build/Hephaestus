package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@WorkspaceAgnostic("The identity can occur in several workspaces of this organization")
public class IdentityRestrictionService {
    private final JdbcTemplate jdbc;
    private final PrivacyJournal journal;
    private final ErasedAddressHashes erasedAddresses;
    private final List<PersonAddresses> addressSources;

    public IdentityRestrictionService(
            JdbcTemplate jdbc,
            PrivacyJournal journal,
            ErasedAddressHashes erasedAddresses,
            List<PersonAddresses> addressSources) {
        this.jdbc = jdbc;
        this.journal = journal;
        this.erasedAddresses = erasedAddresses;
        this.addressSources = addressSources;
    }

    static void restrict(JdbcOperations jdbc, PersonIdentity identity) {
        jdbc.update("""
                INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)
                VALUES (gen_random_uuid(),?,?,?,'ERASED')
                ON CONFLICT(provider_id,provider_user_key,provider_team_id,kind) DO NOTHING
                """, identity.providerId(), identity.subject(), identity.providerTeamId());
    }

    public void suppress(
            PersonScope scope, UUID requestId, boolean externalCopiesRemoved, boolean externalCopiesUnconfirmed) {
        for (PersonIdentity i : scope.identities()) {
            String team = Objects.requireNonNullElse(i.teamId(), "");
            long provider = i.providerId();
            restrict(jdbc, i);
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
        // Now, because the erasure removes the addresses from the sources.
        for (var source : addressSources)
            source.onlyOf(scope)
                    .forEach((provider, addresses) ->
                            addresses.forEach(address -> erasedAddresses.keep(provider, address, requestId)));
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
