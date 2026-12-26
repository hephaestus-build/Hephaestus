package de.tum.cit.aet.hephaestus.workflows.proxy;

import de.tum.cit.aet.hephaestus.workflows.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.workflows.catalog.ModelLimits;
import de.tum.cit.aet.hephaestus.workflows.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.workflows.run.call.CallSource;
import de.tum.cit.aet.hephaestus.workflows.run.model.ModelTarget;
import de.tum.cit.aet.hephaestus.workflows.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.workflows.spi.ReviewAttemptNumber;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.workflows.usage.UsageSourceType;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a validated proxy credential resolves to: the frozen, non-secret behaviour plus enough of a
 * connection reference to re-resolve the live credential. Never carries the credential itself.
 *
 * @param principalDescription log/metrics-safe identifier of the caller — never the token
 * @param attempt the execution this credential bills to
 * @param workDeadline the signed end of the job attempt's work: every model call of the attempt ends by then. {@code
 *     null} for a conversation turn, whose calls its turn ceiling bounds instead
 * @param outputLimit the output limit {@code L} of the call's frozen model ({@link #outputLimitOf}, {@link
 *     OutputLimit}). {@code null} when the model froze neither limit
 * @param part the part of its attempt's work that the call sends ({@link CallAttempt#part()}). {@code null} for a caller
 *     whose calls have no parts
 */
public record ProxyRouting(
        String principalDescription,
        String apiProtocol,
        String baseUrl,
        @Nullable UsageFundingSource connectionScope,
        @Nullable Long connectionId,
        @Nullable Long modelId,
        @Nullable Long workspaceId,
        BilledAttempt attempt,
        @Nullable Instant workDeadline,
        @Nullable Long outputLimit,
        @Nullable String part) {
    /** The instance model in the run context. The proxy refuses a model setting that changed after that context. */
    public static final String DRAFT_MODEL_HEADER = "X-Draft-Model";

    public ProxyRouting {
        if (attempt != null && attempt.sourceType() != UsageSourceType.CONVERSATION_TURN && workDeadline == null)
            throw new IllegalArgumentException("A job route needs its attempt's work deadline");
        if (outputLimit != null && outputLimit <= 0)
            throw new IllegalArgumentException("An output limit must be positive");
    }

    /** The route of a call whose attempt's work has no parts. */
    public ProxyRouting(
            String principalDescription,
            String apiProtocol,
            String baseUrl,
            @Nullable UsageFundingSource connectionScope,
            @Nullable Long connectionId,
            @Nullable Long modelId,
            @Nullable Long workspaceId,
            BilledAttempt attempt,
            @Nullable Instant workDeadline,
            @Nullable Long outputLimit) {
        this(
                principalDescription,
                apiProtocol,
                baseUrl,
                connectionScope,
                connectionId,
                modelId,
                workspaceId,
                attempt,
                workDeadline,
                outputLimit,
                null);
    }

    /**
     * The output limit {@code L} of a model: its {@code maxOutputTokens}, else the maximum output derived from its {@code
     * contextWindow} ({@link ModelLimits#derivedMaxOutputTokens}). A route frozen before the model's limits were resolved
     * may carry only the context window.
     */
    public static @Nullable Long outputLimitOf(@Nullable Integer contextWindow, @Nullable Integer maxOutputTokens) {
        Integer limit = maxOutputTokens != null && maxOutputTokens > 0
                ? maxOutputTokens
                : ModelLimits.derivedMaxOutputTokens(contextWindow);
        return limit == null || limit <= 0 ? null : limit.longValue();
    }

    /** The smaller of the model's limit and the draft prompt's limit, for both the descriptor and the proxy. */
    public static long draftOutputLimit(LlmModelResolver.InstanceModel model, int draftLimit) {
        Long modelLimit = outputLimitOf(model.contextWindow(), model.maxOutputTokens());
        return modelLimit == null ? draftLimit : Math.min(modelLimit, draftLimit);
    }

    /**
     * The attempt whose owner answers for this call; {@code null} for a report draft and a capability probe, which AI
     * Models answers for itself, and for a source that makes no calls.
     */
    @Nullable
    CallAttempt ownedAttempt() {
        Long workspace = workspaceId;
        if (workspace == null) return null;
        var source = switch (attempt.sourceType()) {
            case REVIEW_JOB -> CallSource.REVIEW;
            case CONVERSATION_TURN -> CallSource.TURN;
            case MENTOR_ATTEMPT -> CallSource.MENTOR;
            case PRODUCT_FEEDBACK_DRAFT, PROBE -> null;
            // Past ledger rows only.
            case PRACTICE_SCRIPT_DECISION, PRACTICE_SCRIPT_EMBEDDING, PRACTICE_SCRIPT_RERANKING -> null;
            // A person's own question has no workspace, so it never reaches here: its lease and its grant answer for
            // it.
            case PERSONAL_CONVERSATION -> null;
        };
        return source == null
                ? null
                : new CallAttempt(source, attempt.sourceId(), attempt.number(), attempt.runId(), workspace, part);
    }

    /** The model that the call goes to. */
    ModelTarget target() {
        return new ModelTarget(connectionScope, connectionId, modelId, workspaceId);
    }

    /** Whether the call belongs to a Hephaestus turn, which logs one line per model call with its turn. */
    boolean conversationTurn() {
        return attempt.sourceType() == UsageSourceType.CONVERSATION_TURN;
    }

    /**
     * The one execution this credential bills to.
     *
     * @param sourceId the {@code review_job} id, or the {@code conversation_turn} id
     * @param number the row's {@code attempt} when the token was validated. The run reaper can requeue a row while a
     *     call this credential authenticated is still out, so the call stays this attempt's, never that of whoever owns
     *     the row now.
     * @param runId the run whose claim authenticated this attempt
     * @param workspaceId the job's workspace when the call was authenticated. {@code null} for a conversation turn
     * @param personal the lease credential of a person's own question, which the lease check and the dispatch grant
     *     present; {@code null} for every other call
     */
    public record BilledAttempt(
            UsageSourceType sourceType,
            UUID sourceId,
            int number,
            @Nullable UUID runId,
            @Nullable Long workspaceId,
            @Nullable Integer draftEpoch,
            @Nullable PersonalAttemptCredential personal) {

        public BilledAttempt {
            if ((sourceType == UsageSourceType.PERSONAL_CONVERSATION) != (personal != null))
                throw new IllegalArgumentException("Only a personal call carries a personal credential");
        }

        /** The call of a person's own question, billed to its attempt at the lease epoch of {@code credential}. */
        public static BilledAttempt ofPersonal(PersonalAttemptCredential credential) {
            return new BilledAttempt(
                    UsageSourceType.PERSONAL_CONVERSATION,
                    credential.attemptId(),
                    Math.toIntExact(credential.leaseEpoch()),
                    null,
                    null,
                    null,
                    credential);
        }

        public BilledAttempt(
                UsageSourceType sourceType,
                UUID sourceId,
                int number,
                @Nullable UUID runId,
                @Nullable Long workspaceId,
                @Nullable Integer draftEpoch) {
            this(sourceType, sourceId, number, runId, workspaceId, draftEpoch, null);
        }

        public BilledAttempt(
                UsageSourceType sourceType,
                UUID sourceId,
                int number,
                @Nullable UUID runId,
                @Nullable Long workspaceId) {
            this(sourceType, sourceId, number, runId, workspaceId, null);
        }

        public BilledAttempt(UsageSourceType sourceType, UUID sourceId, int number, @Nullable UUID runId) {
            this(sourceType, sourceId, number, runId, null);
        }

        /**
         * The claim of the run that this attempt holds: a turn's attempt is its epoch, as is a personal attempt's lease
         * epoch, and a review's is one less.
         */
        public int epoch() {
            if (draftEpoch != null) return draftEpoch;
            return sourceType == UsageSourceType.CONVERSATION_TURN || personal != null
                    ? number
                    : ReviewAttemptNumber.toEpoch(number);
        }
    }

    public UUID sourceId() {
        return attempt.sourceId();
    }
}
