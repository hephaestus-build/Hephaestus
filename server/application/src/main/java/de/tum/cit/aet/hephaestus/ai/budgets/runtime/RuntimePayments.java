package de.tum.cit.aet.hephaestus.ai.budgets.runtime;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetHold;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmBudgetService;
import de.tum.cit.aet.hephaestus.ai.budgets.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.ai.models.EgressPolicy;
import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.ai.models.LlmAuthMode;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallLimit;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.ai.models.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelResolver;
import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.ModelLimits;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.ai.usage.LedgerPlaces;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.UsageCallState;
import de.tum.cit.aet.hephaestus.ai.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The caller holds the lock of the review or session. The open usage row owns the grant and its maximum
 * charge.
 */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class RuntimePayments {
    private final LlmUsageEventRepository ledger;
    private final LedgerPlaces places;
    private final TransactionTemplate transactions;
    private final LlmUsageRecorder usage;
    private final LlmBudgetService budgets;
    private final LlmCallPoolRepository pools;
    private final LlmCallPoolProperties poolSettings;
    private final RunModelAdmission models;
    private final LlmModelResolver resolver;
    private final EgressPolicy egress;
    private final ModelCallOutcomes outcomes;
    private final RestoreHold restore;
    private final JsonMapper json;

    /**
     * @param sessionAccount the person of the session that makes the call, or {@code null} when it has none
     */
    public record Attempt(
            long workspace,
            @Nullable UUID review,
            UUID run,
            String call,
            int attempt,
            String inputDigest,
            @Nullable Long sessionAccount) {
        public Attempt(long workspace, @Nullable UUID review, UUID run, String call, int attempt, String inputDigest) {
            this(workspace, review, run, call, attempt, inputDigest, null);
        }

        UsageSourceType source() {
            return review == null ? UsageSourceType.CONVERSATION_TURN : UsageSourceType.REVIEW_JOB;
        }
    }

    /**
     * What a call asks for.
     *
     * @param input the bytes of the text
     * @param images how many images go with the text. The model decides what each can cost
     * @param deciding whether the call itself takes the decision
     * @param needsDecision whether the run still needs the charge of a decision after this call
     */
    public record Question(
            String version,
            String role,
            int input,
            int images,
            boolean deciding,
            boolean needsDecision,
            @Nullable JsonNode cause) {}

    /** The bytes of one request on the wire. The runtime keeps a conversation within them. */
    private static final int MAX_REQUEST = 512000;

    /** The bytes of the label of an image, or of the sentence that replaces an image that the model cannot read. */
    private static final int IMAGE_LABEL = 256;

    private static void check(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }

    private void requireNoStop() {
        check(!restore.heldForStart(), "paused");
    }

    private @Nullable LlmUsageEvent existing(Attempt attempt, int number) {
        return ledger.findByWorkspaceIdAndSourceIdAndRuntimeCallAndSourceAttempt(
                        attempt.workspace(), attempt.run(), attempt.call(), number)
                .orElse(null);
    }

    private ObjectNode request(Attempt attempt, Question question) {
        return json.createObjectNode()
                .put("version", question.version())
                .put("role", question.role())
                .put("text", question.input())
                .put("images", question.images())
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
        long workspace = attempt.workspace();
        var request = request(attempt, question);
        var held = held(attempt, request);
        if (held != null) return held;
        var frozen = models.freeze(route).orElseThrow(() -> new IllegalArgumentException("unbound"));
        var model = ConfigSnapshot.fromJson(frozen.json(), json).model();
        var price = Objects.requireNonNull(model.priceSnapshot());
        var pool = resolver.resolveCallPool(model.connectionRef());
        if (pool == null) throw new IllegalArgumentException("unbound");
        int input = input(question, frozen.imageTokens());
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
        request.put("maxInput", input).put("maxOutput", output).put("answerTool", frozen.forcedToolChoice());
        if (frozen.imageTokens() != null) request.put("imageTokens", frozen.imageTokens());
        boolean review = attempt.review() != null;
        if (!CallCapacity.fits(limits, used, review, input, output)) {
            if (review) pools.waitForTurn(pool, workspace, attempt.run());
            return waiting();
        }
        if (review) pools.leaveQueue(pool, workspace, attempt.run());
        CallCapacity.observe(request, limits, used, review);
        var target = frozen.target();
        var scope = Objects.requireNonNull(target.scope());
        var id = usage.open(new LlmUsageEvent.OpenCall(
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
                scope == UsageFundingSource.INSTANCE ? target.modelId() : null));
        request.set("binding", binding(scope, Objects.requireNonNull(target.modelId()), frozen.upstreamModelId()));
        request.set("frozen", frozen.json());
        if (question.cause() != null) request.set("cause", question.cause());
        return opened(id, attempt, request, pool);
    }

    static int input(Question question, @Nullable Integer imageTokens) {
        long image = IMAGE_LABEL + (imageTokens == null ? 0L : imageTokens);
        long total = question.input() + question.images() * image;
        check(total <= MAX_REQUEST, "tooLarge");
        return (int) total;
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

    private JsonNode waiting() {
        return json.createObjectNode()
                .put("state", "waiting")
                .put("retryAt", ledger.databaseClock().plusSeconds(2).toString());
    }

    private JsonNode grant(LlmUsageEvent row, JsonNode request) {
        var grant = json.createObjectNode()
                .put("state", "granted")
                .put("lease", row.getId().toString())
                .put("maxOutput", request.required("maxOutput").intValue())
                .put("answerTool", request.path("answerTool").asBoolean(false))
                .put(
                        "expires",
                        Objects.requireNonNull(row.getRuntimeExpiresAt()).toString());
        if (request.has("imageTokens")) grant.set("imageTokens", request.path("imageTokens"));
        return grant;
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
     * The erasure of a person takes their session. A late
     * answer finds its charge by the lease.
     */
    private @Nullable LlmUsageEvent detached(Attempt attempt, UUID lease) {
        return ledger.lockCall(lease, attempt.workspace())
                .filter(row ->
                        attempt.call().equals(row.getRuntimeCall()) && row.getSourceAttempt() == attempt.attempt())
                .orElse(null);
    }

    /** What one image can cost in input tokens with the model that the route names now, before any reservation. */
    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode imageTokens(ModelRoute route) {
        var frozen = models.freeze(route).orElseThrow(() -> new IllegalArgumentException("unbound"));
        var answer = json.createObjectNode();
        if (frozen.imageTokens() != null) answer.put("imageTokens", frozen.imageTokens());
        return answer;
    }

    /**
     * The provider address that {@link #dispatch} may give to the runtime for this attempt, or null when the attempt has
     * nothing to send. It passes the policy of the connection test. This asks DNS, so it runs before the transaction
     * that holds the review or the session.
     */
    @Transactional(propagation = Propagation.NEVER)
    public @Nullable String permittedAddress(Attempt attempt) {
        var row = ledger.readRuntimeAttempt(attempt.workspace(), attempt.run(), attempt.call(), attempt.attempt())
                .orElse(null);
        if (row == null || row.getDispatchedAt() != null || row.getCallState() != UsageCallState.OPEN) return null;
        var credential = resolver.resolveCallCredential(connection(row));
        if (credential == null) throw new IllegalArgumentException("unbound");
        String address = credential.baseUrl();
        try {
            egress.validate(address);
        } catch (IllegalArgumentException forbidden) {
            throw new IllegalArgumentException("unbound", forbidden);
        }
        return address;
    }

    private LlmModelResolver.ConnectionRef connection(LlmUsageEvent row) {
        var frozen = Objects.requireNonNull(row.getRuntimeAttempt()).required("frozen");
        return ConfigSnapshot.fromJson(frozen, json).model().connectionRef();
    }

    /**
     * Permits the one request of this attempt. Only this answer carries the address and the key of the provider, and
     * nothing stores it: a repeated dispatch gets {@code reconcile}.
     *
     * @param permitted what {@link #permittedAddress} returned for this attempt
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ModelPermission dispatch(Attempt attempt, ModelRoute route, String lease, @Nullable String permitted) {
        var row = leased(attempt, lease);
        if (row.getDispatchedAt() != null || row.getCallState() != UsageCallState.OPEN)
            return ModelPermission.RECONCILE;
        requireNoStop();
        var snapshot = Objects.requireNonNull(row.getRuntimeAttempt()).required("frozen");
        check(models.readmit(route, snapshot).isPresent(), "unbound");
        var ref = connection(row);
        check(Objects.requireNonNull(row.getRuntimePoolId()).equals(resolver.resolveCallPool(ref)), "unbound");
        var credential = resolver.resolveCallCredential(ref);
        if (credential == null) throw new IllegalArgumentException("unbound");
        // The runtime asks again after a failure, and the new address is then checked.
        if (!credential.baseUrl().equals(permitted))
            throw new IllegalStateException("The address of the provider changed during the check");
        return sent(row, credential);
    }

    private ModelPermission sent(LlmUsageEvent row, LlmModelResolver.ProviderCredential credential) {
        var now = ledger.databaseClock();
        check(send(now, row.getDispatchedAt(), Objects.requireNonNull(row.getRuntimeExpiresAt())), "stale");
        row.setDispatchedAt(now);
        var protocol = LlmApiProtocol.parse(credential.apiProtocol()).orElseThrow();
        String secret = credential.apiKey();
        var key = secret == null
                ? null
                : new ModelPermission.Key(
                        credential.authMode() == LlmAuthMode.API_KEY ? "api-key" : "authorization", secret);
        return new ModelPermission(
                "send",
                credential.baseUrl().strip().replaceAll("/+$", "") + protocol.upstreamPath(),
                credential.upstreamModelId(),
                key);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode settle(Attempt attempt, JsonNode body, String digest) {
        return record(attempt, body, digest, _ -> {});
    }

    /** @param counted takes the measured tokens once, in this transaction */
    @Transactional(propagation = Propagation.MANDATORY)
    public JsonNode settle(Attempt attempt, JsonNode body, String digest, Consumer<LlmUsageEvent.CallUsage> counted) {
        return record(attempt, body, digest, counted);
    }

    private JsonNode record(Attempt attempt, JsonNode body, String digest, Consumer<LlmUsageEvent.CallUsage> counted) {
        var row = leased(attempt, body.required("lease").asString());
        var state = (ObjectNode) Objects.requireNonNull(row.getRuntimeAttempt()).deepCopy();
        var recorded = json.createObjectNode().put("recorded", true);
        if (digest.equals(state.path("settlement").asString(""))) return recorded;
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
        var charged = dispatched && measured != null ? measured : LlmUsageEvent.CallUsage.NONE;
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

    /** Releases the expired reservations with no dispatch. */
    @OrganizationJob
    @Scheduled(fixedDelay = 30000)
    public void expire() {
        places.visit(workspaceId -> transactions.executeWithoutResult(_ -> expire(workspaceId)));
        transactions.executeWithoutResult(_ -> pools.expireWaiters());
    }

    private void expire(@Nullable Long workspaceId) {
        for (UUID grant : ledger.expiredGrants(workspaceId, ledger.databaseClock())) {
            var row = ledger.lockCall(grant, workspaceId).orElse(null);
            if (row != null && row.getDispatchedAt() == null && row.getCallState() == UsageCallState.OPEN)
                usage.complete(row.getId(), workspaceId, LlmUsageEvent.CallUsage.NONE);
        }
    }

    static boolean send(Instant now, @Nullable Instant dispatched, Instant expires) {
        return dispatched == null && now.isBefore(expires);
    }

    static LlmUsageEvent.CallUsage measure(JsonNode value, int input, int output) {
        check(
                value.isObject()
                        && Set.copyOf(value.propertyNames()).equals(Set.of("input", "output", "cached", "elapsedMs")),
                "invalid");
        for (var n : value) check(n.isIntegralNumber() && n.canConvertToInt() && n.intValue() >= 0, "invalid");
        int prompt = value.path("input").intValue();
        int completion = value.path("output").intValue();
        int cached = value.path("cached").intValue();
        check(cached <= prompt && prompt <= input && completion <= output, "invalid");
        return new LlmUsageEvent.CallUsage(prompt - cached, completion, cached, 0, 0, 0);
    }
}
