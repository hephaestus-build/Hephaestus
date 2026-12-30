package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class ReviewOperations {
    private static final int MAX_PARTS = 64;
    /** The runtime reads at most 4 MiB. JSON escapes one character into at most six bytes. */
    private static final int PART = 524_288;

    private final RunAuthority authority;
    private final RuntimePackages packages;
    private final PinnedEvidence evidence;
    private final RunOutcomes outcomes;
    private final RuntimePayments payments;
    private final ReviewMemberAiPolicy policy;
    private final ReviewMethodVerifier methods;
    private final RunHistory history;

    JsonNode invoke(RuntimeBinding binding, String op, JsonNode body) {
        return switch (op) {
            case "reserve", "dispatch" -> held(binding, locked -> pay(locked, op, body));
            case "settle" -> authority.settle(binding, id -> settle(attempt(binding, id, body), body));
            case "record" -> held(binding, locked -> outcomes.record(locked, body));
            case "context" ->
                text(body, "op").equals("step")
                        ? original(binding, body)
                        : held(binding, locked -> context(locked, body));
            case "detail" -> keep(binding, body);
            case "read" -> {
                fields(body, "owner pin query audience");
                require(text(body, "audience").equals(binding.audience()), "wrongAudience");
                var id = held(binding, locked -> check(locked, body, false));
                var read = evidence.read(id.access(), id.review(), binding.run(), body);
                yield held(binding, locked -> {
                    check(locked, body, false);
                    return read;
                });
            }
            case "close" -> {
                RuntimeProtocol.closure(body);
                var id = held(binding, locked -> check(locked, body, true));
                var proof = body.path("coverage")
                                        .valueStream()
                                        .allMatch(c -> c.path("receipts").isEmpty()
                                                && c.path("observations").isEmpty()
                                                && c.path("read").isEmpty()
                                                && c.path("presented").isEmpty())
                                && ("unchecked".equals(text(body, "kind")) || "partial".equals(text(body, "kind")))
                        ? new RunJudgment(Map.of())
                        : new RunJudgment(evidence.verified(id.access(), id.review(), binding.run(), body)
                                .orElseThrow(() -> new IllegalArgumentException("invalid")));
                yield held(binding, locked -> {
                    check(locked, body, true);
                    return outcomes.close(locked, body, proof);
                });
            }
            default -> throw new IllegalArgumentException("unsupported");
        };
    }

    private <T> T held(RuntimeBinding binding, Function<RunAuthority.Locked, T> action) {
        return authority.held(binding.workspace(), binding.run(), locked -> {
            require(binding.equals(locked.binding()), "denied");
            var pin = locked.review().getRuntimePin();
            require(
                    pin != null
                            && evidence.permits(locked.access(), locked.review().getId(), binding.run(), pin),
                    "denied");
            return action.apply(locked);
        });
    }

    private static final String ATTEMPT = "owner call attempt inputDigest ";

    private static RuntimePayments.Attempt attempt(RuntimeBinding binding, UUID review, JsonNode body) {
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

    private JsonNode pay(RunAuthority.Locked locked, String op, JsonNode body) {
        var review = locked.review();
        long workspace = review.getWorkspaceId();
        var attempt = attempt(locked.binding(), review.getId(), body);
        locked.active();
        var assigned = List.copyOf(locked.assignments().values());
        var route = policy.route(
                        workspace,
                        review.getId(),
                        assigned.stream().map(ReviewAssignmentSnapshot::id).toList())
                .orElseThrow(() -> new IllegalArgumentException("unbound"));
        require(locked.models().contains(route.tier()), "denied");
        methods.requireReviewModel(assigned, route);
        if (op.equals("dispatch")) {
            fields(body, ATTEMPT + "lease");
            return payments.dispatch(attempt, route, text(body, "lease"));
        }
        fields(body, ATTEMPT + "role maxInput version");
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
                version,
                role,
                RuntimeProtocol.positive(body, "maxInput"),
                deciding,
                needsDecision,
                null);
    }

    private record Read(UUID review, PinnedSources.Access access) {}

    private record Pinned(UUID review, PinnedSources.Access access, JsonNode pin) {}

    private record Source(long account, UUID run, String digest) {}

    private Read check(RunAuthority.Locked locked, JsonNode body, boolean close) {
        var review = locked.review();
        require(body.path("pin").equals(review.getRuntimePin()), "stale");
        if (close) {
            require(
                    text(body, "review").equals(review.getId().toString())
                            && body.path("version").equals(locked.run().getVersion()),
                    "denied");
            if (!locked.target(text(body, "target")).replay(RuntimeProtocol.digest(body))) locked.active();
        } else locked.active();
        return new Read(review.getId(), locked.access());
    }

    private JsonNode keep(RuntimeBinding binding, JsonNode body) {
        fields(body, "owner id digest part parts text");
        var text = body.path("text");
        var part = new PinnedEvidence.DetailPart(
                hash(body, "id"),
                hash(body, "digest"),
                RuntimeProtocol.positive(body, "part"),
                RuntimeProtocol.positive(body, "parts"),
                text.asString(""));
        require(text.isString() && !part.text().isEmpty() && part.part() <= part.parts(), "invalid");
        require(part.parts() <= MAX_PARTS, "invalid");
        var source = held(binding, locked -> {
            locked.active();
            var review = locked.review();
            return new Pinned(review.getId(), locked.access(), Objects.requireNonNull(review.getRuntimePin()));
        });
        evidence.keepDetail(source.access(), source.review(), binding.run(), source.pin(), part);
        return object().put("id", part.id()).put("digest", part.digest());
    }

    private static String hash(JsonNode body, String name) {
        var value = text(body, name);
        require(value.matches("[0-9a-f]{64}"), "invalid");
        return value;
    }

    /** A trial reads only the step that its request names, with the current access of the person who asked for it. */
    private JsonNode original(RuntimeBinding binding, JsonNode body) {
        fields(body, "owner op id cursor");
        String id = hash(body, "id");
        int from = 0;
        if (body.has("cursor")) {
            var cursor = text(body, "cursor");
            require(cursor.matches("[1-9][0-9]{0,8}"), "invalid");
            from = Integer.parseInt(cursor);
        }
        var source = source(binding, id);
        var step = history.step(
                new RunHistory.Reader(binding.workspace(), source.account(), null, () -> true), source.run(), id);
        var text = step.value();
        if (text == null) return object().put("state", step.state());
        require(CanonicalDigest.sha256Hex(text).equals(source.digest()) && from < text.length(), "invalid");
        require(source.equals(source(binding, id)), "denied");
        int to = Math.min(from + PART, text.length());
        if (to < text.length() && Character.isHighSurrogate(text.charAt(to - 1))) to--;
        var value = object().put("text", text.substring(from, to));
        if (to < text.length()) value.put("cursor", Integer.toString(to));
        return object().put("state", "available").set("value", value);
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
