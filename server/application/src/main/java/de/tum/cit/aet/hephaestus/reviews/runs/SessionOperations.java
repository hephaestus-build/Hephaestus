package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.fields;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.positive;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.require;
import static de.tum.cit.aet.hephaestus.reviews.runs.RuntimeProtocol.text;

import de.tum.cit.aet.hephaestus.ai.budgets.runtime.ModelPermission;
import de.tum.cit.aet.hephaestus.ai.budgets.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionWaits;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class SessionOperations {
    private final List<SessionCallbacks> callbacks;
    private final RuntimePayments payments;
    private final ReviewRequestTransactions transactions;
    private final SessionWaits waits;

    JsonNode invoke(Binding binding, String op, JsonNode body) {
        String kind = kind(binding, body.path("owner"));
        if ("settle".equals(op)) {
            var bill = body.deepCopy();
            // The cause is stored with the grant.
            if (bill instanceof ObjectNode fields) fields.remove("cause");
            RuntimeProtocol.settlement(bill);
            var attempt = attempt(binding, bill);
            // The grant still identifies a bill after account removal. Do not reopen the session.
            return transactions.writeOfWorkspace(
                    binding.workspace(), () -> payments.settle(attempt, bill, RuntimeProtocol.digest(bill)));
        }
        var session = session(kind);
        return orWait(
                binding,
                op,
                body,
                () -> op.equals("reserve") ? reserve(binding, body, session, kind) : session.invoke(binding, op, body));
    }

    /** The answer can carry the key of a provider, so it stays apart from the answers of {@link #invoke}. */
    ModelPermission dispatch(Binding binding, JsonNode body) {
        var session = session(kind(binding, body.path("owner")));
        return orWait(binding, "dispatch", body, () -> {
            var attempt = attempt(binding, body);
            var address = payments.permittedAddress(attempt);
            return session.pay(binding, "dispatch", route -> {
                require(route.workspaceId() == binding.workspace(), "denied");
                fields(body, "owner call attempt inputDigest lease cause");
                return payments.dispatch(attempt, route, text(body, "lease"), address);
            });
        });
    }

    private SessionCallbacks session(String kind) {
        return callbacks.stream()
                .filter(s -> s.kind().equals(kind))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unsupported"));
    }

    private <T> T orWait(Binding binding, String op, JsonNode body, Supplier<T> call) {
        try {
            return call.get();
        } catch (IllegalArgumentException refusal) {
            var owner = body.path("owner");
            boolean model = Set.of("model", "reserve", "dispatch").contains(op)
                    && Set.of("unbound", "budget").contains(String.valueOf(refusal.getMessage()));
            if (!owner.has("address") || (!model && !"workspacePaused".equals(refusal.getMessage()))) {
                throw refusal;
            }
            var address = text(owner, "address");
            var id = UUID.randomUUID();
            waits.register(binding.workspace(), address, id, "budget".equals(refusal.getMessage()));
            // Settings can change between the refusal and the registration. Check the same request under
            // the same call ID once after registration. No model request left the server on a refusal.
            var result = call.get();
            waits.clear(binding.workspace(), address, id);
            return result;
        }
    }

    private JsonNode reserve(Binding binding, JsonNode body, SessionCallbacks session, String kind) {
        var attempt = attempt(binding, body);
        return session.pay(binding, "reserve", route -> {
            require(route.workspaceId() == binding.workspace(), "denied");
            fields(body, "owner call attempt inputDigest role maxInput images cause");
            require(kind.equals(text(body, "role")), "denied");
            return payments.reserve(
                    attempt,
                    route,
                    new RuntimePayments.Question(
                            kind,
                            kind,
                            positive(body, "maxInput"),
                            RuntimeProtocol.images(body),
                            false,
                            false,
                            cause(body)));
        });
    }

    /** The kind of the session. The address in the body, the header and the principal must name one session. */
    private static String kind(Binding binding, JsonNode owner) {
        if (text(owner, "kind").equals("case")) {
            fields(owner, "kind id");
            require(
                    binding.audience().equals("OPERATIONAL")
                            && binding.account() > 0
                            && binding.owner().equals("calibration:" + UUID.fromString(text(owner, "id")))
                            && binding.owner().equals("calibration:" + text(owner, "id")),
                    "denied");
            return "calibration";
        }
        fields(owner, "kind address");
        var address = text(owner, "address");
        require(
                text(owner, "kind").equals("session")
                        && binding.generation() == 1
                        && binding.owner().equals("session:" + address),
                "denied");
        if (binding.account() > 0) {
            require(
                    binding.audience().equals("PERSONAL")
                            && address.equals("personal:" + binding.workspace() + "/" + binding.account()),
                    "denied");
            return "personal";
        }
        // A place that several items share names its workspace.
        require(
                binding.audience().equals("OPERATIONAL")
                        && (address.matches("shared:[1-9][0-9]{0,18}")
                                || address.startsWith("shared:" + binding.workspace() + "/")),
                "denied");
        return "shared";
    }

    /** What started the turn of this call. A person's id stays out of the row: the root names the act. */
    static @Nullable JsonNode cause(JsonNode body) {
        if (!body.has("cause")) return null;
        var cause = body.path("cause");
        fields(cause, "source id at root");
        String source = text(cause, "source");
        // Without a root, the cause is the first of its chain. A person's id is no root.
        require(!source.equals("person") || cause.has("root"), "invalid");
        return RuntimeProtocol.object()
                .put("source", source)
                .put("root", text(cause, cause.has("root") ? "root" : "id"));
    }

    static RuntimePayments.Attempt attempt(Binding binding, JsonNode body) {
        String call = text(body, "call");
        String input = text(body, "inputDigest");
        require(call.matches("[0-9a-f]{64}") && input.matches("[0-9a-f]{64}"), "invalid");
        var key = new CanonicalDigest()
                .add(binding.owner())
                .add(Long.toString(binding.account()))
                .add(Long.toString(binding.generation()))
                .add(binding.audience())
                .add(call)
                .hex();
        var id = new UUID(Long.parseUnsignedLong(key, 0, 16, 16), Long.parseUnsignedLong(key, 16, 32, 16));
        return new RuntimePayments.Attempt(
                binding.workspace(),
                null,
                id,
                call,
                positive(body, "attempt"),
                input,
                binding.account() > 0 ? binding.account() : null);
    }
}
