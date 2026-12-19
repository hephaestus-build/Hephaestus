package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The SQL of the mentor's effect rows. Only {@link MentorEffects} writes them: inside intake's or the commit's
 * transaction, which already holds the account's owner row and the request, or in a person's erasure, which locks no
 * request. No statement here locks an outbox action: the wire proof takes the action before the request, so a runtime
 * transaction never takes one after it.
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
                deadline, delivery_generation, created_at)
            VALUES (:#{#e.id()}, :#{#e.account()}, 'PERSONAL', :#{#e.workspace()}, :#{#e.request()},
                :#{#e.requestVersion()}, :#{#e.key()}, :#{#e.kind()}, :#{#e.audienceTransport()},
                :#{#e.audienceConnection()}, :#{#e.audienceContainer()}, :#{#e.audienceThreadRoot()},
                :#{#e.transport()}, :#{#e.routeTeam()}, :#{#e.routeChannel()}, :#{#e.routeOutboundParent()},
                :#{#e.routeSourceTs()}, :#{#e.routeConnection()}, :#{#e.routeLinkedAccount()},
                :#{#e.routeNativeAsker()}, :#{#e.routeFingerprint()}, :#{#e.accountGeneration()},
                :#{#e.readerEpoch()}, :#{#e.consentEpoch()}, :#{#e.authority()}, :#{#e.scopeWorkspace()},
                :#{#e.scopeWorkspaceGeneration()}, :#{#e.scopeBinding()}, :#{#e.scopeBindingGeneration()},
                :#{#e.scopeNativeActor()}, :#{#e.basis()}, :#{#e.deadline()},
                :#{#e.deliveryGeneration()}, clock_timestamp())
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insert(@Param("e") NewEffect e);

    /** Records the outbox action that carries an effect of either owner, once. */
    @Modifying
    @Query(value = """
            UPDATE mentor_effect SET action_id = :action
             WHERE id = :id AND owner_kind = :ownerKind AND action_id IS NULL
            """, nativeQuery = true)
    int attach(@Param("id") UUID id, @Param("ownerKind") String ownerKind, @Param("action") UUID action);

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

    /**
     * Deletes the person's notice when it ended undelivered, so that a new one can take its key. A notice that an erasure
     * retract still names stays: the erasure deletes both together.
     */
    @Modifying
    @Query(value = """
            DELETE FROM mentor_effect n
             WHERE n.account_id = :account AND n.owner_kind = 'PERSONAL' AND n.effect_key = :key
               AND n.outcome IS NOT NULL AND n.outcome <> 'DELIVERED'
               AND NOT EXISTS (SELECT 1 FROM mentor_effect r
                                WHERE r.account_id = n.account_id AND r.owner_kind = n.owner_kind
                                  AND r.retracts_effect_id = n.id)
            """, nativeQuery = true)
    int deleteEndedNotice(@Param("account") long account, @Param("key") String key);

    /**
     * The request's receipt, one per question. It carries the route, which the request does not store and its other
     * effects repeat, and its key derives from that route.
     */
    @Query(value = """
            SELECT e.id AS id, e.workspace_id AS workspaceId, e.effect_key AS effectKey, e.transport AS transport,
                   e.route_team_id AS routeTeam,
                   e.route_channel_id AS routeChannel, e.route_outbound_parent AS routeOutboundParent,
                   e.route_source_ts AS routeSourceTs, e.route_connection_id AS routeConnection,
                   e.route_linked_account_id AS routeLinkedAccount, e.route_native_asker_id AS routeNativeAsker,
                   e.route_fingerprint AS routeFingerprint, e.action_id AS actionId, e.outcome AS outcome
              FROM mentor_effect e
             WHERE e.account_id = :account AND e.owner_kind = 'PERSONAL' AND e.request_id = :request
               AND e.kind = 'RECEIPT'
            """, nativeQuery = true)
    Optional<Receipt> receiptOf(@Param("account") long account, @Param("request") UUID request);

    /**
     * A person's Slack effects that a retract may remove, under the person's binding: posted, possibly posted, or not
     * yet ended. A refused or expired effect was never posted, and a retract is not removed in turn. A notice is taken
     * whatever its outcome. An earlier notice may have posted on the same route under the same delivery key.
     * A replacement's refusal says nothing about that post.
     */
    @Query(value = """
            SELECT e.id AS id, e.workspace_id AS workspaceId, e.effect_key AS effectKey, e.kind AS kind,
                   e.outcome AS outcome,
                   e.action_id AS actionId
              FROM mentor_effect e
             WHERE e.account_id = :account AND e.owner_kind = 'PERSONAL' AND e.transport = 'SLACK'
               AND e.kind <> 'RETRACT'
               AND (e.kind = 'RETENTION_NOTICE' OR e.outcome IS NULL OR e.outcome IN ('DELIVERED', 'UNCONFIRMED'))
             ORDER BY e.id
            """, nativeQuery = true)
    List<Candidate> personalCandidates(@Param("account") long account);

    /** The same for one of the person's questions: every post that answers it. A notice belongs to no question. */
    @Query(value = """
            SELECT e.id AS id, e.workspace_id AS workspaceId, e.effect_key AS effectKey, e.kind AS kind,
                   e.outcome AS outcome,
                   e.action_id AS actionId
              FROM mentor_effect e
             WHERE e.account_id = :account AND e.owner_kind = 'PERSONAL' AND e.request_id = :request
               AND e.transport = 'SLACK' AND e.kind <> 'RETRACT'
               AND (e.outcome IS NULL OR e.outcome IN ('DELIVERED', 'UNCONFIRMED'))
             ORDER BY e.id
            """, nativeQuery = true)
    List<Candidate> questionCandidates(@Param("account") long account, @Param("request") UUID request);

    /** The same for the questions that the person asked one team, under that team's binding. */
    @Query(value = """
            SELECT e.id AS id, e.workspace_id AS workspaceId, e.effect_key AS effectKey, e.kind AS kind,
                   e.outcome AS outcome,
                   e.action_id AS actionId
              FROM mentor_effect e
             WHERE e.account_id = :account AND e.owner_kind = 'TEAM' AND e.team_id = :team
               AND e.workspace_id = :workspace AND e.transport = 'SLACK'
               AND e.kind <> 'RETRACT'
               AND (e.kind = 'RETENTION_NOTICE' OR e.outcome IS NULL OR e.outcome IN ('DELIVERED', 'UNCONFIRMED'))
             ORDER BY e.id
            """, nativeQuery = true)
    List<Candidate> teamCandidates(
            @Param("account") long account, @Param("team") UUID team, @Param("workspace") long workspace);

    /**
     * A retract of {@code original}, with the original's owner, request, audience, route and scope. Its foreign keys
     * take {@code FOR KEY SHARE} on the original and its request, so it waits only for a delete of either. 0 when the
     * retract exists.
     */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_effect(id, account_id, owner_kind, team_id, workspace_id, request_id, request_version,
                effect_key, kind, audience_transport, audience_connection_id, audience_container_id,
                audience_thread_root, transport, route_team_id, route_channel_id, route_outbound_parent,
                route_source_ts, route_connection_id, route_linked_account_id, route_native_asker_id,
                route_fingerprint, scope_account_generation, scope_reader_epoch, scope_consent_epoch, scope_authority,
                scope_workspace_id, scope_workspace_generation, scope_binding_id, scope_binding_generation,
                scope_native_actor_id, deadline, delivery_generation, retracts_effect_id, retract_reason,
                created_at)
            SELECT :#{#r.id()}, o.account_id, o.owner_kind, o.team_id, o.workspace_id, o.request_id, o.request_version,
                   :#{#r.key()},
                   'RETRACT', o.audience_transport, o.audience_connection_id, o.audience_container_id,
                   o.audience_thread_root, o.transport, o.route_team_id, o.route_channel_id, o.route_outbound_parent,
                   o.route_source_ts, o.route_connection_id, o.route_linked_account_id, o.route_native_asker_id,
                   o.route_fingerprint, o.scope_account_generation, o.scope_reader_epoch, o.scope_consent_epoch,
                   o.scope_authority, o.scope_workspace_id, o.scope_workspace_generation, o.scope_binding_id,
                   o.scope_binding_generation, o.scope_native_actor_id, :#{#r.deadline()},
                   o.delivery_generation, o.id, :#{#r.reason()}, clock_timestamp()
              FROM mentor_effect o
             WHERE o.id = :#{#r.original()} AND o.owner_kind = :#{#r.ownerKind()}
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertRetract(@Param("r") NewRetract r);

    /** Ends an effect that was never sent, in place: the wire proof refuses an effect that has an outcome. */
    @Modifying
    @Query(value = """
            UPDATE mentor_effect
               SET outcome = 'REFUSED', outcome_reason = :reason, settled_at = clock_timestamp()
             WHERE id = :id AND owner_kind = :ownerKind AND outcome IS NULL
            """, nativeQuery = true)
    int withdraw(@Param("id") UUID id, @Param("ownerKind") String ownerKind, @Param("reason") String reason);

    /** Undoes a withdrawal in this transaction, before it commits: the original's action ran meanwhile. */
    @Modifying
    @Query(value = """
            UPDATE mentor_effect SET outcome = NULL, outcome_reason = NULL, settled_at = NULL
             WHERE id = :id AND owner_kind = :ownerKind AND outcome = 'REFUSED' AND outcome_reason = :reason
            """, nativeQuery = true)
    int unwithdraw(@Param("id") UUID id, @Param("ownerKind") String ownerKind, @Param("reason") String reason);

    /** The database's time, which a restore barrier is compared with. */
    @Query(value = "SELECT clock_timestamp()", nativeQuery = true)
    Instant databaseClock();

    /** Each erasure retract of the bound owner's rows of the person, with its original. */
    @Query(value = """
            SELECT e.retracts_effect_id AS original, e.id AS retract
              FROM mentor_effect e
             WHERE e.account_id = :account AND e.owner_kind = :ownerKind AND e.kind = 'RETRACT'
               AND e.retract_reason = 'ERASURE'
             ORDER BY e.retracts_effect_id
            """, nativeQuery = true)
    List<Pair> erasureRetracts(@Param("account") long account, @Param("ownerKind") String ownerKind);

    /** How each original's erasure retract stands, whoever owns it, for comma-separated ids. Ids, codes, times only. */
    @Query(value = """
            SELECT s.original_id AS originalId, s.original_outcome AS originalOutcome, s.provider_ref AS providerRef,
                   s.route_team_id AS routeTeam, s.route_channel_id AS routeChannel, s.route_source_ts AS routeSourceTs,
                   s.route_outbound_parent AS routeOutboundParent, s.retract_outcome AS retractOutcome,
                   s.retract_refusal AS retractRefusal, s.retract_deadline AS retractDeadline
              FROM public.mentor_retract_states(CAST(string_to_array(:originals, ',') AS uuid[])) s
            """, nativeQuery = true)
    List<RetractState> retractStates(@Param("originals") String originals);

    /**
     * The person's own erasure retracts, under the person's binding: which original each removes, its outbox action and
     * when it was enqueued. A deleted question's retract of the same post has a key of its own and is not here. A team
     * question's retracts belong to the team and are not here either.
     */
    @Query(value = """
            SELECT r.id AS retractId, r.retracts_effect_id AS originalId, r.workspace_id AS workspaceId,
                   r.action_id AS actionId, r.created_at AS enqueuedAt
              FROM mentor_effect r
             WHERE r.account_id = :account AND r.owner_kind = 'PERSONAL' AND r.kind = 'RETRACT'
               AND r.retract_reason = 'ERASURE'
             ORDER BY r.created_at, r.id
            """, nativeQuery = true)
    List<PersonalRetract> personalErasureRetracts(@Param("account") long account);

    interface PersonalRetract {
        UUID getRetractId();

        UUID getOriginalId();

        long getWorkspaceId();

        @Nullable
        UUID getActionId();

        Instant getEnqueuedAt();
    }

    /** The teams whose questions the person asked and whose effects name them, through the member owner function. */
    @Query(value = """
            SELECT DISTINCT CAST(r ->> 'team_id' AS uuid) AS team, CAST(r ->> 'workspace_id' AS bigint) AS workspace
              FROM public.mentor_member_rows(:account, 'mentor_effect') r
            """, nativeQuery = true)
    List<MemberTeam> memberTeams(@Param("account") long account);

    /** Who owns an effect, read by its id whoever owns it, so the proof can bind that owner. Ids only. */
    @Query(value = """
            SELECT o.account_id AS accountId, o.owner_kind AS ownerKind, o.team_id AS teamId,
                   o.workspace_id AS workspaceId, o.effect_id AS effectId
              FROM public.mentor_effect_owner(:effect) o
            """, nativeQuery = true)
    Optional<EffectOwner> ownerOf(@Param("effect") UUID effect);

    /** Who owns the effect that an outbox action carries, read by the action's id. Ids only. */
    @Query(value = """
            SELECT o.account_id AS accountId, o.owner_kind AS ownerKind, o.team_id AS teamId,
                   o.workspace_id AS workspaceId, o.effect_id AS effectId
              FROM public.mentor_effect_action_owner(:action) o
            """, nativeQuery = true)
    Optional<EffectOwner> ownerOfAction(@Param("action") UUID action);

    /** The effect under the bound owner, read without a lock: its route and request are fixed when it is written. */
    @Query(value = "SELECT * FROM mentor_effect e WHERE e.id = :id AND e.owner_kind = :ownerKind", nativeQuery = true)
    Optional<MentorEffect> effectOf(@Param("id") UUID id, @Param("ownerKind") String ownerKind);

    /** The effect, held against its settlement and a suppression until the caller's transaction ends. */
    @Query(value = """
            SELECT * FROM mentor_effect e WHERE e.id = :id AND e.owner_kind = :ownerKind FOR SHARE
            """, nativeQuery = true)
    Optional<MentorEffect> shareEffect(@Param("id") UUID id, @Param("ownerKind") String ownerKind);

    /** The effect that an action carries, locked for its one settlement. */
    @Query(value = """
            SELECT * FROM mentor_effect e WHERE e.action_id = :action AND e.owner_kind = :ownerKind FOR UPDATE
            """, nativeQuery = true)
    Optional<MentorEffect> lockByAction(@Param("action") UUID action, @Param("ownerKind") String ownerKind);

    /**
     * How the person's notice on a binding stands, held until the caller's transaction ends: {@code PENDING} while it
     * has no outcome, else its outcome. Empty when there is none.
     */
    @Query(value = """
            SELECT COALESCE(n.outcome, 'PENDING') FROM mentor_effect n
             WHERE n.account_id = :account AND n.owner_kind = 'PERSONAL' AND n.effect_key = :key
               FOR SHARE
            """, nativeQuery = true)
    Optional<String> shareNotice(@Param("account") long account, @Param("key") String key);

    /** Records an effect's outcome once: a repeat, also a conflicting one, keeps the first. */
    @Modifying
    @Query(value = """
            UPDATE mentor_effect
               SET outcome = :outcome, outcome_provider_ref = :providerRef, outcome_reason = :reason,
                   settled_at = clock_timestamp()
             WHERE id = :id AND owner_kind = :ownerKind AND outcome IS NULL
            """, nativeQuery = true)
    int settle(
            @Param("id") UUID id,
            @Param("ownerKind") String ownerKind,
            @Param("outcome") String outcome,
            @Param("providerRef") @Nullable String providerRef,
            @Param("reason") @Nullable String reason);

    /**
     * Whether an answer of the person on the connection still waits for its post: an answer not yet sent, or a question
     * still being answered, whose answer would wait for the notice once it commits.
     */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM mentor_effect a
                            WHERE a.account_id = :account AND a.owner_kind = 'PERSONAL' AND a.kind = 'ANSWER'
                              AND a.route_connection_id = :connection AND a.outcome IS NULL)
                OR EXISTS (SELECT 1 FROM mentor_request r
                            WHERE r.account_id = :account AND r.owner_kind = 'PERSONAL' AND r.kind = 'MESSAGE'
                              AND r.audience_connection_id = :connection AND r.state IN ('OPEN', 'RUNNING'))
            """, nativeQuery = true)
    boolean answerWaits(@Param("account") long account, @Param("connection") long connection);

    /** The answer that the commit wrote for the request, under the bound person. Its text is the post's only words. */
    @Query(value = """
            SELECT m.id AS id, m.text AS text FROM mentor_message m
             WHERE m.account_id = :account AND m.owner_kind = 'PERSONAL' AND m.request_id = :request
               AND m.kind = 'ANSWER'
            """, nativeQuery = true)
    Optional<AnswerText> answerOf(@Param("account") long account, @Param("request") UUID request);

    interface EffectOwner {
        @Nullable
        Long getAccountId();

        String getOwnerKind();

        @Nullable
        UUID getTeamId();

        long getWorkspaceId();

        UUID getEffectId();
    }

    interface AnswerText {
        UUID getId();

        String getText();
    }

    interface MemberTeam {
        UUID getTeam();

        long getWorkspace();
    }

    interface Candidate {
        UUID getId();

        long getWorkspaceId();

        String getEffectKey();

        String getKind();

        @Nullable
        String getOutcome();

        @Nullable
        UUID getActionId();
    }

    interface Pair {
        UUID getOriginal();

        UUID getRetract();
    }

    interface RetractState {
        UUID getOriginalId();

        @Nullable
        String getOriginalOutcome();

        @Nullable
        String getProviderRef();

        String getRouteTeam();

        String getRouteChannel();

        String getRouteSourceTs();

        @Nullable
        String getRouteOutboundParent();

        @Nullable
        String getRetractOutcome();

        @Nullable
        String getRetractRefusal();

        @Nullable
        Instant getRetractDeadline();
    }

    interface Receipt {
        UUID getId();

        long getWorkspaceId();

        String getEffectKey();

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

    /** A retract of {@code original}, of the original's owner kind, with its own key, deadline and reason. */
    record NewRetract(UUID id, UUID original, String ownerKind, String key, Instant deadline, String reason) {}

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
            @Nullable Long deliveryGeneration) {}
}
