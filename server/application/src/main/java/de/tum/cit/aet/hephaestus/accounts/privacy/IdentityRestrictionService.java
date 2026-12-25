package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackSuppression;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProviderInstanceRegistered;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonResultSuppression;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.TrialSuppression;
import de.tum.cit.aet.hephaestus.platform.security.ProviderNamespace;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@WorkspaceAgnostic("An instance-wide exact provider identity processing fence")
public class IdentityRestrictionService
        implements TrialSuppression, PersonFeedbackSuppression, PersonResultSuppression {
    /** The stores whose frozen rows are results: those an erasure deletes, and those whose text it clears. */
    private static final List<String> FROZEN_RESULTS = List.of("result", "migrated_result_text");

    private final JdbcTemplate jdbc;
    private final PersonDataCopyFence copies;
    private final PrivacyJournal journal;

    public IdentityRestrictionService(JdbcTemplate jdbc, PersonDataCopyFence copies, PrivacyJournal journal) {
        this.jdbc = jdbc;
        this.copies = copies;
        this.journal = journal;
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

    @Override
    public boolean isSuppressed(long providerId, String subject, @Nullable String teamId) {
        // The one check, shared with the erasure triggers (#6185). Each equivalent provider row carries the
        // restriction, so a new provider row cannot reset a permanent native control.
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT public.person_identity_erased(?,?,?)",
                Boolean.class,
                providerId,
                subject,
                Objects.requireNonNullElse(teamId, "")));
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean isReviewJobSuppressed(UUID jobId) {
        return reviewJobsSuppressed(List.of(jobId)).contains(jobId);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Set<UUID> suppressedReviewJobs(Collection<UUID> jobIds) {
        return reviewJobsSuppressed(jobIds);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public Set<UUID> suppressedResults(Collection<UUID> resultIds) {
        return frozenRows(FROZEN_RESULTS, resultIds);
    }

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
    public boolean isTrialSuppressed(UUID trialId) {
        return !frozenRows(List.of("trial"), List.of(trialId)).isEmpty();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Set<UUID> suppressedResultsInSnapshot(Collection<UUID> resultIds) {
        return frozenRows(FROZEN_RESULTS, resultIds);
    }

    // Joins the caller's transaction: the account export reads it under its source fence (#5622).
    @Override
    @Transactional(readOnly = true)
    public Set<UUID> suppressedFeedback(Collection<UUID> feedbackIds) {
        return frozenRows(List.of("feedback"), feedbackIds);
    }

    /**
     * The ids among {@code ids} that an active request froze in the {@code id} column of one of the stores'
     * selections.
     */
    private Set<UUID> frozenRows(List<String> stores, Collection<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        // Each active request's selection is converted once, not once for each id.
        return Set.copyOf(jdbc.query(
                """
            SELECT DISTINCT frozen_id.id FROM person_data_request request
            CROSS JOIN unnest(CAST(? AS text[])) AS store(name)
            CROSS JOIN LATERAL jsonb_array_elements(
                COALESCE((request.selections_json::jsonb)->store.name->'rows', '[]'::jsonb)) AS frozen(row)
            JOIN unnest(CAST(? AS uuid[])) AS frozen_id(id) ON frozen.row->'columns'->>'id' = frozen_id.id::text
            WHERE request.state IN ('ERASING','FAILED') AND request.selections_json IS NOT NULL
            """,
                (rs, row) -> rs.getObject(1, UUID.class),
                new SqlArrayValue("text", stores.toArray()),
                new SqlArrayValue("uuid", ids.stream().distinct().toArray())));
    }

    private Set<UUID> reviewJobsSuppressed(Collection<UUID> jobIds) {
        if (jobIds.isEmpty()) return Set.of();
        return Set.copyOf(jdbc.query(
                """
            SELECT job.id FROM unnest(CAST(? AS uuid[])) AS job(id)
            WHERE EXISTS(SELECT 1 FROM person_data_request
              WHERE state IN ('ERASING','FAILED') AND selections_json IS NOT NULL
                AND ((selections_json::jsonb)->'review_job'->'rows' @> jsonb_build_array(
                        jsonb_build_object('columns', jsonb_build_object('id', job.id::text)))
                  OR (selections_json::jsonb)->'person_evidence_copy'->'rows' @> jsonb_build_array(
                        jsonb_build_object('columns', jsonb_build_object('job_id', job.id::text)))))
            """,
                (rs, row) -> rs.getObject(1, UUID.class),
                new SqlArrayValue("uuid", jobIds.stream().distinct().toArray())));
    }

    @Override
    public boolean isAccountSuppressed(long accountId) {
        return suppressedAccountIds(Set.of(accountId)).contains(accountId);
    }

    @Override
    public Set<Long> suppressedAccountIds(Collection<Long> accountIds) {
        if (accountIds.isEmpty()) return Set.of();
        // Restrictions already cover each alias. Joining back through every provider on the same host
        // would let a bare login origin connect two different legacy GitLab paths.
        return Set.copyOf(
                new NamedParameterJdbcTemplate(jdbc).queryForList("""
            SELECT DISTINCT a.id
            FROM account a
            LEFT JOIN identity i ON i.account_id=a.id
            WHERE a.id IN (:accountIds) AND (a.status IN ('DELETING','DELETED')
                OR public.person_identity_erased(i.provider_id, i.provider_user_key, i.provider_team_id))
            """, Map.of("accountIds", accountIds), Long.class));
    }
}
