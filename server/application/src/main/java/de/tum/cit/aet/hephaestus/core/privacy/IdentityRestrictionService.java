package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonFeedbackSuppression;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProviderInstanceRegistered;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonResultSuppression;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SourceSuppression;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SourceSuppressionCause;
import de.tum.cit.aet.hephaestus.core.security.ProviderNamespace;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
        implements SourceSuppressionCause, PersonFeedbackSuppression, PersonResultSuppression {
    private static final Logger log = LoggerFactory.getLogger(IdentityRestrictionService.class);
    /** The stores whose frozen rows are results: those an erasure deletes, and those whose text it clears. */
    private static final List<String> FROZEN_RESULTS = List.of("result", "migrated_result_text");

    private final JdbcTemplate jdbc;
    private final PersonDataCopyFence copies;
    private final List<PersonSourceIdentityContributor> sourceOwners;
    private final PrivacyJournal journal;
    /** The kinds whose missing owner this process logged already, so a read of many sources logs it once. */
    private final Set<String> ownerlessKindsLogged = ConcurrentHashMap.newKeySet();

    public IdentityRestrictionService(
            JdbcTemplate jdbc,
            List<PersonSourceIdentityContributor> sourceOwners,
            PersonDataCopyFence copies,
            PrivacyJournal journal) {
        var kinds = sourceOwners.stream()
                .flatMap(owner -> owner.itemKinds().stream())
                .toList();
        if (kinds.size() != new HashSet<>(kinds).size()) {
            throw new IllegalStateException("Each item kind requires exactly one person source attribution owner");
        }
        this.jdbc = jdbc;
        this.copies = copies;
        this.sourceOwners = List.copyOf(sourceOwners);
        this.journal = journal;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onProviderInstanceRegistered(PersonProviderInstanceRegistered event) {
        copies.holdForCapture();
        inheritProviderControls(jdbc, event.providerId());
    }

    static void inheritProviderControls(JdbcOperations jdbc, long providerId) {
        // A registered provider row needs an exact origin, so its controls can be compared with its aliases.
        if (instance(jdbc, providerId).origin().isEmpty())
            throw new IllegalStateException("Provider controls require an exact valid origin");
        for (long alias : equivalentProviders(jdbc, providerId)) {
            jdbc.update("""
                INSERT INTO identity_restriction(id,provider_id,provider_user_key,team_key,kind,active_request_id)
                SELECT gen_random_uuid(),?,provider_user_key,team_key,kind,active_request_id
                FROM identity_restriction WHERE provider_id=?
                ON CONFLICT(provider_id,provider_user_key,team_key,kind) DO NOTHING
                """, providerId, alias);
        }
    }

    /**
     * The other provider rows of the same type whose namespace equals this row's, in ID order. A restriction exists on
     * each of them, so an exact match on {@code provider_id} finds it whichever alias a writer or reader holds (#6185).
     * A row with no valid origin is equivalent to no other row.
     *
     * <p>Rows are aliases when their origins are equal and their paths are equal or one of them is empty. Login
     * registration stores a bare origin, while a GitLab connection can hold the configured default with a path, so a
     * bare origin and a path name one instance. Two different non-empty paths are two instances and never aliases. The
     * rule rests on one GitLab instance per deployment: it cannot tell an instance at the bare origin from another under
     * a path on the same host, which the product cannot register today.
     */
    public static List<Long> equivalentProviders(JdbcOperations jdbc, long providerId) {
        var target = instance(jdbc, providerId);
        if (target.origin().isEmpty()) return List.of();
        return jdbc
                .query(
                        "SELECT id,server_url FROM identity_provider WHERE type=? AND id<>? ORDER BY id",
                        (rs, row) -> new ProviderAlias(
                                rs.getLong(1),
                                ProviderNamespace.of(target.type(), rs.getString(2)),
                                path(rs.getString(2))),
                        target.type(),
                        providerId)
                .stream()
                .filter(alias -> alias.origin().isPresent() && alias.origin().equals(target.origin()))
                .filter(alias -> alias.path().equals(target.path())
                        || alias.path().isEmpty()
                        || target.path().isEmpty())
                .map(ProviderAlias::id)
                .toList();
    }

    private static ProviderInstance instance(JdbcOperations jdbc, long providerId) {
        var instance = jdbc.query(
                "SELECT type,server_url FROM identity_provider WHERE id=?",
                (rs, row) -> {
                    String type = Objects.requireNonNull(rs.getString(1));
                    return new ProviderInstance(
                            type, ProviderNamespace.of(type, rs.getString(2)), path(rs.getString(2)));
                },
                providerId);
        if (instance.size() != 1) throw new IllegalStateException("The exact provider namespace does not exist");
        return instance.getFirst();
    }

    /** The URL's path without trailing slashes; empty for a bare origin or a URL that cannot be read. */
    private static String path(@Nullable String serverUrl) {
        if (serverUrl == null) return "";
        try {
            String path = new URI(serverUrl.trim()).getPath();
            if (path == null) return "";
            int end = path.length();
            while (end > 0 && path.charAt(end - 1) == '/') end--;
            return path.substring(0, end);
        } catch (URISyntaxException unreadable) {
            return "";
        }
    }

    private record ProviderInstance(String type, Optional<String> origin, String path) {}

    private record ProviderAlias(long id, Optional<String> origin, String path) {}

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
                        "INSERT INTO identity_restriction(id, provider_id, provider_user_key, team_key,"
                                + " kind) VALUES (?,?,?,?,'ERASED') ON"
                                + " CONFLICT(provider_id,provider_user_key,team_key,kind) DO NOTHING",
                        UUID.randomUUID(),
                        provider,
                        i.subject(),
                        team);
                UUID owner = jdbc.queryForObject(
                        "SELECT active_request_id FROM identity_restriction WHERE provider_id=?"
                                + " AND provider_user_key=? AND team_key=? AND kind='ERASED' FOR"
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
                                + " provider_user_key=? AND team_key=? AND kind='ERASED'",
                        requestId,
                        provider,
                        i.subject(),
                        team);
            }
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
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Set<UUID> suppressedResultsInSnapshot(Collection<UUID> resultIds) {
        return frozenRows(FROZEN_RESULTS, resultIds);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Set<UUID> suppressedTrialsInSnapshot(Collection<UUID> trialIds) {
        return frozenRows(List.of("trial"), trialIds);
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
        return new NamedParameterJdbcTemplate(jdbc)
                        .query("""
            SELECT a.id, p.server_url, requested.server_url, a.status IN ('DELETING','DELETED') AS deleting, p.type
            FROM account a
            LEFT JOIN identity i ON i.account_id=a.id
            LEFT JOIN identity_provider requested ON requested.id=i.provider_id
            LEFT JOIN identity_provider p ON p.type=requested.type
            LEFT JOIN identity_restriction s ON s.provider_id=p.id
              AND s.provider_user_key=i.provider_user_key AND s.kind='ERASED'
              AND (s.team_key=i.team_key OR (p.type='OUTLINE' AND s.team_key=''))
            WHERE a.id IN (:accountIds) AND (a.status IN ('DELETING','DELETED') OR s.id IS NOT NULL)
            """, Map.of("accountIds", accountIds), (rs, row) -> {
                            String type = rs.getString(5);
                            boolean suppressed = rs.getBoolean(4)
                                    || (type != null && ProviderNamespace.same(type, rs.getString(2), rs.getString(3)));
                            return new AccountRestriction(rs.getLong(1), suppressed);
                        })
                        .stream()
                        .filter(AccountRestriction::suppressed)
                        .map(AccountRestriction::accountId)
                        .collect(Collectors.toUnmodifiableSet());
    }

    private record AccountRestriction(long accountId, boolean suppressed) {}

    @Override
    public boolean isSourceSuppressed(long workspaceId, String itemKind, long sourceId) {
        return sourceSuppression(workspaceId, itemKind, sourceId).suppressed();
    }

    @Override
    public SourceSuppression sourceSuppression(long workspaceId, String itemKind, long sourceId) {
        var owner = owner(itemKind);
        if (owner == null) return SourceSuppression.ATTRIBUTION_UNKNOWN;
        return restricted(owner, workspaceId, itemKind, List.of(sourceId)).isEmpty()
                ? SourceSuppression.NONE
                : SourceSuppression.PERSON_RESTRICTED;
    }

    /**
     * A source is suppressed when any person its attribution names is: each person is checked once for all sources. A
     * kind that no owner attributes fails closed: no one can tell whom its sources name, so every one is suppressed.
     * A caller must therefore only withhold a suppressed source, never delete it or record a restriction from it.
     */
    @Override
    public Set<Long> suppressedSources(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return Set.of();
        var owner = owner(itemKind);
        return owner == null ? Set.copyOf(sourceIds) : restricted(owner, workspaceId, itemKind, sourceIds);
    }

    /** The one owner of the kind, or null when none attributes it, logged once for each kind in this process. */
    private @Nullable PersonSourceIdentityContributor owner(String itemKind) {
        var owners = sourceOwners.stream()
                .filter(owner -> owner.itemKinds().contains(itemKind))
                .toList();
        if (owners.size() > 1) throw new IllegalStateException("Duplicate person source attribution owner");
        if (owners.isEmpty()) {
            if (!ownerlessKindsLogged.add(itemKind)) return null;
            // The kind alone: a source id, a person or an account must not reach the log.
            log.atError()
                    .addKeyValue("event.name", "person_data.source_owner_missing")
                    .addKeyValue("item.kind", itemKind)
                    .log("No person source attribution owner for an item kind; its sources are suppressed");
            return null;
        }
        return owners.getFirst();
    }

    /**
     * The sources among {@code sourceIds} whose attribution names a restricted person: an account that a restriction
     * holds, checked for all sources in one read, or a restricted native identity.
     */
    private Set<Long> restricted(
            PersonSourceIdentityContributor owner, long workspaceId, String itemKind, Collection<Long> sourceIds) {
        Set<Long> suppressed = new HashSet<>();
        var accounts = owner.accountsForSources(workspaceId, itemKind, sourceIds);
        var restrictedAccounts = suppressedAccountIds(
                accounts.values().stream().flatMap(Set::stream).collect(Collectors.toSet()));
        accounts.forEach((sourceId, named) -> {
            if (named.stream().anyMatch(restrictedAccounts::contains)) suppressed.add(sourceId);
        });
        var unsettled =
                sourceIds.stream().filter(id -> !suppressed.contains(id)).toList();
        if (unsettled.isEmpty()) return Set.copyOf(suppressed);
        Map<PersonIdentity, Boolean> people = new HashMap<>();
        owner.identitiesForSources(workspaceId, itemKind, unsettled).forEach((sourceId, identities) -> {
            if (identities.stream()
                    .anyMatch(identity -> people.computeIfAbsent(
                            identity, key -> isSuppressed(key.providerId(), key.subject(), key.teamId()))))
                suppressed.add(sourceId);
        });
        return Set.copyOf(suppressed);
    }
}
