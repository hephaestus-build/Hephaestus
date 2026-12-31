package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.mentor.together.OnWork;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.AnotherLook;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * What the session of one work item asks of Java. It acts for nobody: it goes on while the workspace is active and has
 * its practices on, with the model of the reviews. Only its decision about a request that started no review needs neither.
 * What it may read of the item and its people, the database decides at
 * each call.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class WorkCallbacks implements SessionCallbacks {
    private static final String OWNER = "session:";
    private static final String ITEM = "work:";

    private final Members members;
    private final WorkspaceLocks workspaces;
    private final Clock clock;
    private final SessionModel models;
    private final SessionCalls calls;
    private final AnotherLook reviews;
    private final OnWork work;
    private final TransactionTemplate transactions;

    @Override
    public String kind() {
        return "work";
    }

    private ServingAnswer.Go hold(long workspace) {
        var answer = members.mayServeHeld(
                new Members.Work(workspace, new Members.Nobody(), ServingUse.STARTED_REVIEW, clock.instant()));
        if (answer instanceof ServingAnswer.Wait) throw new IllegalStateException("The workspace is busy or paused");
        if (!(answer instanceof ServingAnswer.Go go)) throw new SecurityException();
        return go;
    }

    private ModelRoute route(long workspace, ServingAnswer.Go go) {
        return models.route(workspace, RunModelUse.PRACTICE_REVIEW, null, go.models());
    }

    @Override
    @Transactional
    public JsonNode pay(Binding b, String op, Function<ModelRoute, JsonNode> charge) {
        return charge.apply(route(b.workspace(), hold(b.workspace())));
    }

    @Override
    public JsonNode invoke(Binding b, String op, JsonNode body) {
        long workspace = b.workspace();
        String session = b.owner().substring(OWNER.length());
        if (op.equals("review")) return review(workspace, session, body);
        if (op.equals("offers")) return offers(workspace, session);
        if (op.equals("asked")) return asked(workspace, item(session));
        if (op.equals("answer")) return answer(workspace, item(session), body);
        if (op.equals("together") && body.path("op").asString("").equals("say")) {
            // The tool can answer slowly, so no transaction stays open meanwhile.
            transactions.executeWithoutResult(status -> hold(workspace));
            work.refresh(workspace, item(session));
        }
        return calls.invoke(
                new SessionCalls.Caller(workspace, session, () -> hold(workspace), go -> route(workspace, go)),
                op,
                body);
    }

    private static long item(String session) {
        return Long.parseLong(session.substring(ITEM.length()));
    }

    /** What the integration of the item lets Hephaestus do there now. */
    private JsonNode offers(long workspace, String session) {
        transactions.executeWithoutResult(status -> hold(workspace));
        var answer = JsonNodeFactory.instance.objectNode();
        var offers = answer.putArray("offers");
        for (var offer : work.offers(workspace, item(session))) {
            var one = offers.addObject().put("name", offer.name()).put("words", offer.words());
            var inputs = one.putArray("inputs");
            offer.inputs()
                    .forEach(input -> inputs.addObject()
                            .put("name", input.name())
                            .put("words", input.words())
                            .put("required", input.required()));
            var own = one.putArray("own");
            offer.own()
                    .forEach(earlier -> own.addObject()
                            .put("key", earlier.key())
                            .put("name", earlier.name())
                            .put("at", earlier.at().toString()));
        }
        return answer;
    }

    /**
     * A person asked, and the answer needs no model and shows no result. So it goes on while the workspace is active,
     * also with its practices off or without a model.
     */
    private JsonNode asked(long workspace, long item) {
        var answer = JsonNodeFactory.instance.objectNode();
        var requests = answer.putArray("requests");
        if (!Boolean.TRUE.equals(transactions.execute(status -> workspaces.holdActive(workspace)))) return answer;
        var asked = work.asked(workspace, item);
        asked.requests()
                .forEach(request -> requests.addObject().put("id", request.id()).put("offered", request.offered()));
        if (asked.read() != null) answer.put("read", asked.read());
        return answer;
    }

    private JsonNode answer(long workspace, long item, JsonNode body) {
        String request = SessionCalls.text(body, "id");
        var say = body.path("say");
        if (!say.isBoolean()) throw new IllegalArgumentException("invalid");
        transactions.executeWithoutResult(status -> {
            if (!workspaces.holdActive(workspace)) throw new IllegalStateException("The workspace is not active");
            work.answer(workspace, item, request, say.asBoolean());
        });
        return JsonNodeFactory.instance.objectNode().put("recorded", true);
    }

    /** Only the address of the session names its item. */
    private JsonNode review(long workspace, String session, JsonNode body) {
        String item = SessionCalls.text(body, "item");
        if (!session.equals("work:" + item)) throw new SecurityException();
        var cause = body.path("cause");
        // The id of a person is no root: the act of the person is.
        boolean first =
                !cause.has("root") && !SessionCalls.text(cause, "source").equals("person");
        var look = new AnotherLook.Look(
                workspace,
                Long.parseLong(item),
                session,
                SessionCalls.text(body, "key"),
                body.has("revision") ? SessionCalls.text(body, "revision") : null,
                SessionCalls.text(body, "question"),
                SessionCalls.text(cause, first ? "id" : "root"));
        // The review checks the workspace again when it is recorded. The provider can answer slowly, so no transaction
        // stays open meanwhile.
        transactions.executeWithoutResult(status -> hold(workspace));
        var answer = JsonNodeFactory.instance.objectNode();
        return switch (reviews.request(look)) {
            case AnotherLook.Answer.Asked asked ->
                answer.put("review", asked.review().toString());
            case AnotherLook.Answer.Refused refused -> answer.put("refused", refused.reason());
        };
    }
}
