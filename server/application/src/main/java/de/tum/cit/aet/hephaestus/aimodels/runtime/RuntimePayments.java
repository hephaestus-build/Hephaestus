package de.tum.cit.aet.hephaestus.aimodels.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallLimit;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ModelLimits;
import de.tum.cit.aet.hephaestus.aimodels.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageCallState;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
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

/** The caller holds the review or session lock. The open usage row owns the grant and its maximum charge. */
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
    private final JsonMapper json;

    public record Attempt(
            long workspace, @Nullable UUID review, UUID run, String call, int attempt, String inputDigest) {
        UsageSourceType source() {
            return review == null ? UsageSourceType.CONVERSATION_TURN : UsageSourceType.REVIEW_JOB;
        }
    }

    /** The bytes of one request on the wire. The runtime keeps a conversation within them. */
    private static final int MAX_REQUEST = 512000;

    private static void check(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }

    private @Nullable LlmUsageEvent existing(Attempt attempt, int number) {
        return ledger.findByWorkspaceIdAndSourceIdAndRuntimeCallAndSourceAttempt(
                        attempt.workspace(), attempt.run(), attempt.call(), number)
                .orElse(null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode reserve(
            Attempt attempt,
            ModelRoute route,
            String version,
            String role,
            int input,
            @Nullable BigDecimal cap,
            boolean deciding,
            boolean needsDecision) {
        var prior = existing(attempt, attempt.attempt());
        var request = json.createObjectNode()
                .put("version", version)
                .put("role", role)
                .put("maxInput", input)
                .put("inputDigest", attempt.inputDigest());
        if (prior != null) {
            check(Objects.equals(attempt.review(), prior.getReviewId()), "conflict");
            var stored = Objects.requireNonNull(prior.getRuntimeAttempt());
            for (var key : request.propertyNames()) check(stored.path(key).equals(request.path(key)), "conflict");
            check(prior.getCallState() == UsageCallState.OPEN, "stale");
            return grant(prior, stored);
        }
        if (attempt.attempt() > 1) {
            var previous = existing(attempt, attempt.attempt() - 1);
            if (previous == null || previous.getCallState() != UsageCallState.ENDED)
                throw new IllegalArgumentException("outOfOrder");
            var settled = Objects.requireNonNull(previous.getRuntimeAttempt());
            check(
                    "failed".equals(settled.path("end").asString(""))
                            && settled.path("role").asString().equals(role)
                            && settled.path("inputDigest").asString().equals(attempt.inputDigest()),
                    "conflict");
        }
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
        var allowance = needsDecision && !deciding ? price.upperBound(MAX_REQUEST, modelOutput) : BigDecimal.ZERO;
        if (cap != null) {
            var spent = ledger.reviewSpend(attempt.workspace(), Objects.requireNonNull(attempt.review()));
            check(
                    spent.priced() && allowance != null && fits(cap.subtract(spent.cost()), bound, allowance, deciding),
                    "budget");
        }
        var required = bound == null || allowance == null ? null : bound.add(allowance);
        var hold = budgets.hold(
                attempt.workspace(), attempt.source(), price.fundingSource(), price.pricingState(), required);
        if (hold == LlmBudgetHold.HELD_BY_OPEN_CALLS) return waiting();
        check(hold == LlmBudgetHold.FITS, "budget");
        var limits = pools.lockAdmission(pool).orElseThrow(() -> new IllegalArgumentException("unbound"));
        check(pool.equals(resolver.resolveCallPool(model.connectionRef())), "unbound");
        var used = ledger.runtimeCapacity(pool, attempt.workspace(), attempt.run());
        int output = withinPool(modelOutput, input, limits);
        check(output > 0, "budget");
        request.put("maxOutput", output);
        boolean review = attempt.review() != null;
        if (!hasRoom(limits, used, review)
                || exceeds(limits.getRequestsPerMinute(), used.getCalls() + 1L)
                || exceeds(limits.getInputTokensPerMinute(), used.getInputs() + input)
                || exceeds(limits.getOutputTokensPerMinute(), used.getOutputs() + output)
                || exceeds(limits.getTokensPerMinute(), used.getInputs() + used.getOutputs() + input + output)) {
            if (review) pools.waitForTurn(pool, attempt.workspace(), attempt.run());
            return waiting();
        }
        if (review) pools.leaveQueue(pool, attempt.workspace(), attempt.run());
        var mark = limits.getThrottleMark();
        if (mark != null) request.put("throttleMark", mark.longValue());
        int limit = LlmCallLimit.effective(limits.getLearnedLimit(), limits.getMaxConcurrentCalls());
        if (used.getBusy() + 1 == limit || (review && used.getReviews() + 1 == limit - LlmCallLimit.reserve(limit)))
            request.put("saturated", true);
        var target = frozen.target();
        var scope = Objects.requireNonNull(target.scope());
        var id = usage.open(new LlmUsageRecorder.OpenCall(
                attempt.workspace(),
                null,
                null,
                attempt.review() == null ? "RUNTIME_SESSION" : "RUNTIME_REVIEW",
                attempt.source(),
                attempt.run(),
                attempt.attempt(),
                attempt.review(),
                deciding ? ModelKind.DECISION : ModelKind.CHAT,
                null,
                frozen.upstreamModelId(),
                price,
                bound,
                null,
                null,
                scope == UsageFundingSource.INSTANCE ? target.modelId() : null));
        var row = ledger.lockCall(id, attempt.workspace()).orElseThrow();
        request.putObject("binding")
                .put("id", scope.name().toLowerCase(Locale.ROOT) + ":" + target.modelId())
                .put("digest", CanonicalDigest.sha256Hex(frozen.upstreamModelId()));
        request.set("frozen", frozen.json());
        row.setRuntimeAttempt(request);
        row.setRuntimeCall(attempt.call());
        row.setRuntimePoolId(pool);
        row.setRuntimeExpiresAt(ledger.databaseClock().plusSeconds(60).truncatedTo(ChronoUnit.MILLIS));
        return grant(row, request);
    }

    static boolean hasRoom(
            LlmCallPoolRepository.Admission limits, LlmUsageEventRepository.Capacity used, boolean review) {
        int limit = LlmCallLimit.effective(limits.getLearnedLimit(), limits.getMaxConcurrentCalls());
        return limits.getCooldownMillis() == 0
                && used.getBusy() < limit
                && (!review || (used.getTurn() && used.getReviews() < limit - LlmCallLimit.reserve(limit)));
    }

    /** The admin's limits of the pool can make one answer shorter than the model allows. */
    static int withinPool(int modelOutput, int input, LlmCallPoolRepository.Admission limits) {
        long output = modelOutput;
        Number perCall = limits.getTokensPerCall();
        Number outputPerMinute = limits.getOutputTokensPerMinute();
        Number perMinute = limits.getTokensPerMinute();
        if (perCall != null) output = Math.min(output, perCall.longValue() - input);
        if (outputPerMinute != null) output = Math.min(output, outputPerMinute.longValue());
        if (perMinute != null) output = Math.min(output, perMinute.longValue() - input);
        return (int) Math.max(output, 0);
    }

    private boolean exceeds(@Nullable Number maximum, long actual) {
        return maximum != null && actual > maximum.longValue();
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

    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode dispatch(Attempt attempt, ModelRoute route, String lease) {
        var row = leased(attempt, lease);
        if (row.getDispatchedAt() != null || row.getCallState() != UsageCallState.OPEN)
            return json.createObjectNode().put("state", "reconcile");
        var snapshot = Objects.requireNonNull(row.getRuntimeAttempt()).required("frozen");
        check(models.readmit(route, snapshot).isPresent(), "unbound");
        var ref = ConfigSnapshot.fromJson(snapshot, json).model().connectionRef();
        check(Objects.requireNonNull(row.getRuntimePoolId()).equals(resolver.resolveCallPool(ref)), "unbound");
        var now = ledger.databaseClock();
        check(send(now, row.getDispatchedAt(), Objects.requireNonNull(row.getRuntimeExpiresAt())), "stale");
        row.setDispatchedAt(now);
        return json.createObjectNode().put("state", "send");
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode settle(Attempt attempt, JsonNode body, String digest) {
        var row = leased(attempt, body.required("lease").asString());
        var state = (ObjectNode) Objects.requireNonNull(row.getRuntimeAttempt()).deepCopy();
        var recorded = json.createObjectNode().put("recorded", true);
        if (digest.equals(state.path("settlement").asString(""))) return recorded;
        check(row.getCallState() == UsageCallState.OPEN, "conflict");
        String end = body.required("end").asString();
        boolean dispatched = row.getDispatchedAt() != null;
        check(dispatched || (end.equals("refused") && !body.has("usage")), "conflict");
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
        boolean uncertain = end.equals("uncertain") || (dispatched && measured == null && !throttled);
        if (throttled) {
            check(dispatched && end.equals("failed") && measured == null, "invalid");
            learn(row, state, body.required("cooldownMs").intValue());
        } else if (end.equals("usable") && state.path("saturated").asBoolean(false)) {
            learn(row, state, 0);
        }
        state.put("settlement", digest).put("end", uncertain ? "uncertain" : end);
        if (measured != null)
            state.put("elapsedMs", body.path("usage").path("elapsedMs").longValue());
        row.setRuntimeAttempt(state);
        if (!uncertain)
            check(
                    usage.complete(
                            row.getId(),
                            attempt.workspace(),
                            dispatched && measured != null ? measured : LlmUsageRecorder.CallUsage.NONE),
                    "conflict");
        return recorded;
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

    static boolean fits(BigDecimal remaining, @Nullable BigDecimal cost, BigDecimal decision, boolean deciding) {
        return cost != null && remaining.compareTo(deciding ? cost : cost.add(decision)) >= 0;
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
