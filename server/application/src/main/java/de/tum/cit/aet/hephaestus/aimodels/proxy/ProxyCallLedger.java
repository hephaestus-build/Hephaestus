package de.tum.cit.aet.hephaestus.aimodels.proxy;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.Bill;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.PracticeSession;
import de.tum.cit.aet.hephaestus.agentruns.run.call.AttemptCallBilling.StepRefused;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.call.CallSource;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAttemptCredential;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalGrant;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.proxy.drafting.ProductFeedbackDraftCalls.Admission;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudget;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder.CallUsage;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder.OpenCall;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.Serial;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes each proxied model call to the usage ledger ({@link LlmUsageRecorder}): opens its row before the call leaves
 * and measures it when the call ends. Each write is its own transaction: the proxy servlet thread has no ambient
 * transaction, the open row must commit before the provider works, and the measurement must commit whatever the
 * passthrough does.
 */
@Component
@ConditionalOnAgentRuntime
class ProxyCallLedger {

    private static final Logger log = LoggerFactory.getLogger(ProxyCallLedger.class);

    /** The call's claim no longer holds its run, so the call must not start. */
    static final class ClaimLost extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        ClaimLost(Throwable cause) {
            super("The call's claim no longer holds its run", cause);
        }
    }

    /** The dispatch grant refused a person's own call, for {@code reason}; a lost lease is {@link ClaimLost}. */
    static final class PersonalRefused extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        final PersonalGrant.Reason reason;

        PersonalRefused(PersonalGrant.Reason reason) {
            super("The personal dispatch grant refused the model call: " + reason);
            this.reason = reason;
        }
    }

    /**
     * A budget refusal, with a separate reason for a report that reached its daily draft limit.
     *
     * <p>{@code purse} is the funding source of the row that the call would have opened, the one whose cap refused it;
     * {@code null} for a practice limit or a draft that failed its eligibility or daily allowance check.
     */
    static final class BudgetHeld extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        final ProxyRefusal refusal;
        final @Nullable UsageFundingSource purse;
        final @Nullable LlmBudgetHold reason;

        BudgetHeld(ProxyRefusal refusal, @Nullable UsageFundingSource purse) {
            this(refusal, purse, null);
        }

        BudgetHeld(ProxyRefusal refusal, @Nullable UsageFundingSource purse, @Nullable LlmBudgetHold reason) {
            super("The model call was refused by its budget");
            this.reason = reason;
            this.refusal = refusal;
            this.purse = purse;
        }
    }

    private final LlmAdmissionService admission;
    private final ProductFeedbackDraftCalls drafts;
    private final LlmUsageRecorder recorder;
    private final AgentRuns runs;
    private final AttemptCallOwners owners;
    private final ProxyBudgetGate budgetGate;
    private final ObjectMapper mapper;
    private final MeterRegistry meterRegistry;
    private final PersonalCallChecks personal;
    private final TransactionTemplate ownTransaction;

    ProxyCallLedger(
            LlmAdmissionService admission,
            ProductFeedbackDraftCalls drafts,
            LlmUsageRecorder recorder,
            AgentRuns runs,
            AttemptCallOwners owners,
            ProxyBudgetGate budgetGate,
            ObjectMapper mapper,
            MeterRegistry meterRegistry,
            PersonalCallChecks personal,
            PlatformTransactionManager transactionManager) {
        this.admission = admission;
        this.drafts = drafts;
        this.recorder = recorder;
        this.runs = runs;
        this.owners = owners;
        this.budgetGate = budgetGate;
        this.mapper = mapper;
        this.meterRegistry = meterRegistry;
        this.personal = personal;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /**
     * What bounds one call's cost.
     *
     * @param inputBytes the bytes of the call's request, which bound its input tokens
     * @param outputTokens the output tokens that the call may write; {@code null} when nothing bounds them
     */
    record Bound(long inputBytes, @Nullable Long outputTokens) {
        /** A call that never leaves: it costs nothing at any price, so its row asks no purse for room. */
        static final Bound NOT_SENT = new Bound(0, 0L);
    }

    /**
     * Opens the call's row with the model and rates that the call's claim froze for its model kind, while the claim
     * holds its run: the claim's end then settles the row, also when this replica stops during the call. The row holds
     * the call's upper bound, which every spend read counts until the call is measured. The row opens only while that
     * bound fits under its purse's cap ({@link ProxyBudgetGate#holdRefusal}). The budget gate of this replica sees the
     * bound at once.
     *
     * @param session the step and practice that the job must verify before the call leaves
     * @throws ClaimLost when the claim no longer holds its run
     * @throws BudgetHeld when the call's bound does not fit under its purse's cap
     */
    UUID open(ProxyRouting routing, Bound bound, String upstreamModel, @Nullable PracticeSession session) {
        var billed = routing.attempt();
        if (billed.sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT) return draftCall(routing, bound);
        if (billed.sourceType() == UsageSourceType.PROBE) return probeCall(routing, bound, upstreamModel);
        var credential = billed.personal();
        if (credential != null) return personalCall(credential, bound);
        var attempt = Objects.requireNonNull(routing.ownedAttempt(), "a billed call has an owner");
        if (attempt.source() == CallSource.MENTOR) return mentorCall(routing, attempt, bound, upstreamModel);
        UUID runId = Objects.requireNonNull(attempt.runId(), "a billed call has a run");
        var fence = new AgentRunFence(runId, attempt.workspaceId(), billed.epoch());
        UUID call;
        try {
            call = ownTransaction.execute(status -> {
                runs.requireCurrent(fence);
                try {
                    var bill = bill(attempt, session);
                    var open = runCall(billed, attempt, runId, bound, bill);
                    if (bill.limit() != null) {
                        switch (recorder.practiceRoom(open, bill.limit())) {
                            case CHANGED -> throw new StepRefused();
                            case SPENT -> {
                                if (!bound.equals(Bound.NOT_SENT))
                                    throw new BudgetHeld(ProxyRefusal.PRACTICE_BUDGET, null);
                            }
                            case FITS -> {}
                        }
                    }
                    return write(routing, bound, open);
                } catch (StepRefused refused) {
                    // Commit the failure before reporting it. Otherwise a previous outage can decide the retry.
                    if (!bound.equals(Bound.NOT_SENT))
                        recorder.recordStepRefusal(
                                fence,
                                attempt.id(),
                                attempt.number(),
                                Objects.requireNonNull(routing.connectionScope()),
                                ProxyRefusal.failure(ProxyRefusal.STEP_REFUSED.name(), HttpStatus.FORBIDDEN.value()));
                    return null;
                }
            });
        } catch (StaleRunException lost) {
            throw new ClaimLost(lost);
        }
        if (call == null) {
            log.warn(
                    "Refused model call for review step: job={}, step={}",
                    attempt.id(),
                    session == null ? null : session.stepId());
            throw new StepRefused();
        }
        budgetGate.spent(attempt.workspaceId());
        opened(attempt);
        return call;
    }

    /**
     * Writes the ended row of a call that its connection's breaker refused, at no cost. The end of a review attempt or a
     * mentor claim reads its failed calls from the ledger, so without the row one that met only the pause looks as if it
     * had made no call.
     *
     * <p>No other call gets a row. A conversation turn ends on the pause and has no retry to save, and its row would say
     * that the turn does work. A probe, a report draft and a personal call have no reader of the failure either, and
     * their rows would use a daily draft or a personal grant.
     *
     * <p>Never throws: the call is refused either way.
     */
    void recordPaused(ProxyRouting routing, String upstreamModel, @Nullable PracticeSession session) {
        var attempt = routing.ownedAttempt();
        if (attempt == null || attempt.source() == CallSource.TURN) return;
        try {
            open(routing, Bound.NOT_SENT, upstreamModel, session);
        } catch (StepRefused refused) {
            // The gateway reports the pause. It records neither the pause nor a refusal for an invalid step.
        } catch (ClaimLost ended) {
            // Another claim answers for the work now, and it reads only its own calls.
            log.debug("A paused model call has no row, its claim ended: principal={}", routing.principalDescription());
        } catch (RuntimeException e) {
            log.warn("Lost the record of a paused model call: principal={}", routing.principalDescription(), e);
            meterRegistry
                    .counter(AgentMetrics.LLM_PROXY_USAGE_ACCUMULATE_FAILURE)
                    .increment();
        }
    }

    /**
     * Writes the call's row, last in its transaction. The purse holds the bound of a call that may leave. A call that
     * never leaves ends here, so no reader sees its row open.
     */
    private UUID write(ProxyRouting routing, Bound bound, OpenCall open) {
        boolean leaves = !bound.equals(Bound.NOT_SENT);
        if (leaves) hold(routing, open);
        UUID call = recorder.open(open);
        if (!leaves)
            recorder.complete(
                    call,
                    open.workspaceId(),
                    CallUsage.NONE,
                    new ModelCallFailure(ModelCallFailure.UPSTREAM_PAUSED, null));
        return call;
    }

    /**
     * Holds the row's bound against the purse that the row counts under, last before the row's insert in the row's
     * transaction: the hold's lock then lasts only for the spend read and the insert ({@link
     * ProxyBudgetGate#holdRefusal}). The row, not the route, names the purse and the bound, so the hold and every later
     * spend read judge the same purse.
     *
     * @throws BudgetHeld when the purse cannot hold the bound
     */
    private void hold(ProxyRouting routing, OpenCall open) {
        UsageFundingSource purse = open.price().fundingSource();
        var refused = budgetGate.holdRefusal(routing, purse, open.price().pricingState(), open.costBoundUsd());
        if (refused != null) throw new BudgetHeld(refused.refusal(), purse, refused.reason());
    }

    /** What the attempt's owner lets the call's row name, under the owner's holds in the row's transaction. */
    private Bill bill(CallAttempt attempt, @Nullable PracticeSession session) {
        return owners.billing(attempt.source())
                .bill(attempt, session)
                .orElseThrow(
                        () -> new ClaimLost(new IllegalStateException("The call's attempt may no longer bill a call")));
    }

    private UUID draftCall(ProxyRouting routing, Bound bound) {
        var attempt = routing.attempt();
        UUID runId = Objects.requireNonNull(attempt.runId());
        long modelId = Objects.requireNonNull(routing.modelId());
        try {
            return Objects.requireNonNull(ownTransaction.execute(status -> {
                // The filing precedes the run lock, as in a claim and its end.
                drafts.lockForUsage(attempt.sourceId());
                runs.requireCurrent(new AgentRunFence(runId, AgentRunRef.INSTANCE_SCOPE, attempt.epoch()));
                if (recorder.hasReportDraftCall(runId, attempt.epoch()))
                    throw new BudgetHeld(ProxyRefusal.BUDGET, null);
                var choice = recorder.lockInstallationBudget();
                var charge = admission.admitInstance(modelId);
                // Last, because it locks the destinations: a purge can hold the budget and wait for an admin who
                // changes the destinations.
                var admitted = drafts.admitCall(attempt.sourceId(), attempt.number(), modelId);
                if (admitted != Admission.ADMITTED)
                    throw new BudgetHeld(
                            admitted == Admission.QUOTA_EXHAUSTED ? ProxyRefusal.DRAFT_QUOTA : ProxyRefusal.BUDGET,
                            null);
                var open = new OpenCall(
                        null,
                        runId,
                        attempt.epoch(),
                        "REPORT_DRAFT",
                        UsageSourceType.PRODUCT_FEEDBACK_DRAFT,
                        attempt.sourceId(),
                        attempt.number(),
                        null,
                        ModelKind.CHAT,
                        null,
                        charge.model(),
                        charge.price(),
                        costBound(charge.price(), bound));
                return openInstallation(choice, open);
            }));
        } catch (StaleRunException lost) {
            throw new ClaimLost(lost);
        }
    }

    /**
     * A person's own call: its dispatch grant holds the person's fence, the lease and both personal caps, and opens the
     * row in a transaction of its own, so the row commits before the call leaves. The row carries its own recovery
     * deadline, as a mentor call's does.
     *
     * @throws ClaimLost when the lease no longer holds the attempt
     * @throws PersonalRefused for any other refusal of the grant
     */
    private UUID personalCall(PersonalAttemptCredential credential, Bound bound) {
        return switch (personal.grant(credential, bound)) {
            case PersonalGrant.Granted(UUID callId) -> callId;
            case PersonalGrant.Refused(PersonalGrant.Reason reason)
            when reason == PersonalGrant.Reason.STALE_ATTEMPT ->
                throw new ClaimLost(new IllegalStateException("The personal attempt's lease ended"));
            case PersonalGrant.Refused(PersonalGrant.Reason reason) -> throw new PersonalRefused(reason);
        };
    }

    /** After the call's row committed, so a failure here cannot refuse the call: readers only see the change late. */
    private void opened(CallAttempt attempt) {
        try {
            owners.billing(attempt.source()).opened(attempt);
        } catch (RuntimeException failed) {
            log.warn(
                    "An attempt's admitted model call was not published: source={}, id={}, error={}",
                    attempt.source(),
                    attempt.id(),
                    failed.getClass().getSimpleName());
        }
    }

    /** Names the practice whose review session makes the call (pi-provider.ts). */
    static final String PRACTICE_HEADER = "X-Agent-Practice";

    static final String STEP_HEADER = "X-Agent-Step";

    private static final Pattern PRACTICE_ID = Pattern.compile("[1-9][0-9]{0,17}");
    private static final Pattern STEP_ID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /** A practice outside a workflow has no step to name. */
    static @Nullable PracticeSession namedSession(HttpHeaders headers) {
        String step = headers.getFirst(STEP_HEADER);
        String named = headers.getFirst(PRACTICE_HEADER);
        if (headers.getOrEmpty(STEP_HEADER).size() > 1
                || headers.getOrEmpty(PRACTICE_HEADER).size() > 1
                || (step != null && !STEP_ID.matcher(step).matches())) throw invalidSession();
        if (named == null || !PRACTICE_ID.matcher(named).matches()) {
            if (step != null) throw invalidSession();
            return null;
        }
        return new PracticeSession(step == null ? null : UUID.fromString(step), Long.parseLong(named));
    }

    private static ResponseStatusException invalidSession() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "The review step or its practice is invalid.");
    }

    /**
     * The position of a review sandbox's practice in the job's start order, which follows its assignments.
     * Null for any other call and for a practice that the job does not measure.
     */
    @Nullable
    Integer sessionRank(ProxyRouting routing, @Nullable Long practiceId) {
        var attempt = routing.ownedAttempt();
        if (practiceId == null || attempt == null) return null;
        return owners.billing(attempt.source()).rank(attempt, practiceId);
    }

    private UUID openInstallation(LlmBudget.Choice choice, OpenCall open) {
        return recorder.openInstallation(open, choice)
                .orElseThrow(() -> new BudgetHeld(ProxyRefusal.BUDGET, UsageFundingSource.INSTANCE));
    }

    private UUID probeCall(ProxyRouting routing, Bound bound, String upstreamModel) {
        UUID call = Objects.requireNonNull(ownTransaction.execute(status -> {
            var attempt = routing.attempt();
            if (attempt.runId() != null || attempt.number() != 0)
                throw new IllegalArgumentException("A capability probe has no run or action");
            var choice = routing.workspaceId() == null ? recorder.lockInstallationBudget() : null;
            var charge = admission.admitProbe(new LlmModelResolver.ConnectionRef(
                    routing.connectionScope(), routing.connectionId(), routing.modelId(), routing.workspaceId()));
            if (!charge.model().equals(upstreamModel))
                throw new LlmModelUnavailableException("The probe model changed before the call started");
            var open = new OpenCall(
                    routing.workspaceId(),
                    null,
                    null,
                    "MODEL_CAPABILITY_PROBE",
                    UsageSourceType.PROBE,
                    attempt.sourceId(),
                    0,
                    null,
                    ModelKind.CHAT,
                    null,
                    charge.model(),
                    charge.price(),
                    costBound(charge.price(), bound),
                    null,
                    recorder.recoveryDeadline(LlmModelProbeGateway.CALL_TIMEOUT),
                    routing.connectionScope() == UsageFundingSource.INSTANCE ? routing.modelId() : null);
            if (choice != null) return openInstallation(choice, open);
            hold(routing, open);
            return recorder.open(open);
        }));
        if (routing.workspaceId() != null) budgetGate.spent(routing.workspaceId());
        return call;
    }

    /**
     * A mentor attempt has no run to settle its call. The row uses the call's work deadline for recovery.
     * If the replica stops, the ledger settles the row as unverifiable at its bound. The workspace must permit
     * the hold before the row opens. An earlier erasure refuses the call. A later erasure selects it through
     * its review.
     *
     * @throws ClaimLost when the lease no longer holds the attempt, or the owner's writes are refused
     */
    private UUID mentorCall(ProxyRouting routing, CallAttempt attempt, Bound bound, String upstreamModel) {
        long workspaceId = attempt.workspaceId();
        Instant until = Objects.requireNonNull(routing.workDeadline(), "a mentor call has a work deadline");
        UUID call = Objects.requireNonNull(ownTransaction.execute(status -> {
            // The review the attempt answers: a person's erasure selects the row through it (AgentPersonDataCatalog).
            var bill = bill(attempt, null);
            var charge = admission.admitRoute(new LlmModelResolver.ConnectionRef(
                    routing.connectionScope(), routing.connectionId(), routing.modelId(), workspaceId));
            if (!charge.model().equals(upstreamModel))
                throw new LlmModelUnavailableException("The mentor's model changed before the call started");
            var cost = costBound(charge.price(), bound);
            if (cost == null)
                throw new BudgetHeld(ProxyRefusal.BUDGET, charge.price().fundingSource());
            var open = new OpenCall(
                    workspaceId,
                    null,
                    null,
                    UsageSourceType.MENTOR_ATTEMPT.name(),
                    UsageSourceType.MENTOR_ATTEMPT,
                    attempt.id(),
                    attempt.number(),
                    bill.reviewId(),
                    ModelKind.CHAT,
                    null,
                    charge.model(),
                    charge.price(),
                    cost,
                    null,
                    recorder.recoveryDeadline(
                            Duration.between(Instant.now(), until).plus(MENTOR_SETTLE_GRACE)),
                    routing.connectionScope() == UsageFundingSource.INSTANCE ? routing.modelId() : null);
            return write(routing, bound, open);
        }));
        budgetGate.spent(workspaceId);
        opened(attempt);
        return call;
    }

    /** How long after its work deadline an open mentor call's row waits before recovery settles it. */
    static final Duration MENTOR_SETTLE_GRACE = Duration.ofMinutes(2);

    /** The most that the call can cost at its frozen price. */
    static @Nullable BigDecimal costBound(LlmPriceSnapshot price, Bound bound) {
        Long output = bound.outputTokens();
        return output == null ? null : price.upperBound(bound.inputBytes(), output);
    }

    /** The row of a call that a run's claim made, at the model and rates that its attempt froze. */
    private OpenCall runCall(
            ProxyRouting.BilledAttempt billed, CallAttempt attempt, UUID runId, Bound bound, Bill bill) {
        boolean turn = attempt.source() == CallSource.TURN;
        FrozenCharge charge = turn ? turnCharge(bill.admission()) : reviewCharge(bill.admission());
        return new OpenCall(
                attempt.workspaceId(),
                runId,
                billed.epoch(),
                turn ? UsageSourceType.CONVERSATION_TURN.name() : "PRACTICE_REVIEW",
                billed.sourceType(),
                attempt.id(),
                attempt.number(),
                bill.reviewId(),
                ModelKind.CHAT,
                bill.session(),
                charge.model(),
                charge.price(),
                costBound(charge.price(), bound));
    }

    /** A turn whose admission cannot be read still bills, at unknown rates. */
    private static FrozenCharge turnCharge(@Nullable JsonNode admission) {
        return ConversationTurnAdmission.read(admission, LlmPriceJson::isPrice)
                .flatMap(admitted ->
                        LlmPriceJson.read(admitted.price()).map(price -> new FrozenCharge(admitted.model(), price)))
                .orElse(FrozenCharge.UNKNOWN);
    }

    private FrozenCharge reviewCharge(@Nullable JsonNode admission) {
        var frozen = Objects.requireNonNull(admission, "a review attempt froze its model");
        return FrozenCharge.of(ConfigSnapshot.fromJson(frozen, mapper).model());
    }

    /**
     * Measures the call when it ends. Never throws, so accounting never breaks the proxied response: a lost
     * measurement leaves the row open until its claim's end settles it unverifiable, and is counted. The budget gate
     * of this replica sees the call's cost at once.
     *
     * @param usage {@code null} when the provider reported no usage or the call ended without an answer
     */
    void complete(ProxyRouting routing, UUID call, @Nullable CallUsage usage, @Nullable ModelCallFailure failure) {
        Long workspaceId = routing.workspaceId();
        try {
            ownTransaction.executeWithoutResult(status -> {
                if (routing.attempt().sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT)
                    drafts.lockForUsage(routing.sourceId());
                boolean measured = recorder.complete(call, workspaceId, usage, failure);
                if (measured
                        && usage != null
                        && routing.attempt().sourceType() == UsageSourceType.PRODUCT_FEEDBACK_DRAFT)
                    drafts.count(
                            routing.sourceId(),
                            usage.inputTokens() + usage.cacheReadTokens() + usage.cacheWriteTokens(),
                            usage.outputTokens());
            });
            if (workspaceId != null) budgetGate.spent(workspaceId);
        } catch (RuntimeException e) {
            log.warn("Lost the measurement of model call {}; its claim's end settles it unverifiable", call, e);
            meterRegistry
                    .counter(AgentMetrics.LLM_PROXY_USAGE_ACCUMULATE_FAILURE)
                    .increment();
        }
    }

    static CallUsage usage(ProxyTokenUsage usage) {
        return new CallUsage(
                usage.billableInputTokens(),
                usage.outputTokens(),
                usage.cacheReadTokens(),
                usage.cacheWriteTokens(),
                usage.reasoningTokens(),
                0);
    }
}
