package de.tum.cit.aet.hephaestus.ai.usage.runtime;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallLimit;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver.InstanceModel;
import de.tum.cit.aet.hephaestus.ai.models.ModelLimits;
import de.tum.cit.aet.hephaestus.ai.models.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.ai.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.ai.usage.UsageCallState;
import de.tum.cit.aet.hephaestus.ai.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The caller holds the lock of the review, the session or the report. The open usage row owns the grant and its maximum
 * charge.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class RuntimePayments {
    private final LlmUsageEventRepository ledger;
    private final LlmUsageRecorder usage;
    private final LlmBudgetService budgets;
    private final LlmCallPoolRepository pools;
    private final LlmCallPoolProperties poolSettings;
    private final RunModelAdmission models;
    private final LlmModelResolver resolver;
    private final LlmAdmissionService admission;
    private final ModelCallOutcomes outcomes;
    private final EmergencyStop stop;
    private final RestoreHold restore;
    private final JsonMapper json;

    /**
     * @param workspace {@code null} for a report draft, whose {@code run} is the id of the report
     * @param sessionAccount the person of the session that makes the call, or {@code null} when it has none
     */
    public record Attempt(
            @Nullable Long workspace,
            @Nullable UUID review,
            UUID run,
            String call,
            int attempt,
            String inputDigest,
            @Nullable Long sessionAccount) {
        public Attempt(
                @Nullable Long workspace,
                @Nullable UUID review,
                UUID run,
                String call,
                int attempt,
                String inputDigest) {
            this(workspace, review, run, call, attempt, inputDigest, null);
        }

        UsageSourceType source() {
            if (workspace == null) return UsageSourceType.PRODUCT_FEEDBACK_DRAFT;
            return review == null ? UsageSourceType.CONVERSATION_TURN : UsageSourceType.REVIEW_JOB;
        }
    }

    /**
     * What a call asks for.
     *
     * @param deciding whether the call itself takes the decision
     * @param needsDecision whether the run still needs the charge of a decision after this call
     */
    public record Question(
            String version,
            String role,
            int input,
            boolean deciding,
            boolean needsDecision,
            @Nullable JsonNode cause) {}

    /**
     * What the call of a report draft asks for.
     *
     * @param outputLimit the most tokens that the answer needs
     * @param settleAfter when an answer that never came counts at its bound
     */
    public record Draft(String role, int input, int outputLimit, Instant settleAfter) {}

    /** The bytes of one request on the wire. The runtime keeps a conversation within them. */
    private static final int MAX_REQUEST = 512000;

    private static void check(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }

    private void requireNoStop() {
        check(!stop.isOn() && !restore.heldForStart(), "paused");
    }

    private @Nullable LlmUsageEvent existing(Attempt attempt, int number) {
        Long workspace = attempt.workspace();
        return (workspace == null
                        ? ledger.findByWorkspaceIdIsNullAndSourceIdAndRuntimeCallAndSourceAttempt(
                                attempt.run(), attempt.call(), number)
                        : ledger.findByWorkspaceIdAndSourceIdAndRuntimeCallAndSourceAttempt(
                                workspace, attempt.run(), attempt.call(), number))
                .orElse(null);
    }

    private ObjectNode request(Attempt attempt, String version, String role, int input) {
        return json.createObjectNode()
                .put("version", version)
                .put("role", role)
                .put("maxInput", input)
                .put("inputDigest", attempt.inputDigest());
    }

    /** The grant that this exact attempt already holds, or null when a new row may open for it. */
    private @Nullable JsonNode held(Attempt attempt, JsonNode request) {
        var prior = existing(attempt, attempt.attempt());
        if (prior != null) {
            check(Objects.equals(attempt.review(), prior.getReviewId()), "conflict");
            var stored = Objects.requireNonNull(prior.getRuntimeAttempt());
            for (var key : request.propertyNames()) check(stored.path(key).equals(request.path(key)), "conflict");
            check(prior.getCallState() == UsageCallState.OPEN, "stale");
            return grant(prior, stored);
        }
        if (attempt.attempt() == 1) return null;
        var previous = existing(attempt, attempt.attempt() - 1);
        if (previous == null) throw new IllegalArgumentException("outOfOrder");
        var settled = Objects.requireNonNull(previous.getRuntimeAttempt());
        String end = settled.path("end").asString("");
        // A call whose answer was lost stays open with its charge, and the same call may ask again.
        boolean lost = previous.getCallState() == UsageCallState.OPEN && end.equals("uncertain");
        if (!lost && previous.getCallState() != UsageCallState.ENDED) throw new IllegalArgumentException("outOfOrder");
        check(
                (lost || end.equals("failed"))
                        && settled.path("role").equals(request.path("role"))
                        && settled.path("inputDigest").asString().equals(attempt.inputDigest()),
                "conflict");
        return null;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode reserve(Attempt attempt, ModelRoute route, Question question) {
        requireNoStop();
        long workspace = Objects.requireNonNull(attempt.workspace());
        int input = question.input();
        var request = request(attempt, question.version(), question.role(), input);
        var held = held(attempt, request);
        if (held != null) return held;
        var frozen = models.freeze(route).orElseThrow(() -> new IllegalArgumentException("unbound"));
        var model = ConfigSnapshot.fromJson(frozen.json(), json).model();
        var price = Objects.requireNonNull(model.priceSnapshot());
        var pool = resolver.resolveCallPool(model.connectionRef());
        if (pool == null) throw new IllegalArgumentException("unbound");
        check(input <= MAX_REQUEST, "invalid");
        // An answer can use the output maximum of the model. The call holds that charge until it settles.
        Integer modelOutput = frozen.maxOutputTokens() != null
                ? frozen.maxOutputTokens()
                : ModelLimits.derivedMaxOutputTokens(frozen.contextWindow());
        if (modelOutput == null) throw new IllegalArgumentException("unbound");
        var bound = price.upperBound(input, modelOutput);
        check(bound == null || bound.compareTo(LlmPriceSnapshot.MAX_COST) < 0, "budget");
        var allowance = question.needsDecision() && !question.deciding()
                ? price.upperBound(MAX_REQUEST, modelOutput)
                : BigDecimal.ZERO;
        var required = bound == null || allowance == null ? null : bound.add(allowance);
        var hold = budgets.hold(workspace, attempt.source(), price.fundingSource(), price.pricingState(), required);
        if (hold == LlmBudgetHold.HELD_BY_OPEN_CALLS) return waiting();
        check(hold == LlmBudgetHold.FITS, "budget");
        var limits = pools.lockAdmission(pool).orElseThrow(() -> new IllegalArgumentException("unbound"));
        check(pool.equals(resolver.resolveCallPool(model.connectionRef())), "unbound");
        var used = ledger.runtimeCapacity(pool, workspace, attempt.run());
        int output = CallCapacity.withinPool(modelOutput, input, limits);
        check(output > 0, "budget");
        request.put("maxOutput", output);
        boolean review = attempt.review() != null;
        if (!CallCapacity.fits(limits, used, review, input, output)) {
            if (review) pools.waitForTurn(pool, workspace, attempt.run());
            return waiting();
        }
        if (review) pools.leaveQueue(pool, workspace, attempt.run());
        CallCapacity.observe(request, limits, used, review);
        var target = frozen.target();
        var scope = Objects.requireNonNull(target.scope());
        var id = usage.open(new LlmUsageRecorder.OpenCall(
                workspace,
                attempt.review() == null ? "RUNTIME_SESSION" : "RUNTIME_REVIEW",
                attempt.source(),
                attempt.run(),
                attempt.attempt(),
                attempt.review(),
                question.deciding() ? ModelKind.DECISION : ModelKind.CHAT,
                null,
                frozen.upstreamModelId(),
                price,
                bound,
                null,
                null,
                scope == UsageFundingSource.INSTANCE ? target.modelId() : null));
        request.set("binding", binding(scope, Objects.requireNonNull(target.modelId()), frozen.upstreamModelId()));
        request.set("frozen", frozen.json());
        if (question.cause() != null) request.set("cause", question.cause());
        return opened(id, attempt, request, pool);
    }

    private ObjectNode binding(UsageFundingSource scope, long modelId, String upstreamModelId) {
        return json.createObjectNode()
                .put("id", scope.name().toLowerCase(Locale.ROOT) + ":" + modelId)
                .put("digest", CanonicalDigest.sha256Hex(upstreamModelId));
    }

    private JsonNode opened(UUID id, Attempt attempt, ObjectNode request, long pool) {
        var row = ledger.lockCall(id, attempt.workspace()).orElseThrow();
        row.setRuntimeAttempt(request);
        row.setRuntimeCall(attempt.call());
        row.setRuntimePoolId(pool);
        row.setSessionAccountId(attempt.sessionAccount());
        row.setRuntimeExpiresAt(ledger.databaseClock().plusSeconds(60).truncatedTo(ChronoUnit.MILLIS));
        return grant(row, request);
    }

    /**
     * Opens a call that the installation pays for. It locks the budget, the model and the pool in this order. The
     * caller holds the report.
     *
     * @param admitted takes the report's own quota as the last lock; {@code false} opens nothing
     * @return empty when {@code admitted} refused
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<JsonNode> reserveForInstance(Attempt attempt, long modelId, Draft draft, BooleanSupplier admitted) {
        check(attempt.workspace() == null && attempt.review() == null, "denied");
        requireNoStop();
        int input = draft.input();
        var request = request(attempt, draft.role(), draft.role(), input);
        var held = held(attempt, request);
        if (held != null) return Optional.of(held);
        check(input <= MAX_REQUEST, "invalid");
        var budget = usage.lockInstallationBudget();
        InstanceModel model = resolver.resolveInstanceModel(modelId);
        if (model == null) throw new IllegalArgumentException("unbound");
        var charge = admission.admitInstance(modelId);
        String upstream = model.credential().upstreamModelId();
        check(charge.model().equals(upstream), "unbound");
        long pool = model.credential().callPoolId();
        Integer modelOutput = model.maxOutputTokens() != null
                ? model.maxOutputTokens()
                : ModelLimits.derivedMaxOutputTokens(model.contextWindow());
        int most = modelOutput == null ? draft.outputLimit() : Math.min(modelOutput, draft.outputLimit());
        var limits = pools.lockAdmission(pool).orElseThrow(() -> new IllegalArgumentException("unbound"));
        int output = CallCapacity.withinPool(most, input, limits);
        check(output > 0, "budget");
        // Workspace 0 does not exist. A draft takes no place in the order of the reviews.
        var used = ledger.runtimeCapacity(pool, 0, attempt.run());
        if (!CallCapacity.fits(limits, used, false, input, output)) return Optional.of(waiting());
        if (!admitted.getAsBoolean()) return Optional.empty();
        request.put("maxOutput", output);
        CallCapacity.observe(request, limits, used, false);
        request.set("binding", binding(UsageFundingSource.INSTANCE, modelId, upstream));
        var id = usage.openInstallation(
                        new LlmUsageRecorder.OpenCall(
                                null,
                                "REPORT_DRAFT",
                                attempt.source(),
                                attempt.run(),
                                attempt.attempt(),
                                null,
                                ModelKind.CHAT,
                                null,
                                upstream,
                                charge.price(),
                                charge.price().upperBound(input, output),
                                null,
                                draft.settleAfter(),
                                modelId),
                        budget)
                .orElseThrow(() -> new IllegalArgumentException("budget"));
        return Optional.of(opened(id, attempt, request, pool));
    }

    /** Permits the request once, while the instance still offers the model that the reservation froze. */
    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode dispatchForInstance(Attempt attempt, long modelId, String lease) {
        var row = leased(attempt, lease);
        if (row.getDispatchedAt() != null || row.getCallState() != UsageCallState.OPEN) return reconcile();
        requireNoStop();
        InstanceModel model = resolver.resolveInstanceModel(modelId);
        check(
                model != null
                        && Objects.equals(
                                row.getRuntimePoolId(), model.credential().callPoolId())
                        && binding(
                                        UsageFundingSource.INSTANCE,
                                        modelId,
                                        model.credential().upstreamModelId())
                                .equals(Objects.requireNonNull(row.getRuntimeAttempt())
                                        .path("binding")),
                "unbound");
        return sent(row);
    }

    private JsonNode waiting() {
        return json.createObjectNode()
                .put("state", "waiting")
                .put("retryAt", ledger.databaseClock().plusSeconds(2).toString());
    }

    private JsonNode grant(LlmUsageEvent row, JsonNode request) {
        return json.createObjectNode()
                .put("state", "granted")
                .put("lease", row.getId().toString())
                .put("maxOutput", request.required("maxOutput").intValue())
                .put(
                        "expires",
                        Objects.requireNonNull(row.getRuntimeExpiresAt()).toString())
                .set("binding", request.required("binding"));
    }

    private LlmUsageEvent leased(Attempt attempt, String lease) {
        var row = existing(attempt, attempt.attempt());
        if (row == null && attempt.review() == null) row = detached(attempt, UUID.fromString(lease));
        if (row == null || !row.getId().toString().equals(lease)) throw new IllegalArgumentException("denied");
        check(
                Objects.requireNonNull(row.getRuntimeAttempt())
                                .path("inputDigest")
                                .asString()
                                .equals(attempt.inputDigest())
                        && Objects.equals(attempt.review(), row.getReviewId()),
                "conflict");
        return row;
    }

    /**
     * The erasure of a report takes the report from the charge, and the erasure of a person takes their session. A late
     * answer finds its charge by the lease.
     */
    private @Nullable LlmUsageEvent detached(Attempt attempt, UUID lease) {
        return ledger.lockCall(lease, attempt.workspace())
                .filter(row ->
                        attempt.call().equals(row.getRuntimeCall()) && row.getSourceAttempt() == attempt.attempt())
                .orElse(null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode dispatch(Attempt attempt, ModelRoute route, String lease) {
        var row = leased(attempt, lease);
        if (row.getDispatchedAt() != null || row.getCallState() != UsageCallState.OPEN) return reconcile();
        requireNoStop();
        var snapshot = Objects.requireNonNull(row.getRuntimeAttempt()).required("frozen");
        check(models.readmit(route, snapshot).isPresent(), "unbound");
        var ref = ConfigSnapshot.fromJson(snapshot, json).model().connectionRef();
        check(Objects.requireNonNull(row.getRuntimePoolId()).equals(resolver.resolveCallPool(ref)), "unbound");
        return sent(row);
    }

    private JsonNode reconcile() {
        return json.createObjectNode().put("state", "reconcile");
    }

    private JsonNode sent(LlmUsageEvent row) {
        var now = ledger.databaseClock();
        check(send(now, row.getDispatchedAt(), Objects.requireNonNull(row.getRuntimeExpiresAt())), "stale");
        row.setDispatchedAt(now);
        return json.createObjectNode().put("state", "send");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode settle(Attempt attempt, JsonNode body, String digest) {
        return record(attempt, body, digest, _ -> {});
    }

    /** @param counted takes the measured tokens once, in this transaction */
    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode settle(
            Attempt attempt, JsonNode body, String digest, Consumer<LlmUsageRecorder.CallUsage> counted) {
        return record(attempt, body, digest, counted);
    }

    private JsonNode record(
            Attempt attempt, JsonNode body, String digest, Consumer<LlmUsageRecorder.CallUsage> counted) {
        var row = leased(attempt, body.required("lease").asString());
        var state = (ObjectNode) Objects.requireNonNull(row.getRuntimeAttempt()).deepCopy();
        var recorded = json.createObjectNode().put("recorded", true);
        if (digest.equals(state.path("settlement").asString(""))) return recorded;
        // An erasure settles the call of a report draft or of a session at its bound, and the deadline that of a draft.
        // Its measurement still replaces that.
        boolean late = attempt.review() == null && row.getCallState() == UsageCallState.SETTLED;
        String end = body.required("end").asString();
        boolean dispatched = row.getDispatchedAt() != null;
        // The runtime sends nothing to the provider before the dispatch. It can be uncertain because it got no answer
        // here, and then the row knows more: nothing was sent, so the next attempt may ask.
        boolean unsent = !dispatched && !body.has("usage") && (end.equals("refused") || end.equals("uncertain"));
        boolean released = unsent && row.getCallState() == UsageCallState.ENDED && !state.has("settlement");
        check(late || released || row.getCallState() == UsageCallState.OPEN, "conflict");
        check(dispatched || unsent, "conflict");
        var measured = body.has("usage")
                ? measure(
                        body.path("usage"),
                        state.required("maxInput").intValue(),
                        state.required("maxOutput").intValue())
                : null;
        if (end.equals("usable")) {
            check(measured != null && measured.outputTokens() > 0, "invalid");
            state.set("response", body.required("response"));
        } else state.put("reason", body.required("reason").asString());
        if (state.has("settlement"))
            check(
                    "uncertain".equals(state.path("end").asString()) && measured != null && !end.equals("uncertain"),
                    "conflict");
        // A provider that is over its rate refuses the request before it does work: no answer, no charge.
        boolean throttled = body.has("cooldownMs");
        // Any other provider error without a measurement cannot license a second purchase.
        boolean uncertain = dispatched && (end.equals("uncertain") || (measured == null && !throttled));
        if (throttled) {
            check(dispatched && end.equals("failed") && measured == null, "invalid");
            learn(row, state, body.required("cooldownMs").intValue());
        } else if (end.equals("usable") && state.path("saturated").asBoolean(false)) {
            learn(row, state, 0);
        }
        // A late measurement of an uncertain call does not count that call again.
        if (!state.has("settlement")) outcomes.ended(row, outcome(dispatched, throttled, end, body));
        String stored = unsent && end.equals("uncertain") ? "failed" : end;
        state.put("settlement", digest).put("end", uncertain ? "uncertain" : stored);
        if (measured != null)
            state.put("elapsedMs", body.path("usage").path("elapsedMs").longValue());
        row.setRuntimeAttempt(state);
        if (uncertain || released) return recorded;
        var charged = dispatched && measured != null ? measured : LlmUsageRecorder.CallUsage.NONE;
        check(usage.complete(row.getId(), attempt.workspace(), charged), "conflict");
        counted.accept(charged);
        return recorded;
    }

    private static ModelCallOutcomes.Outcome outcome(boolean dispatched, boolean throttled, String end, JsonNode body) {
        if (!dispatched) return ModelCallOutcomes.Outcome.REFUSED;
        if (throttled) return ModelCallOutcomes.Outcome.THROTTLED;
        // The runtime reports an answer that reached the output maximum as failed, with this reason.
        boolean answered =
                end.equals("usable") || body.path("reason").asString("").equals("ANSWER_TOO_LONG");
        return answered ? ModelCallOutcomes.Outcome.FINISHED : ModelCallOutcomes.Outcome.FAILED;
    }

    private void learn(LlmUsageEvent row, JsonNode state, int cooldownMs) {
        long id = Objects.requireNonNull(row.getRuntimePoolId());
        var pool = pools.lockAdmission(id).orElse(null);
        if (pool == null || (row.getFundingSource() != UsageFundingSource.INSTANCE && !pool.getDedicated())) return;
        if (cooldownMs > 0)
            pools.coolDown(id, Math.min(cooldownMs, poolSettings.maxCooldown().toMillis()));
        // Several concurrent calls can encounter the same rejection. Reduce the limit once for that group.
        Long mark = state.has("throttleMark") ? state.required("throttleMark").longValue() : null;
        if (!Objects.equals(mark, pool.getThrottleMark())) return;
        var maximum = pool.getMaxConcurrentCalls();
        if (cooldownMs > 0) {
            int limit = LlmCallLimit.effective(pool.getLearnedLimit(), maximum);
            pools.throttled(id, new LlmCallLimit(limit, 0).afterThrottle().learned());
        } else if (maximum == null || pool.getLearnedLimit() < maximum) {
            var next =
                    new LlmCallLimit(pool.getLearnedLimit(), pool.getLimitCredit()).afterServedCall(pool.getProbing());
            pools.learned(id, next.learned(), next.credit());
        }
    }

    /** A run can wait on several pools. Its open charges remain until settlement. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void stopWaiting(long workspace, UUID run) {
        pools.leaveQueue(null, workspace, run);
    }

    @OrganizationJob
    @Scheduled(fixedDelay = 30000)
    @Transactional
    @WorkspaceAgnostic("Release expired reservations with no dispatch, locking each grant in its own workspace")
    public void expire() {
        for (var grant : ledger.expiredGrants(ledger.databaseClock())) {
            var row = ledger.lockCall(grant.getId(), grant.getWorkspaceId()).orElse(null);
            if (row != null && row.getDispatchedAt() == null && row.getCallState() == UsageCallState.OPEN)
                usage.complete(row.getId(), grant.getWorkspaceId(), LlmUsageRecorder.CallUsage.NONE);
        }
        pools.expireWaiters();
    }

    static boolean send(Instant now, @Nullable Instant dispatched, Instant expires) {
        return dispatched == null && now.isBefore(expires);
    }

    static LlmUsageRecorder.CallUsage measure(JsonNode value, int input, int output) {
        check(
                value.isObject()
                        && Set.copyOf(value.propertyNames()).equals(Set.of("input", "output", "cached", "elapsedMs")),
                "invalid");
        for (var n : value) check(n.isIntegralNumber() && n.canConvertToInt() && n.intValue() >= 0, "invalid");
        int prompt = value.path("input").intValue();
        int completion = value.path("output").intValue();
        int cached = value.path("cached").intValue();
        check(cached <= prompt && prompt <= input && completion <= output, "invalid");
        return new LlmUsageRecorder.CallUsage(prompt - cached, completion, cached, 0, 0, 0);
    }
}
