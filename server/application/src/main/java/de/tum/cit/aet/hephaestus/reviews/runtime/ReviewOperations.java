package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.object;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMethodVerifier;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
    private final RunAuthority authority;
    private final RuntimePackages packages;
    private final PinnedEvidence evidence;
    private final RunOutcomes outcomes;
    private final RuntimePayments payments;
    private final ReviewMemberAiPolicy policy;
    private final ReviewMethodVerifier methods;
    private final ReviewRunRepository runs;

    JsonNode invoke(RuntimeBinding binding, String op, JsonNode body) {
        return switch (op) {
            case "reserve", "dispatch" -> held(binding, locked -> pay(locked, op, body));
            case "settle" -> authority.settle(binding, id -> settle(attempt(binding, id, body), body));
            case "record" -> held(binding, locked -> outcomes.record(locked, body));
            case "context" -> held(binding, locked -> context(locked, body));
            case "read" -> {
                fields(body, "owner pin query audience");
                require(text(body, "audience").equals(binding.audience()), "wrongAudience");
                var id = held(binding, locked -> check(locked, body, false));
                var read = evidence.read(binding.access("run", binding.run()), id, binding.run(), body);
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
                        : new RunJudgment(
                                evidence.verified(binding.access("run", binding.run()), id, binding.run(), body)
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
                            && evidence.permits(
                                    binding.access("run", binding.run()),
                                    locked.review().getId(),
                                    binding.run(),
                                    pin),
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
        text(body, "lease");
        if (text(body, "end").equals("usable")) {
            fields(body, ATTEMPT + "lease end usage response");
            var ref = body.path("response");
            fields(ref, "id digest");
            text(ref, "id");
            text(ref, "digest");
        } else {
            fields(body, ATTEMPT + "lease end usage reason");
            require(Set.of("uncertain", "refused", "failed").contains(text(body, "end")), "invalid");
            text(body, "reason");
        }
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
        fields(body, ATTEMPT + "role maxInput maxOutput version");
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
                RuntimeProtocol.positive(body, "maxOutput"),
                review.getBudgetUsd(),
                deciding,
                needsDecision);
    }

    private UUID check(RunAuthority.Locked locked, JsonNode body, boolean close) {
        var review = locked.review();
        require(body.path("pin").equals(review.getRuntimePin()), "stale");
        if (close) {
            require(
                    text(body, "review").equals(review.getId().toString())
                            && body.path("version").equals(locked.run().getVersion()),
                    "denied");
            if (!locked.target(text(body, "target")).replay(RuntimeProtocol.digest(body))) locked.active();
        } else locked.active();
        return review.getId();
    }

    private JsonNode context(RunAuthority.Locked locked, JsonNode body) {
        fields(body, "owner op id");
        if (text(body, "op").equals("step")) {
            var step = runs.step(locked.review().getWorkspaceId(), locked.run().getRunId(), text(body, "id"));
            if (step.isEmpty()) return object().put("state", "unavailable");
            return object().put("state", "available")
                    .set("value", step.orElseThrow().getEvent().at("/progress/detail"));
        }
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
