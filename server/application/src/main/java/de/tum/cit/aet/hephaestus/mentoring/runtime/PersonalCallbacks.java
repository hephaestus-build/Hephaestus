package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.ai.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.ai.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import java.time.Clock;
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

/** What a personal session asks of Java. The person must be an active member at each call, and the door has checked the address. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class PersonalCallbacks implements SessionCallbacks {
    private final PersonalSessionAbsorption absorption;
    private final Members members;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final SessionModel models;
    private final SessionCalls calls;
    private final SessionProfile profiles;
    private final PinnedEvidence evidence;
    private final PersonalSubjects subjects;
    private final PersonalChecks checks;
    private final ObjectProvider<SessionReplies> replies;

    @Override
    public String kind() {
        return "personal";
    }

    private ServingAnswer.Go hold(Binding b) {
        var decision = members.mayServeHeld(new Members.Work(
                b.workspace(), new Members.People(Set.of(b.account())), ServingUse.PERSONAL_QUESTION, clock.instant()));
        absorption.check(b.workspace(), b.account());
        return SessionCalls.go(decision);
    }

    private ModelRoute route(Binding b, ServingAnswer.Go go) {
        return models.route(b.workspace(), RunModelUse.CONVERSATION, b.account(), go.models());
    }

    @Override
    @Transactional
    public JsonNode pay(Binding b, String op, Function<ModelRoute, JsonNode> charge) {
        return charge.apply(route(b, hold(b)));
    }

    @Override
    public JsonNode invoke(Binding b, String op, JsonNode body) {
        var caller = new SessionCalls.Caller(
                b.workspace(),
                PersonalSessionOperations.address(b.workspace(), b.account()),
                () -> hold(b),
                go -> models.find(b.workspace(), RunModelUse.CONVERSATION, b.account(), go.models()));
        return switch (op) {
            case "profile" -> profile(b, caller, body);
            case "resolve", "read" -> read(b, op, body);
            case "checks" -> held(b, () -> checks.read(b.workspace(), b.account(), body.path("request")));
            case "about" -> held(b, () -> subjects.now(b.workspace(), b.account(), body.path("subject")));
            case "reply" -> calls.held(caller, go -> reply(b, body));
            case "together" -> together(b, caller, body);
            default -> calls.invoke(caller, op, body);
        };
    }

    /** A message that is gone from the session also goes from the tool that has it. */
    private JsonNode together(Binding b, SessionCalls.Caller caller, JsonNode body) {
        if (!SessionCalls.text(body, "op").equals("removed")) return calls.invoke(caller, "together", body);
        return Objects.requireNonNull(transactions.execute(status -> {
            // The call checks the session and holds the person before the outbox is read.
            var answer = calls.invoke(caller, "together", body);
            var request = body.path("request");
            if (request.path("tool").asBoolean(false)) {
                String message = SessionCalls.text(request, "message");
                replies.ifAvailable(tool -> tool.removed(b.workspace(), b.account(), message));
            }
            return answer;
        }));
    }

    private JsonNode profile(Binding b, SessionCalls.Caller caller, JsonNode body) {
        if (!body.has("change")) return calls.held(caller, go -> profiles.read(b.account()));
        return Objects.requireNonNull(transactions.execute(status -> {
            // The write fence of the person comes before the member's rows. A refusal below takes the change back.
            var saved = profiles.change(b.account(), SessionCalls.text(body, "key"), body.path("change"));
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
        return held(b, work);
    }

    /** The source can answer slowly, so no transaction stays open meanwhile. */
    private JsonNode held(Binding b, Supplier<JsonNode> work) {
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
                        SessionCalls.text(body, "message"),
                        SessionCalls.text(body, "key"),
                        SessionCalls.text(to, "connection"),
                        SessionCalls.text(to, "channel"),
                        SessionCalls.text(body, "answers"),
                        body.has("replyTo") ? SessionCalls.text(body, "replyTo") : null,
                        SessionCalls.text(body, "text")));
    }
}
