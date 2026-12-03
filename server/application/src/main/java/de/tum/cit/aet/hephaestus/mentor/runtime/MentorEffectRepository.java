package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The SQL of a person's effect rows. Only {@link MentorEffects} writes them, inside intake's or the commit's
 * transaction, which already holds the account's owner row and the request. No statement here locks an outbox action:
 * the wire proof takes the action before the request, so a runtime transaction never takes one after it.
 */
@WorkspaceAgnostic("The mentor's rows are account-owned; row-level security scopes them to the bound account")
interface MentorEffectRepository extends Repository<MentorEffect, UUID> {
    /** 0 when the key's effect exists: the first writer's effect stays, so a replay adds nothing. */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_effect(id, account_id, owner_kind, workspace_id, request_id, request_version, effect_key,
                kind, audience_transport, audience_connection_id, audience_container_id, audience_thread_root,
                transport, route_team_id, route_channel_id, route_outbound_parent, route_source_ts, route_connection_id,
                route_linked_account_id, route_native_asker_id, route_fingerprint, scope_account_generation,
                scope_reader_epoch, scope_consent_epoch, scope_authority, scope_workspace_id,
                scope_workspace_generation, scope_binding_id, scope_binding_generation, scope_native_actor_id, basis_id,
                deadline, marker, delivery_generation, created_at)
            VALUES (:#{#e.id()}, :#{#e.account()}, 'PERSONAL', :#{#e.workspace()}, :#{#e.request()},
                :#{#e.requestVersion()}, :#{#e.key()}, :#{#e.kind()}, :#{#e.audienceTransport()},
                :#{#e.audienceConnection()}, :#{#e.audienceContainer()}, :#{#e.audienceThreadRoot()},
                :#{#e.transport()}, :#{#e.routeTeam()}, :#{#e.routeChannel()}, :#{#e.routeOutboundParent()},
                :#{#e.routeSourceTs()}, :#{#e.routeConnection()}, :#{#e.routeLinkedAccount()},
                :#{#e.routeNativeAsker()}, :#{#e.routeFingerprint()}, :#{#e.accountGeneration()},
                :#{#e.readerEpoch()}, :#{#e.consentEpoch()}, :#{#e.authority()}, :#{#e.scopeWorkspace()},
                :#{#e.scopeWorkspaceGeneration()}, :#{#e.scopeBinding()}, :#{#e.scopeBindingGeneration()},
                :#{#e.scopeNativeActor()}, :#{#e.basis()}, :#{#e.deadline()}, :#{#e.marker()},
                :#{#e.deliveryGeneration()}, clock_timestamp())
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insert(@Param("e") NewEffect e);

    /** Records the outbox action that carries the effect, once. */
    @Modifying
    @Query(value = """
            UPDATE mentor_effect SET action_id = :action
             WHERE id = :id AND account_id = :account AND owner_kind = 'PERSONAL' AND action_id IS NULL
            """, nativeQuery = true)
    int attachAction(@Param("id") UUID id, @Param("account") long account, @Param("action") UUID action);

    /**
     * Ends an unsent receipt before its action runs. The wire proof refuses an effect that already has an outcome, and
     * the outbox's settlement of the same refusal is a repeat that changes nothing.
     */
    @Modifying
    @Query(value = """
            UPDATE mentor_effect
               SET outcome = 'REFUSED', outcome_reason = 'SUPPRESSED', settled_at = clock_timestamp()
             WHERE id = :id AND account_id = :account AND owner_kind = 'PERSONAL' AND outcome IS NULL
            """, nativeQuery = true)
    int suppress(@Param("id") UUID id, @Param("account") long account);

    /**
     * Locks the person's notice on the binding and reads how it stands: {@code PENDING} while it has no outcome, then
     * {@code DELIVERED}, or {@code ENDED} for any other outcome. Empty when there is none.
     */
    @Query(value = """
            SELECT CASE WHEN outcome IS NULL THEN 'PENDING' WHEN outcome = 'DELIVERED' THEN 'DELIVERED' ELSE 'ENDED' END
              FROM mentor_effect
             WHERE account_id = :account AND owner_kind = 'PERSONAL' AND effect_key = :key
               FOR UPDATE
            """, nativeQuery = true)
    Optional<String> lockNotice(@Param("account") long account, @Param("key") String key);

    /** Deletes the person's notice when it ended undelivered, so that a new one can take its key. */
    @Modifying
    @Query(value = """
            DELETE FROM mentor_effect
             WHERE account_id = :account AND owner_kind = 'PERSONAL' AND effect_key = :key
               AND outcome IS NOT NULL AND outcome <> 'DELIVERED'
            """, nativeQuery = true)
    int deleteEndedNotice(@Param("account") long account, @Param("key") String key);

    /** The request's receipt. It carries the route, which the request does not store and its other effects repeat. */
    @Query(value = """
            SELECT e.id AS id, e.workspace_id AS workspaceId, e.transport AS transport, e.route_team_id AS routeTeam,
                   e.route_channel_id AS routeChannel, e.route_outbound_parent AS routeOutboundParent,
                   e.route_source_ts AS routeSourceTs, e.route_connection_id AS routeConnection,
                   e.route_linked_account_id AS routeLinkedAccount, e.route_native_asker_id AS routeNativeAsker,
                   e.route_fingerprint AS routeFingerprint, e.action_id AS actionId, e.outcome AS outcome
              FROM mentor_effect e
             WHERE e.account_id = :account AND e.owner_kind = 'PERSONAL' AND e.effect_key = :key
            """, nativeQuery = true)
    Optional<Receipt> receipt(@Param("account") long account, @Param("key") String key);

    interface Receipt {
        UUID getId();

        long getWorkspaceId();

        String getTransport();

        String getRouteTeam();

        String getRouteChannel();

        @Nullable
        String getRouteOutboundParent();

        String getRouteSourceTs();

        long getRouteConnection();

        long getRouteLinkedAccount();

        String getRouteNativeAsker();

        String getRouteFingerprint();

        @Nullable
        UUID getActionId();

        @Nullable
        String getOutcome();
    }

    record NewEffect(
            UUID id,
            long account,
            long workspace,
            @Nullable UUID request,
            @Nullable Integer requestVersion,
            String key,
            String kind,
            String audienceTransport,
            @Nullable Long audienceConnection,
            String audienceContainer,
            @Nullable String audienceThreadRoot,
            String transport,
            String routeTeam,
            String routeChannel,
            @Nullable String routeOutboundParent,
            String routeSourceTs,
            long routeConnection,
            long routeLinkedAccount,
            String routeNativeAsker,
            String routeFingerprint,
            long accountGeneration,
            long readerEpoch,
            long consentEpoch,
            String authority,
            @Nullable Long scopeWorkspace,
            @Nullable Long scopeWorkspaceGeneration,
            @Nullable Long scopeBinding,
            @Nullable Long scopeBindingGeneration,
            @Nullable String scopeNativeActor,
            @Nullable UUID basis,
            Instant deadline,
            String marker,
            @Nullable Long deliveryGeneration) {}
}
