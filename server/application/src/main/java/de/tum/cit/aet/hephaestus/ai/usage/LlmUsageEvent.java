package de.tum.cit.aet.hephaestus.ai.usage;

import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.run.call.PracticeSession;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One model call of a review, session or synthetic probe, for spending totals and budget caps. The proxy writes the
 * row {@link UsageCallState#OPEN} before the call leaves, and the call's end measures it. Source identity, model,
 * funding source, rates and date stay frozen; an operator can price an unpriced row. Rows written before calls had
 * rows of their own hold one job attempt, practice script model kind or turn attempt each, and keep
 * their {@code totalCalls}.
 *
 * <p>{@code sourceId} is a soft reference (no FK) to the originating review, conversation turn or
 * personal attempt,
 * and the practice ids to the practices whose review session made the call: accounting must survive their deletion.
 */
@Entity
@Table(
        name = "llm_usage_event",
        indexes = {
            @Index(name = "idx_llm_usage_ws_time", columnList = "workspace_id, occurred_at"),
            // The retention sweep filters on age alone, which the composite above cannot serve: its
            // leading column is absent from that predicate.
            @Index(name = "idx_llm_usage_occurred_at", columnList = "occurred_at"),
            @Index(name = "idx_llm_usage_runtime_pool", columnList = "runtime_pool_id,call_state,occurred_at")
        },
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_llm_usage_runtime_attempt",
                    columnNames = {"workspace_id", "source_id", "runtime_call", "source_attempt"}),
            @UniqueConstraint(
                    name = "uk_llm_usage_event_workspace",
                    columnNames = {"id", "workspace_id"})
        })
@Getter
@Setter
@NoArgsConstructor
@ToString
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class LlmUsageEvent {

    @Id
    @EqualsAndHashCode.Include
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "organization_id", insertable = false, updatable = false)
    private @Nullable Long organizationId;

    @Column(name = "runtime_call", length = 512)
    private @Nullable String runtimeCall;

    @Column(name = "runtime_pool_id")
    private @Nullable Long runtimePoolId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "runtime_attempt", columnDefinition = "jsonb")
    private @Nullable JsonNode runtimeAttempt;

    @Column(name = "dispatched_at")
    private @Nullable Instant dispatchedAt;

    @Column(name = "runtime_expires_at")
    private @Nullable Instant runtimeExpiresAt;

    @Nullable
    @Column(name = "workspace_id")
    private Long workspaceId;

    @NonNull
    @Column(name = "job_type", nullable = false, length = 40)
    private String jobType;

    /** {@code null} only on a personal call whose payer was erased: nothing links it to the attempt any more. */
    @Nullable
    @Column(name = "source_id", updatable = false)
    private UUID sourceId;

    @NonNull
    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, length = 32, updatable = false)
    private UsageSourceType sourceType;

    @ColumnDefault("0")
    @Column(name = "source_attempt", nullable = false, updatable = false)
    private int sourceAttempt;

    @Nullable
    @Column(name = "review_id", updatable = false)
    private UUID reviewId;

    @Nullable
    @Column(name = "settle_after", updatable = false)
    private Instant settleAfter;

    /** The lease of the personal attempt that made the call; {@code null} for every other new call. */
    @Nullable
    @Column(name = "lease_epoch", updatable = false)
    private Integer leaseEpoch;

    /** The first failure of the call; no request, response, or provider message is retained. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "call_failure", columnDefinition = "jsonb", updatable = false)
    private @Nullable ModelCallFailure callFailure;

    /** Database time when the failure was recorded, independent of when the call opened. */
    @Nullable
    @Column(name = "failed_at", updatable = false)
    private Instant failedAt;

    @NonNull
    @ColumnDefault("'ENDED'")
    @Enumerated(EnumType.STRING)
    @Column(name = "call_state", nullable = false, length = 8)
    private UsageCallState callState = UsageCallState.ENDED;

    @NonNull
    @Enumerated(EnumType.STRING)
    @Column(name = "model_kind", nullable = false, length = 16, updatable = false)
    private ModelKind modelKind = ModelKind.CHAT;

    /**
     * The account whose personal conversation made the call, which the personal purse charges; {@code null} for every
     * other call and after the account's erasure, which keeps the cost in the purse.
     */
    @Nullable
    @Column(name = "payer_account_id")
    private Long payerAccountId;

    /**
     * The person whose session with the Mentor or whose calibration made the call. {@code null} for every other call, also
     * for one of a shared session, and after the erasure of the person.
     */
    @Column(name = "session_account_id")
    private @Nullable Long sessionAccountId;

    /** The practice that the call served. */
    @Nullable
    @Column(name = "practice_id", updatable = false)
    private Long practiceId;

    /** A receipt survives deletion of the step. Erasure detaches it with the review. */
    @Column(name = "review_step_id")
    private @Nullable UUID reviewStepId;

    /** When the call opened. A row from before calls had rows takes its date. */
    @NonNull
    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    /**
     * Database time when the end of the call was first recorded. {@code null} for an open call, for a call that its
     * claim settled and that reported no end since, and for a row from before this column.
     */
    @Nullable
    @Column(name = "ended_at", updatable = false)
    private Instant endedAt;

    @Nullable
    @Column(name = "model", length = 128)
    private String model;

    @ColumnDefault("0")
    @Column(name = "input_tokens", nullable = false)
    private long inputTokens;

    @ColumnDefault("0")
    @Column(name = "output_tokens", nullable = false)
    private long outputTokens;

    @ColumnDefault("0")
    @Column(name = "cache_read_tokens", nullable = false)
    private long cacheReadTokens;

    @ColumnDefault("0")
    @Column(name = "cache_write_tokens", nullable = false)
    private long cacheWriteTokens;

    @ColumnDefault("1")
    @Column(name = "total_calls", nullable = false)
    private int totalCalls = 1;

    // Unknown prices remain null and are excluded from sums; they are not zero-cost usage.
    @Nullable
    @Column(name = "cost_usd", precision = 18, scale = 6)
    private BigDecimal costUsd;

    /**
     * The most the call can cost at its frozen rates: its request bytes and its output limit. Spend reads count it in
     * place of the cost while the call is open or has no price ({@link LlmUsageEventRepository#SPEND}). {@code null}
     * when no bound is known, and on a row from before calls had bounds.
     */
    @Nullable
    @Column(name = "cost_bound_usd", precision = 18, scale = 6)
    private BigDecimal costBoundUsd;

    @NonNull
    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @NonNull
    @ColumnDefault("'UNPRICED'")
    @Enumerated(EnumType.STRING)
    @Column(name = "pricing_state", nullable = false, length = 16)
    private UsagePricingState pricingState = UsagePricingState.UNPRICED;

    /** The price mode frozen when the call opened; settlement must not erase it before a late measurement. */
    @NonNull
    @ColumnDefault("'UNPRICED'")
    @Enumerated(EnumType.STRING)
    @Column(name = "initial_pricing_state", nullable = false, length = 16, updatable = false)
    private UsagePricingState initialPricingState = UsagePricingState.UNPRICED;

    @ColumnDefault("0")
    @Column(name = "reasoning_tokens", nullable = false)
    private long reasoningTokens;

    @NonNull
    @ColumnDefault("'INSTANCE'")
    @Enumerated(EnumType.STRING)
    @Column(name = "funding_source", nullable = false, length = 16)
    private UsageFundingSource fundingSource = UsageFundingSource.INSTANCE;

    @Nullable
    @Column(name = "applied_price_id")
    private Long appliedPriceId;

    /** Soft catalog identity: accounting keeps it after model deletion and never guesses another model by alias. */
    @Nullable
    @Column(name = "applied_instance_model_id", updatable = false)
    private Long appliedInstanceModelId;

    @Nullable
    @Column(name = "applied_workspace_model_id")
    private Long appliedWorkspaceModelId;

    // Freeze applied rates so edits or deletion of price records cannot change historical charges.
    @Nullable
    @Column(name = "applied_per_1m_input_usd", precision = 18, scale = 8)
    private BigDecimal appliedPer1mInputUsd;

    @Nullable
    @Column(name = "applied_per_1m_output_usd", precision = 18, scale = 8)
    private BigDecimal appliedPer1mOutputUsd;

    @Nullable
    @Column(name = "applied_per_1m_cache_read_usd", precision = 18, scale = 8)
    private BigDecimal appliedPer1mCacheReadUsd;

    @Nullable
    @Column(name = "applied_per_1m_cache_write_usd", precision = 18, scale = 8)
    private BigDecimal appliedPer1mCacheWriteUsd;

    // Null provenance records no source-selection decision; it must not imply verified measurement.
    @Nullable
    @Enumerated(EnumType.STRING)
    @Column(name = "usage_provenance", length = 16)
    private UsageProvenance usageProvenance;

    // Rerank search units remain unpriced without a rate, unless the model declares no metered cost.
    @ColumnDefault("0")
    @Column(name = "search_units", nullable = false)
    private long searchUnits;

    @ColumnDefault("0")
    @Column(name = "unreported_calls", nullable = false)
    private int unreportedCalls;

    @NonNull
    @ColumnDefault("'UNKNOWN'")
    @Enumerated(EnumType.STRING)
    @Column(name = "measurement_verification", nullable = false, length = 16)
    private MeasurementVerification measurementVerification = MeasurementVerification.UNKNOWN;

    /**
     * A model call that its review, session or instance action makes now.
     *
     * @param workspaceId the workspace, or null for instance model probes
     * @param sourceAttempt the attempt of the source that makes the call
     * @param session the verified practices of a review session; {@code null} for every other call
     * @param model the upstream model id that the call's configuration froze; {@code null} when none is readable
     * @param costBoundUsd the most that the call can cost at {@code price} ({@link LlmPriceSnapshot#upperBound});
     *     {@code null} when no bound is known
     */
    public record OpenCall(
            @Nullable Long workspaceId,
            String jobType,
            UsageSourceType sourceType,
            UUID sourceId,
            int sourceAttempt,
            @Nullable UUID reviewId,
            ModelKind modelKind,
            @Nullable PracticeSession session,
            @Nullable String model,
            LlmPriceSnapshot price,
            @Nullable BigDecimal costBoundUsd,
            @Nullable Instant settleAfter,
            @Nullable Long appliedInstanceModelId) {
        public OpenCall(
                @Nullable Long workspaceId,
                String jobType,
                UsageSourceType sourceType,
                UUID sourceId,
                int sourceAttempt,
                @Nullable UUID reviewId,
                ModelKind modelKind,
                @Nullable PracticeSession session,
                @Nullable String model,
                LlmPriceSnapshot price,
                @Nullable BigDecimal costBoundUsd,
                @Nullable Instant settleAfter) {
            this(
                    workspaceId,
                    jobType,
                    sourceType,
                    sourceId,
                    sourceAttempt,
                    reviewId,
                    modelKind,
                    session,
                    model,
                    price,
                    costBoundUsd,
                    settleAfter,
                    null);
        }

        public OpenCall(
                @Nullable Long workspaceId,
                String jobType,
                UsageSourceType sourceType,
                UUID sourceId,
                int sourceAttempt,
                @Nullable UUID reviewId,
                ModelKind modelKind,
                @Nullable PracticeSession session,
                @Nullable String model,
                LlmPriceSnapshot price,
                @Nullable BigDecimal costBoundUsd) {
            this(
                    workspaceId,
                    jobType,
                    sourceType,
                    sourceId,
                    sourceAttempt,
                    reviewId,
                    modelKind,
                    session,
                    model,
                    price,
                    costBoundUsd,
                    null);
        }
    }

    /**
     * What a provider reported for one call.
     *
     * @param inputTokens the prompt tokens that were neither cache reads nor cache writes
     * @param searchUnits what Cohere reranking calls bill instead of tokens; 0 for every other call
     */
    public record CallUsage(
            long inputTokens,
            long outputTokens,
            long cacheReadTokens,
            long cacheWriteTokens,
            long reasoningTokens,
            long searchUnits) {
        /** A call that its provider answered with an error: the provider bills nothing for it. */
        public static final CallUsage NONE = new CallUsage(0, 0, 0, 0, 0, 0);
    }

    /** The measurement that ends one call, including whether its original cost bound still holds. */
    public record Measurement(
            CallUsage usage,
            MeasurementVerification verification,
            UsagePricingState pricingState,
            @Nullable BigDecimal costUsd,
            boolean keepBound) {}

    /**
     * One model call of a personal attempt, as its dispatch grant opens it.
     *
     * @param model the upstream model id that the call is sent to
     * @param price the route's frozen price, which the call is billed at
     * @param at the grant's clock, which dates the row and starts its deadline
     */
    public record PersonalOpenCall(
            UUID id,
            long payerAccountId,
            UUID attemptId,
            int leaseEpoch,
            long modelId,
            String model,
            LlmPriceSnapshot price,
            BigDecimal costBoundUsd,
            Instant settleAfter,
            Instant at) {}
}
