package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAddresses;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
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

    public static void restrict(JdbcOperations jdbc, PersonIdentity identity) {
        jdbc.update("""
                INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)
                VALUES (gen_random_uuid(),?,?,?,'ERASED')
                ON CONFLICT(server_id,provider_user_key,provider_team_id,kind) DO NOTHING
                """, identity.serverId(), identity.subject(), identity.providerTeamId());
    }

    public void suppress(
            PersonScope scope,
            UUID requestId,
            boolean externalCopiesRemoved,
            boolean externalCopiesUnconfirmed,
            List<String> copyDigests) {
        for (PersonIdentity i : scope.identities()) {
            String team = Objects.requireNonNullElse(i.teamId(), "");
            long provider = i.serverId();
            restrict(jdbc, i);
            UUID owner = jdbc.queryForObject(
                    "SELECT active_request_id FROM identity_restriction WHERE server_id=?"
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
                    "UPDATE identity_restriction SET active_request_id=? WHERE server_id=? AND"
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
        if (scope.accountId() != null || !scope.identities().isEmpty())
            recordErasure(journal, requestId, scope, externalCopiesRemoved, externalCopiesUnconfirmed, copyDigests);
    }

    /** The first fact owns the admission receipt. Each additional batch carries the same decision and scope. */
    static void recordErasure(
            PrivacyJournal journal,
            UUID entryId,
            PersonScope scope,
            boolean removed,
            boolean unconfirmed,
            List<String> copyDigests) {
        int batch = PersonDataReplyDeletions.DIGESTS_PER_FACT;
        for (int from = 0; from == 0 || from < copyDigests.size(); from += batch) {
            Map<String, Object> refs = new HashMap<>();
            if (scope.accountId() != null) refs.put("accountId", scope.accountId());
            refs.put("identities", scope.identities());
            if (removed) refs.put("externalCopiesRemoved", true);
            if (unconfirmed) refs.put("externalCopiesUnconfirmed", true);
            if (!copyDigests.isEmpty())
                refs.put("copyDigests", copyDigests.subList(from, Math.min(from + batch, copyDigests.size())));
            journal.record(from == 0 ? entryId : UUID.randomUUID(), PrivacyJournalKind.PERSON_ERASED, refs);
        }
    }

    public void release(UUID requestId) {
        jdbc.update("UPDATE identity_restriction SET active_request_id=NULL WHERE active_request_id=?", requestId);
    }
}
