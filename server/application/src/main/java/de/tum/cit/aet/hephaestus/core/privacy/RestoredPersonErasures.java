package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.core.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * The account side of the person step of an erasure recovery. An erasure that the restored database left unfinished
 * resumes, and an account that a replayed fact erased is erased again as its own deletion does: no administrator
 * decides.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
class RestoredPersonErasures {

    /** A delivered copy waits for an administrator to remove it. */
    static final String WAITING_FOR_ADMINISTRATOR = "EXTERNAL_COPIES_REQUIRE_REMOVAL";

    private static final String STORE_FAILURE = "STORE_ERASURE_FAILED";

    /**
     * The stops that recovery resumes, as Resume would: a store failure, whose retry the restore lost, and a frozen
     * selection that lacks data. A temporary store failure keeps the erasure erasing for the next pass.
     */
    private static final Set<String> RESUMABLE = Set.of(STORE_FAILURE, PersonDataSelectionIncomplete.FAILURE_CODE);

    private final PersonDataService service;
    private final PersonDataRequestRepository requests;
    private final JdbcTemplate jdbc;
    private final IssuedJwtRepository tokens;
    private final TransactionTemplate transactions;
    private final PersonDataRegistry registry;
    private final ObjectMapper mapper;

    boolean accountExists(long accountId) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM account WHERE id = ?)", Boolean.class, accountId));
    }

    /**
     * Whether the native identity needs nothing more: an erasure restricted it, and that erasure finished, or it is the
     * account's own request, which resumes on the account path. Only the request records the progress of an erasure.
     */
    boolean identityDone(PersonIdentity identity, long accountId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT EXISTS(
                    SELECT 1 FROM identity_restriction r
                    LEFT JOIN person_data_request q ON q.id = r.active_request_id
                    WHERE r.provider_id = ? AND r.provider_user_key = ? AND r.team_key = COALESCE(?, '')
                      AND r.kind = 'ERASED'
                      AND (r.active_request_id IS NULL
                           OR (q.scope_json IS NOT NULL AND (q.scope_json::jsonb) ->> 'accountId' = ?)))
                """,
                Boolean.class,
                identity.providerId(),
                identity.subject(),
                identity.teamId(),
                Long.toString(accountId)));
    }

    /** The restored account that links the native identity, if any. */
    @Nullable
    Long linkedAccount(PersonIdentity identity) {
        return jdbc.queryForList("""
                        SELECT account_id FROM identity
                        WHERE provider_id = ? AND provider_user_key = ? AND team_key = COALESCE(?, '')
                        """, Long.class, identity.providerId(), identity.subject(), identity.teamId()).stream()
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    /**
     * Admits the erasure of the account again: the identity hold, the request, the account in {@code DELETING} and every
     * token revoked. An unfinished request of the account is reused, and a stopped one resumes as {@link #resume} says.
     *
     * @return the request, or null when the restored database has no such account, or its erasure finished
     */
    @Nullable
    UUID admitAccount(long accountId) {
        return transactions.execute(status -> {
            if (!accountExists(accountId)) return null;
            PersonDataRequest admitted = service.admitAccountErasure(accountId);
            if (admitted == null) return null;
            PersonDataRequest request = requests.lock(admitted.getId()).orElseThrow();
            resumeStopped(request);
            if (jdbc.update("""
                            UPDATE account SET status = 'DELETING', deleted_at = COALESCE(deleted_at, CURRENT_TIMESTAMP),
                                version = version + 1
                            WHERE id = ? AND status NOT IN ('DELETING', 'DELETED')
                            """, accountId) != 0) {
                tokens.revokeAllForAccount(accountId, Instant.now(), IssuedJwt.RevokedReason.ACCOUNT_DELETED);
            }
            return request.getId();
        });
    }

    /**
     * The erasures that the restored database left unfinished: one still erasing, and one stopped for a reason that
     * {@link #resume} resumes. Only a request created at or before the recovery point existed in the restored database.
     */
    List<UUID> unfinished(Instant restorePoint) {
        return jdbc
                .queryForList(
                        """
                        SELECT id FROM person_data_request
                        WHERE (state = 'ERASING' OR (state = 'FAILED' AND failure_code IN (?, ?)))
                          AND created_at <= ?
                        ORDER BY created_at
                        """,
                        UUID.class,
                        STORE_FAILURE,
                        PersonDataSelectionIncomplete.FAILURE_CODE,
                        Timestamp.from(restorePoint))
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    /**
     * Resumes a stopped erasure as Resume does, with the same rebuild ({@link PersonDataService#rebuildStopped}): data
     * that matched the person after the admission is erased too. A copy outside Hephaestus that the rebuild found has no
     * confirmation, so the erasure waits for an administrator with its hold. Its new code keeps a later start from
     * resuming it without that confirmation.
     */
    void resume(UUID id) {
        transactions.executeWithoutResult(
                status -> resumeStopped(requests.lock(id).orElseThrow()));
    }

    private void resumeStopped(PersonDataRequest request) {
        String stop = request.getFailureCode();
        if (request.getState() != PersonDataRequest.State.FAILED || stop == null || !RESUMABLE.contains(stop)) return;
        if (service.rebuildStopped(request).isEmpty()) request.startErasure(request.getAdministratorAccountId());
        else request.setFailureCode(WAITING_FOR_ADMINISTRATOR);
        requests.saveAndFlush(request);
    }

    /**
     * Whether the request's selection or receipts name a store that this release does not know. A replica of a newer
     * release finishes such a request; this release leaves it, with its hold.
     */
    boolean deferredToNewerRelease(UUID id) {
        Set<String> inventory =
                registry.stores().stream().map(PersonDataContributor::store).collect(Collectors.toUnmodifiableSet());
        var stored =
                jdbc.queryForMap("SELECT selections_json, completed_json FROM person_data_request WHERE id = ?", id);
        for (String column : List.of("selections_json", "completed_json")) {
            Object json = stored.get(column);
            if (json == null) continue;
            for (String store : mapper.readTree(json.toString()).propertyNames())
                if (!inventory.contains(store)) return true;
        }
        return false;
    }
}
