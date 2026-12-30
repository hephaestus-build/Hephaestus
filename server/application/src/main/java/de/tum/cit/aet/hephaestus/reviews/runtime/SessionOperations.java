package de.tum.cit.aet.hephaestus.reviews.runtime;

import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.positive;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runtime.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class SessionOperations {
    private final List<SessionCallbacks> callbacks;
    private final RuntimePayments payments;
    private final ReviewRequestTransactions transactions;

    JsonNode invoke(Binding binding, String op, JsonNode body) {
        var owner = body.path("owner");
        String kind = text(owner, "kind");
        if (kind.equals("mentor")) {
            require(binding.audience().equals("PERSONAL") || binding.audience().equals("BOARD"), "denied");
            fields(owner, "kind person");
            require(text(owner, "person").equals(Long.toString(binding.account())), "denied");
            require(binding.owner().equals("mentor:" + binding.account()), "denied");
        } else {
            require(binding.audience().equals("OPERATIONAL"), "denied");
            fields(owner, "kind id");
            require(
                    kind.equals("calibration")
                            && binding.owner().equals("calibration:" + UUID.fromString(text(owner, "id")))
                            && binding.owner().equals("calibration:" + text(owner, "id")),
                    "denied");
        }
        if ("settle".equals(op)) {
            var attempt = attempt(binding, body);
            RuntimeProtocol.settlement(body);
            // The grant still identifies a bill after account removal. Do not reopen the session.
            return transactions.writeOfWorkspace(
                    binding.workspace(), () -> payments.settle(attempt, body, RuntimeProtocol.digest(body)));
        }
        var session = callbacks.stream()
                .filter(s -> s.kind().equals(kind))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unsupported"));
        if (!Set.of("reserve", "dispatch").contains(op)) return session.invoke(binding, op, body);
        var attempt = attempt(binding, body);
        return session.pay(binding, op, route -> {
            require(route.workspaceId() == binding.workspace(), "denied");
            if (op.equals("dispatch")) {
                fields(body, "owner call attempt inputDigest lease");
                return payments.dispatch(attempt, route, text(body, "lease"));
            }
            fields(body, "owner call attempt inputDigest role maxInput maxOutput");
            require(kind.equals(text(body, "role")), "denied");
            return payments.reserve(
                    attempt,
                    route,
                    kind,
                    kind,
                    positive(body, "maxInput"),
                    positive(body, "maxOutput"),
                    null,
                    false,
                    false);
        });
    }

    static RuntimePayments.Attempt attempt(Binding binding, JsonNode body) {
        String call = text(body, "call");
        String input = text(body, "inputDigest");
        require(
                call.matches("[0-9a-f]{64}") && input.matches("[0-9a-f]{64}") && positive(body, "attempt") == 1,
                "invalid");
        var key = new CanonicalDigest()
                .add(binding.owner())
                .add(Long.toString(binding.account()))
                .add(Long.toString(binding.generation()))
                .add(binding.audience())
                .addNullable(Objects.toString(binding.review(), null))
                .addNullable(Objects.toString(binding.result(), null))
                .add(call)
                .hex();
        var id = new UUID(Long.parseUnsignedLong(key, 0, 16, 16), Long.parseUnsignedLong(key, 16, 32, 16));
        return new RuntimePayments.Attempt(binding.workspace(), null, id, call, 1, input);
    }
}
