package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.ModelPermission;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.runs.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.workflows.RuntimePackages;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@Slf4j
class ReviewOperations {
    private static final int MAX_PARTS = 64;
    /** The steps of the earlier run that one run may read. */
    private static final int MAX_CONTINUED = 1024;
    /** The runtime reads at most 4 MiB. JSON escapes one character into at most six bytes. */
    private static final int PART = 524_288;

    private final RunAuthority authority;
    private final ReviewRequestTransactions transactions;
    private final RuntimePackages packages;
    private final PinnedEvidence evidence;
    private final StepDetails details;
    private final RunOutcomes outcomes;
    private final RunResults results;
    private final RuntimePayments payments;
    private final ReviewMemberAiPolicy policy;
    private final ReviewMethodVerifier methods;
    private final RunHistory history;
    private final AccountIdentityQuery accounts;
    private final RunSections sections;
    private final WorkflowMoments moments;

    /** The answer can carry the key of a provider, so it stays apart from the answers of {@link #invoke}. */
    ModelPermission dispatch(RuntimeBinding binding, JsonNode body) {
        fields(body, ATTEMPT + "lease");
        var address = payments.permittedAddress(attempt(binding, null, body));
        return held(binding, locked -> {
            var attempt = attempt(binding, locked.review().getId(), body);
            locked.active();
            return payments.dispatch(attempt, route(locked), text(body, "lease"), address);
        });
    }

    JsonNode invoke(RuntimeBinding binding, String op, JsonNode body) {
        return switch (op) {
            case "start" ->
                held(binding, locked -> {
                    fields(body, "owner digest");
                    var review = locked.review();
                    return locked.run()
                            .admit(
                                    text(body, "digest"),
                                    review.isCancelRequested()
                                            || review.getStatus().isTerminal()
                                            || locked.withheldWhole());
                });
            case "watch", "reach" ->
                held(binding, locked -> {
                    locked.active();
                    return moments.invoke(binding, locked.review(), locked.run(), op, body);
                });
            case "reserve" -> held(binding, locked -> reserve(locked, body));
            case "imageTokens" ->
                held(binding, locked -> {
                    fields(body, "owner");
                    locked.active();
                    return payments.imageTokens(route(locked));
                });
            case "settle" -> authority.settle(binding, id -> settle(attempt(binding, id, body), body));
            case "record" -> held(binding, locked -> outcomes.record(locked, body));
            case "context" ->
                switch (text(body, "op")) {
                    case "step" -> original(binding, body);
                    case "earlier" -> earlier(binding, body);
                    default -> held(binding, locked -> context(locked, body));
                };
            case "detail" -> keep(binding, body);
            case "find", "open", "search", "follow", "history" -> {
                fields(body, "owner pin cause input");
                require(body.path("input").isObject(), "invalid");
                var id = held(binding, locked -> check(locked, body, false));
                var read = proven(
                        binding,
                        () -> evidence.read(
                                id.access(),
                                id.review(),
                                binding.run(),
                                op,
                                body.required("pin"),
                                body.required("input")));
                yield held(binding, locked -> {
                    check(locked, body, false);
                    return read;
                });
            }
            case "close" -> {
                RuntimeProtocol.closure(body);
                var id = held(binding, locked -> check(locked, body, true));
                boolean nothingRead = body.path("coverage")
                                .valueStream()
                                .allMatch(c -> c.path("receipts").isEmpty()
                                        && c.path("observations").isEmpty()
                                        && c.path("read").isEmpty()
                                        && c.path("presented").isEmpty())
                        && ("unchecked".equals(text(body, "kind")) || "partial".equals(text(body, "kind")));
                var cited = nothingRead
                        ? Map.<String, PinnedSources.Entry>of()
                        : proven(binding, () -> evidence.verified(id.access(), id.review(), binding.run(), body))
                                .map(PinnedEvidence.Verified::cited)
                                .orElseThrow(() -> new IllegalArgumentException("invalid"));
                yield held(binding, locked -> {
                    check(locked, body, true);
                    return outcomes.close(locked, body, new RunJudgment(cited, accounts, sections));
                });
            }
            case "result" -> {
                RuntimeProtocol.result(body);
                var open = held(binding, locked -> {
                    var id = result(locked, body);
                    return locked.run().said(RuntimeProtocol.digest(body)) ? Optional.<Read>empty() : Optional.of(id);
                });
                // The runtime sends a stored result again when the reply was lost. Its evidence can be gone by then.
                if (open.isEmpty()) yield RunResults.recorded();
                var id = open.get();
                var proof = proven(
                                binding, () -> evidence.verifiedResult(id.access(), id.review(), binding.run(), body))
                        .orElseThrow(() -> new IllegalArgumentException("invalid"));
                yield held(binding, locked -> {
                    result(locked, body);
                    return results.admit(locked, body, proof);
                });
            }
            default -> throw new IllegalArgumentException("unsupported");
        };
    }

    private static Read result(RunAuthority.Locked locked, JsonNode body) {
        var review = locked.review();
        require(body.path("pin").equals(review.getRuntimePin()), "stale");
        require(text(body, "review").equals(review.getId().toString()), "denied");
        if (!locked.run().said(RuntimeProtocol.digest(body))) locked.active();
        return new Read(review.getId(), locked.access());
    }

    /** The proof of access can go and come back around a read. Only a refusal that stands ends the run. */
    private <T> T proven(RuntimeBinding binding, Supplier<T> read) {
        try {
            return read.get();
        } catch (SecurityException refused) {
            held(binding, locked -> true);
            return read.get();
        }
    }

    private <T> T held(RuntimeBinding binding, Function<RunAuthority.Locked, T> action) {
        var answer = authority.held(binding.workspace(), binding.run(), locked -> {
            require(binding.equals(locked.binding()), "denied");
            var pin = locked.review().getRuntimePin();
            if (pin == null) throw new IllegalArgumentException("denied");
            var review = locked.review();
            if (evidence.permits(locked.access(), review.getId(), binding.run(), pin))
                return Optional.of(action.apply(locked));
            // The last question closes the gap in which the proof comes back between the first two.
            require(
                    !evidence.confirmsReaders(
                                    locked.access(),
                                    review.getItemId(),
                                    Objects.requireNonNull(review.getItemVersion()))
                            && !evidence.permits(locked.access(), review.getId(), binding.run(), pin),
                    "later");
            return Optional.<T>empty();
        });
        if (answer.isPresent()) return answer.orElseThrow();
        // Each later call of the run is refused too, also the one that tells why it ended. So the reason is stored
        // here.
        log.atWarn()
                .addKeyValue("event.name", "runtime.access.ended")
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, binding.workspace())
                .addKeyValue("runtime.run", binding.run())
                .addKeyValue("runtime.reason", "WITHHELD")
                .log("A run ended because its access to the evidence ended");
        transactions.writeOfWorkspace(binding.workspace(), () -> {
            outcomes.fail(binding.workspace(), binding.run(), "WITHHELD");
            return true;
        });
        throw new IllegalArgumentException("denied");
    }

    private static final String ATTEMPT = "owner call attempt inputDigest ";

    private static RuntimePayments.Attempt attempt(RuntimeBinding binding, @Nullable UUID review, JsonNode body) {
        var attempt = new RuntimePayments.Attempt(
                binding.workspace(),
                review,
                binding.run(),
                text(body, "call"),
                RuntimeProtocol.positive(body, "attempt"),
                text(body, "inputDigest"));
        require(attempt.call().length() <= 512 && attempt.inputDigest().matches("[0-9a-f]{64}"), "invalid");
        return attempt;
    }

    private JsonNode settle(RuntimePayments.Attempt attempt, JsonNode body) {
        RuntimeProtocol.settlement(body);
        return payments.settle(attempt, body, RuntimeProtocol.digest(body));
    }

    private JsonNode reserve(RunAuthority.Locked locked, JsonNode body) {
        var review = locked.review();
        long workspace = review.getWorkspaceId();
        var attempt = attempt(locked.binding(), review.getId(), body);
        locked.active();
        var route = route(locked);
        fields(body, ATTEMPT + "role maxInput images version");
        var role = text(body, "role");
        String version =
                body.has("version") ? text(body, "version") : text(locked.run().getVersion(), "id");
        var published = packages.published(workspace, Long.parseLong(version))
                .orElseThrow(() -> new IllegalArgumentException("denied"));
        require(locked.run().permits(published.version()), "denied");
        var roles = published.content().path("graph").path("roles");
        require(
                published.content().path("roles").valueStream().anyMatch(n -> role.equals(n.asString()))
                        && roles.has(role),
                "unbound");
        boolean deciding = "decision".equals(roles.path(role).path("kind").asString(""));
        boolean needsDecision = roles.valueStream()
                .anyMatch(r -> "decision".equals(r.path("kind").asString("")));
        return payments.reserve(
                attempt,
                route,
                new RuntimePayments.Question(
                        version,
                        role,
                        RuntimeProtocol.positive(body, "maxInput"),
                        RuntimeProtocol.images(body),
                        deciding,
                        needsDecision,
                        null));
    }

    private ModelRoute route(RunAuthority.Locked locked) {
        var review = locked.review();
        var route = policy.route(review.getWorkspaceId(), review.getId(), locked.people(), locked.item())
                .orElseThrow(() -> new IllegalArgumentException("unbound"));
        require(locked.models().contains(route.tier()), "denied");
        methods.requireReviewModel(locked.methods(), route);
        return route;
    }

    private record Read(UUID review, PinnedSources.Access access) {}

    private record Pinned(
            UUID review, PinnedSources.Access access, JsonNode pin, List<StepDetails.KeptDetail> continued) {}

    private record Source(long account, UUID run, String digest) {}

    private Read check(RunAuthority.Locked locked, JsonNode body, boolean close) {
        var review = locked.review();
        require(body.path("pin").equals(review.getRuntimePin()), "stale");
        if (close) {
            require(
                    text(body, "review").equals(review.getId().toString())
                            && body.path("version").equals(locked.run().getVersion()),
                    "denied");
            var target = locked.target(text(body, "target"));
            if (!target.replay(RuntimeProtocol.digest(body))) locked.active();
        } else {
            locked.active();
            require(RuntimeStartBody.cause(review).equals(body.path("cause")), "denied");
        }
        return new Read(review.getId(), locked.access());
    }

    private JsonNode keep(RuntimeBinding binding, JsonNode body) {
        fields(body, "owner id digest part parts text continued");
        var text = body.path("text");
        var part = new StepDetails.DetailPart(
                hash(body, "id"),
                hash(body, "digest"),
                RuntimeProtocol.positive(body, "part"),
                RuntimeProtocol.positive(body, "parts"),
                text.asString(""));
        require(text.isString() && !part.text().isEmpty() && part.part() <= part.parts(), "invalid");
        require(part.parts() <= MAX_PARTS, "invalid");
        var steps = body.path("continued");
        require(!body.has("continued") || (steps.isArray() && steps.size() <= MAX_CONTINUED), "invalid");
        var ids = steps.valueStream().map(id -> hash(id.asString(""))).toList();
        var source = held(binding, locked -> {
            locked.active();
            var review = locked.review();
            var earlier = locked.run().getEarlierRunId();
            require(ids.isEmpty() || earlier != null, "denied");
            return new Pinned(
                    review.getId(),
                    locked.access(),
                    Objects.requireNonNull(review.getRuntimePin()),
                    earlier == null
                            ? List.of()
                            : ids.stream()
                                    .map(id -> new StepDetails.KeptDetail(earlier, id))
                                    .toList());
        });
        details.keepDetail(source.access(), source.review(), binding.run(), source.pin(), part, source.continued());
        return object().put("id", part.id()).put("digest", part.digest());
    }

    private static String hash(JsonNode body, String name) {
        return hash(text(body, name));
    }

    private static String hash(String value) {
        require(value.matches("[0-9a-f]{64}"), "invalid");
        return value;
    }

    private static int from(JsonNode body) {
        if (!body.has("cursor")) return 0;
        var cursor = text(body, "cursor");
        require(cursor.matches("[1-9][0-9]{0,8}"), "invalid");
        return Integer.parseInt(cursor);
    }

    private static JsonNode page(String text, int from) {
        require(from < text.length(), "invalid");
        int to = Math.min(from + PART, text.length());
        if (to < text.length() && Character.isHighSurrogate(text.charAt(to - 1))) to--;
        var value = object().put("text", text.substring(from, to));
        if (to < text.length()) value.put("cursor", Integer.toString(to));
        return object().put("state", "available").set("value", value);
    }

    /**
     * A step of the run that this run continues. A text that ended, or that the earlier run could no longer read now, is
     * no failure: the step starts from zero.
     */
    private JsonNode earlier(RuntimeBinding binding, JsonNode body) {
        fields(body, "owner op id cursor");
        String id = hash(body, "id");
        int from = from(body);
        var step = earlier(binding, id).orElse(null);
        if (step == null) return object().put("state", "unavailable");
        StepDetails.Detail detail;
        try {
            detail = details.detail(
                    step.access(),
                    step.review(),
                    step.run(),
                    step.pin(),
                    id,
                    step.digest(),
                    step.access().accountId());
        } catch (IllegalStateException | SecurityException unreadable) {
            return object().put("state", "unavailable");
        }
        var text = detail.text();
        if (text == null) return object().put("state", detail.state());
        // The source can close while the bucket answers.
        if (!Optional.of(step).equals(earlier(binding, id))) return object().put("state", "unavailable");
        return page(text, from);
    }

    private Optional<RunHistory.KeptStep> earlier(RuntimeBinding binding, String id) {
        return held(binding, locked -> {
            locked.active();
            var earlier = locked.run().getEarlierRunId();
            require(earlier != null, "denied");
            return history.finishedStep(
                    binding.workspace(),
                    Objects.requireNonNull(earlier),
                    locked.review().getAudience(),
                    id);
        });
    }

    /** A trial reads only the step that its request names, with the current access of the person who asked for it. */
    private JsonNode original(RuntimeBinding binding, JsonNode body) {
        fields(body, "owner op id cursor");
        String id = hash(body, "id");
        int from = from(body);
        var source = source(binding, id);
        var step = history.stepForRun(
                new RunHistory.Reader(binding.workspace(), source.account(), null, false, () -> true),
                source.run(),
                id);
        var text = step.value();
        if (text == null) return object().put("state", step.state());
        require(CanonicalDigest.sha256Hex(text).equals(source.digest()), "invalid");
        require(source.equals(source(binding, id)), "denied");
        return page(text, from);
    }

    private Source source(RuntimeBinding binding, String id) {
        return held(binding, locked -> {
            locked.active();
            var review = locked.review();
            var trial = review.getChecks().path("experiment");
            var account = review.getRequestedById();
            require(
                    review.getKind() == ReviewKind.TRIAL
                            && account != null
                            && trial.hasNonNull("sourceRun")
                            && id.equals(trial.at("/originalOutput/id").asString("")),
                    "denied");
            return new Source(
                    Objects.requireNonNull(account),
                    UUID.fromString(text(trial, "sourceRun")),
                    text(trial.path("originalOutput"), "digest"));
        });
    }

    private JsonNode context(RunAuthority.Locked locked, JsonNode body) {
        fields(body, "owner op id");
        require(text(body, "op").equals("workflow"), "unsupported");
        locked.active();
        var version = packages.published(locked.review().getWorkspaceId(), Long.parseLong(text(body, "id")))
                .orElseThrow(() -> new IllegalArgumentException("denied"));
        var ref = version.version();
        require(locked.run().permits(ref), "denied");
        ref.remove("workflow");
        for (var key : new String[] {"source", "nodes", "roles"})
            ref.set(key, version.content().required(key));
        return object().put("state", "available").set("value", ref);
    }
}
