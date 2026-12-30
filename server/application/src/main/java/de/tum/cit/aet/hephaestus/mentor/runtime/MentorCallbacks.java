package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.mentor.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** What a Mentor asks of Java. The person must be an active member at each call, and the door has checked the address. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class MentorCallbacks implements SessionCallbacks {
    /** The session reports an end that it owes. It gets no content back, so a person who left does not hold it up. */
    private static final Set<String> ENDS = Set.of("read", "spoken", "removed");

    private final MentorAbsorption absorption;
    private final Members members;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final SessionModel models;
    private final SessionProfile profiles;
    private final SessionRetention retention;
    private final PinnedEvidence evidence;
    private final TogetherCalls together;
    private final ObjectProvider<SessionReplies> replies;

    @Override
    public String kind() {
        return "mentor";
    }

    private ServingAnswer.Go hold(Binding b) {
        var decision = members.mayServeHeld(new Members.Work(
                b.workspace(), new Members.People(Set.of(b.account())), ServingUse.PERSONAL_QUESTION, clock.instant()));
        absorption.check(b.workspace(), b.account());
        if (decision instanceof ServingAnswer.Wait) throw new IllegalStateException("Mentor access is busy");
        if (!(decision instanceof ServingAnswer.Go grant)) throw new SecurityException();
        return grant;
    }

    @Override
    @Transactional
    public JsonNode pay(Binding b, String op, Function<ModelRoute, JsonNode> charge) {
        return charge.apply(models.route(b.workspace(), b.account(), hold(b).models()));
    }

    private JsonNode held(Binding b, Function<ServingAnswer.Go, JsonNode> work) {
        return Objects.requireNonNull(transactions.execute(status -> work.apply(hold(b))));
    }

    @Override
    public JsonNode invoke(Binding b, String op, JsonNode body) {
        long workspace = b.workspace();
        long account = b.account();
        String session = MentorOperations.address(workspace, account);
        return switch (op) {
            case "model" -> held(b, go -> models.describe(models.route(workspace, account, go.models())));
            // A person who left asks nothing any more, but what they wrote still ends by age.
            case "retention" -> retention.answer(workspace);
            case "profile" -> profile(b, body);
            case "resolve", "read" -> read(b, op, body);
            case "together" -> together(b, session, body);
            case "opens" ->
                held(b, go -> {
                    var answer = JsonNodeFactory.instance.objectNode();
                    var open = answer.putArray("open");
                    together.opens(workspace, session, body.path("circle"), list(body.path("of")))
                            .forEach(open::add);
                    return answer;
                });
            case "appears" ->
                held(b, go -> {
                    together.appears(
                            workspace,
                            session,
                            list(body.path("subjects")).stream()
                                    .map(JsonNode::asString)
                                    .toList());
                    return JsonNodeFactory.instance.objectNode().put("recorded", true);
                });
            case "reply" -> held(b, go -> reply(b, body));
            default -> throw new IllegalArgumentException("unsupported");
        };
    }

    private JsonNode together(Binding b, String session, JsonNode body) {
        String op = text(body, "op");
        String key = text(body, "key");
        return Objects.requireNonNull(transactions.execute(status -> {
            if (!ENDS.contains(op)) hold(b);
            return together.call(b.workspace(), session, op, key, body.path("request"));
        }));
    }

    private JsonNode profile(Binding b, JsonNode body) {
        if (!body.has("change")) return held(b, go -> profiles.read(b.account()));
        return Objects.requireNonNull(transactions.execute(status -> {
            // The write fence of the person comes before the member's rows. A refusal below takes the change back.
            var saved = profiles.change(b.account(), text(body, "key"), body.path("change"));
            hold(b);
            return saved;
        }));
    }

    private JsonNode read(Binding b, String op, JsonNode body) {
        var source = new PinnedSources.Access(
                b.workspace(), b.account(), kind(), Long.toString(b.account()), b.generation(), b.audience());
        Supplier<JsonNode> work = op.equals("read")
                ? () -> evidence.read(source, body)
                : () -> evidence.resolve(source, UUID.randomUUID().toString(), body);
        // The source can answer slowly, so no transaction stays open meanwhile.
        transactions.executeWithoutResult(status -> hold(b));
        var value = work.get();
        transactions.executeWithoutResult(status -> hold(b));
        return value;
    }

    private JsonNode reply(Binding b, JsonNode body) {
        var tool = replies.getIfAvailable();
        if (tool == null)
            return JsonNodeFactory.instance
                    .objectNode()
                    .put("state", "refused")
                    .put("reason", "This tool is not connected");
        var to = body.path("to");
        return tool.reply(
                b.workspace(),
                b.account(),
                new SessionReplies.Reply(
                        text(body, "key"),
                        text(to, "connection"),
                        text(to, "channel"),
                        text(body, "answers"),
                        body.has("replyTo") ? text(body, "replyTo") : null,
                        text(body, "text")));
    }

    private static List<JsonNode> list(JsonNode value) {
        if (!value.isArray()) throw new IllegalArgumentException("invalid");
        return value.valueStream().toList();
    }

    private static String text(JsonNode body, String field) {
        var value = body.path(field);
        if (!value.isString() || value.asString().isBlank()) throw new IllegalArgumentException("invalid");
        return value.asString();
    }
}
