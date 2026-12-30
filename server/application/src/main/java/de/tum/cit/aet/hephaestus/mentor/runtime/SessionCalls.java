package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.mentor.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** The calls that every kind of session makes. The kind gives its own check, which this holds through each answer. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class SessionCalls {
    /**
     * The session reports an end that it owes. It gets no content back, so a check that no longer passes does not hold
     * the end up.
     */
    private static final Set<String> ENDS = Set.of("read", "spoken", "removed");

    private final TransactionTemplate transactions;
    private final SessionModel models;
    private final SessionRetention retention;
    private final TogetherCalls together;

    /** @param hold locks what the session's access rests on until the transaction ends, or refuses */
    record Caller(
            long workspace,
            String session,
            Supplier<ServingAnswer.Go> hold,
            Function<ServingAnswer.Go, ModelRoute> route) {}

    <T> T held(Caller caller, Function<ServingAnswer.Go, T> work) {
        return Objects.requireNonNull(
                transactions.execute(status -> work.apply(caller.hold().get())));
    }

    JsonNode invoke(Caller caller, String op, JsonNode body) {
        return switch (op) {
            case "model" -> held(caller, go -> models.describe(caller.route().apply(go)));
            // A person who left asks nothing any more, but what they wrote still ends by age.
            case "retention" -> retention.answer(caller.workspace());
            case "together" -> together(caller, body);
            case "opens" ->
                held(caller, go -> {
                    var answer = JsonNodeFactory.instance.objectNode();
                    var open = answer.putArray("open");
                    together.opens(caller.workspace(), caller.session(), body.path("circle"), list(body.path("of")))
                            .forEach(open::add);
                    return answer;
                });
            case "appears" ->
                held(caller, go -> {
                    together.appears(
                            caller.workspace(),
                            caller.session(),
                            list(body.path("subjects")).stream()
                                    .map(JsonNode::asString)
                                    .toList());
                    return JsonNodeFactory.instance.objectNode().put("recorded", true);
                });
            default -> throw new IllegalArgumentException("unsupported");
        };
    }

    private JsonNode together(Caller caller, JsonNode body) {
        String op = text(body, "op");
        String key = text(body, "key");
        return Objects.requireNonNull(transactions.execute(status -> {
            if (!ENDS.contains(op)) {
                var _ = caller.hold().get();
            }
            return together.call(caller.workspace(), caller.session(), op, key, body.path("request"));
        }));
    }

    private static List<JsonNode> list(JsonNode value) {
        if (!value.isArray()) throw new IllegalArgumentException("invalid");
        return value.valueStream().toList();
    }

    static String text(JsonNode body, String field) {
        var value = body.path(field);
        if (!value.isString() || value.asString().isBlank()) throw new IllegalArgumentException("invalid");
        return value.asString();
    }
}
