package de.tum.cit.aet.hephaestus.aimodels.agent.catalog;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** One fenced call request, from queue admission through transport closure. Closed rows retain rate history. */
@Entity
@Table(name = "llm_call_permit", indexes = @Index(name = "idx_llm_call_permit_pool", columnList = "pool_id"))
@Getter
@NoArgsConstructor
public class LlmCallPermit {

    @Id
    @Column(name = "id")
    private UUID id;

    /** Backed by {@code sfk_llm_call_permit_pool}, which prevents deletion while a request exists. */
    @Column(name = "pool_id", nullable = false)
    private Long poolId;

    @Column(name = "worker_id", nullable = false, length = 255)
    private String workerId;

    /** The grant priority of the call. A waiting call that is not interactive rises with its wait. */
    @Enumerated(EnumType.STRING)
    @Column(name = "band", nullable = false, length = 16)
    private AgentRunBand band;

    @ColumnDefault("now()")
    @Column(name = "acquired_at", nullable = false)
    private Instant acquiredAt;

    /** Database time of the last renewal by the server. */
    @ColumnDefault("now()")
    @Column(name = "renewed_at", nullable = false)
    private Instant renewedAt;

    /**
     * Orders fair grants across a pool's workspaces and scopes nothing. A call without one is an instance call (product
     * feedback or a model probe), always in the background band, or a personal AI call, always interactive. All of them
     * share one fairness group: the instance pays for them.
     */
    @Column(name = "workspace_id")
    private @Nullable Long workspaceId;

    /**
     * The call's source: a review job, a conversation turn, a draft, a probe or a personal attempt. Never an account id:
     * the personal data map does not list this table, so an erasure would not find one here.
     */
    @Column(name = "source_id", nullable = false)
    private UUID sourceId;

    @Column(name = "attempt", nullable = false)
    private int attempt;

    /**
     * Where the call's practice session stands in its job's start order: the job's calls are granted oldest session
     * first, so a review finishes its practices oldest first instead of all of them at its deadline. Null for a call of
     * no practice session.
     */
    @Column(name = "session_rank")
    private @Nullable Integer sessionRank;

    @ColumnDefault("'WAITING'")
    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private LlmCallPermitState state;

    @Nullable
    @Column(name = "granted_at")
    private Instant grantedAt;

    @Nullable
    @Column(name = "closed_at")
    private Instant closedAt;

    /**
     * Whether the lease ran out before the server released the permit, as when the server died mid-call. Its call may
     * still run at the provider, so the slot comes back over the three minutes after a server reclaims it
     * ({@link LlmCallPermitRepository#lapsedHold}).
     */
    @ColumnDefault("false")
    @Column(name = "lapsed", nullable = false)
    private boolean lapsed;

    @ColumnDefault("0")
    @Column(name = "requests", nullable = false)
    private int requests;

    @ColumnDefault("0")
    @Column(name = "tokens", nullable = false)
    private long tokens;

    /** The call's debit on an input bucket: the pool's bound until its provider reports usage. */
    @ColumnDefault("0")
    @Column(name = "input_tokens", nullable = false)
    private long inputTokens;

    /** The call's debit on an output bucket: none until its provider reports usage, as a bucket counts what is written. */
    @ColumnDefault("0")
    @Column(name = "output_tokens", nullable = false)
    private long outputTokens;
}
