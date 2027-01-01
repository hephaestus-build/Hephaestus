package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.ai.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.ai.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.mentoring.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.reviews.contract.AnotherLook;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * What the session of one work item asks of Java. It acts for nobody: it goes on while the workspace is active and has
 * its practices on, with the model of the reviews. Only its decision about a request that started no review needs neither.
 * Only the session of a board goes on for the person who asked for the review of the board, and with that person's
 * choice of a model. What it may read of the item and its people, the database decides at each call.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class WorkCallbacks implements SessionCallbacks {
    private static final String OWNER = "session:";
    private static final String ITEM = "shared:";

    private final Members members;
    private final WorkspaceLocks workspaces;
    private final Clock clock;
    private final SessionModel models;
    private final SessionCalls calls;
    private final AnotherLook reviews;
    private final OpenQuestions questions;
    private final BoardFeedbackDesk boards;
    private final OnWork work;
    private final SessionDeliveries deliveries;
    private final TransactionTemplate transactions;

    @Override
    public String kind() {
        return "shared";
    }

    /** @param requester whom a board is reviewed for; null for every other item */
    private record Held(@Nullable Long requester, ServingAnswer.Go go) {}

    private Held hold(long workspace, String session) {
        var asked = boards.requester(workspace, Long.parseLong(session.substring(ITEM.length())))
                .orElse(null);
        Long requester = asked == null ? null : asked.accountId();
        if (asked != null && (requester == null || !asked.current())) throw new SecurityException();
        var audience = requester == null ? new Members.Nobody() : new Members.Board(requester);
        var answer =
                members.mayServeHeld(new Members.Work(workspace, audience, ServingUse.STARTED_REVIEW, clock.instant()));
        return new Held(requester, SessionCalls.go(answer));
    }

    private ModelRoute route(long workspace, Held held) {
        return models.route(
                workspace,
                RunModelUse.PRACTICE_REVIEW,
                held.requester(),
                held.go().models());
    }

    @Override
    @Transactional
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode pay(Binding b, String op, Function<ModelRoute, JsonNode> charge) {
        return charge.apply(route(b.workspace(), hold(b.workspace(), session(b))));
    }

    @Override
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode invoke(Binding b, String op, JsonNode body) {
        long workspace = b.workspace();
        String session = session(b);
        if (op.equals("receipt")) {
            String key = SessionCalls.text(body, "key");
            return Objects.requireNonNull(transactions.execute(status -> {
                hold(workspace, session);
                var answer = JsonNodeFactory.instance.objectNode();
                var saved = work.receipt(workspace, item(session), key).orElse(null);
                if (saved == null) return answer.put("state", "missing");
                answer.put(
                        "state",
                        switch (saved.state()) {
                            case SAVED, ATTEMPTING -> "pending";
                            case CONFIRMED -> "confirmed";
                            case UNCERTAIN -> "unconfirmed";
                            case NOT_ATTEMPTED, FAILED -> "stopped";
                        });
                if (saved.receipt() != null) answer.put("nativeId", saved.receipt());
                return answer;
            }));
        }
        if (op.equals("decided")) {
            var id = UUID.fromString(body.required("id").asString());
            boolean recorded = Boolean.TRUE.equals(transactions.execute(status -> {
                hold(workspace, session);
                calls.endTrace(workspace, session, body);
                return deliveries.decided(workspace, item(session), id, clock.instant());
            }));
            return JsonNodeFactory.instance.objectNode().put("recorded", recorded);
        }
        if (op.equals("review")) return review(workspace, session, body);
        if (op.equals("offers")) return offers(workspace, session);
        if (op.equals("asked")) return asked(workspace, item(session));
        if (op.equals("answer")) return answer(workspace, item(session), body);
        if (op.equals("together")) {
            String operation = body.path("op").asString("");
            if (operation.equals("look") || operation.equals("say")) {
                transactions.executeWithoutResult(status -> hold(workspace, session));
                var prepared = work.prepare(workspace, item(session));
                if (prepared.isPresent()) return prepared.get().call(() -> invokePrepared(b, op, body));
            }
        }
        return invokePrepared(b, op, body);
    }

    private JsonNode invokePrepared(Binding b, String op, JsonNode body) {
        long workspace = b.workspace();
        String session = session(b);
        if (op.equals("together") && body.path("op").asString("").equals("say")) {
            var request = body.path("request");
            var thread = request.path("action").path("input").path("thread");
            var snapshot = work.current(
                    workspace,
                    item(session),
                    thread.isString() ? Optional.of(thread.asString()) : Optional.empty(),
                    request.path("text").asString(""),
                    SessionCalls.text(body, "key"));
            if (snapshot.isPresent())
                return ScopedValue.where(OnWork.CURRENT, snapshot.orElseThrow()).call(() -> invokeSession(b, op, body));
        }
        return invokeSession(b, op, body);
    }

    private JsonNode invokeSession(Binding b, String op, JsonNode body) {
        long workspace = b.workspace();
        String session = session(b);
        return calls.invoke(
                new SessionCalls.Caller(
                        workspace,
                        session,
                        b.account(),
                        () -> hold(workspace, session).go(),
                        _ -> {
                            var held = hold(workspace, session);
                            return models.find(
                                    workspace,
                                    RunModelUse.PRACTICE_REVIEW,
                                    held.requester(),
                                    held.go().models());
                        }),
                op,
                body);
    }

    private static String session(Binding b) {
        return b.owner().substring(OWNER.length());
    }

    private static long item(String session) {
        return Long.parseLong(session.substring(ITEM.length()));
    }

    /** What the integration of the item lets Hephaestus do there now. */
    private JsonNode offers(long workspace, String session) {
        transactions.executeWithoutResult(status -> hold(workspace, session));
        var answer = JsonNodeFactory.instance.objectNode();
        var offers = answer.putArray("offers");
        for (var offer : work.offers(workspace, item(session))) {
            var one = offers.addObject().put("name", offer.name()).put("words", offer.words());
            var inputs = one.putArray("inputs");
            offer.operation().ifPresent(operation -> one.put("operation", operation.name()));
            offer.inputs()
                    .forEach(input -> inputs.addObject()
                            .put("name", input.name())
                            .put("words", input.words())
                            .put("required", input.required()));
            var own = one.putArray("own");
            offer.own().forEach(earlier -> {
                var message = own.addObject()
                        .put("key", earlier.key())
                        .put("name", earlier.name())
                        .put("at", earlier.at().toString());
                earlier.thread().ifPresent(thread -> message.put("thread", thread));
                earlier.text().ifPresent(text -> message.put("text", text));
            });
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
        if (!session.equals("shared:" + item)) throw new SecurityException();
        var cause = body.path("cause");
        // The id of a person is no root: the act of the person is.
        boolean first =
                !cause.has("root") && !SessionCalls.text(cause, "source").equals("person");
        var look = new AnotherLook.Look(
                workspace,
                Long.parseLong(item),
                session,
                SessionCalls.text(body, "key"),
                body.has("revision")
                        ? new AnotherLook.Revision.Reviewed(new ItemVersion(SessionCalls.text(body, "revision"), null))
                        : null,
                SessionCalls.text(body, "question"),
                SessionCalls.text(cause, first ? "id" : "root"));
        // The review checks the workspace again when it is recorded. The provider can answer slowly, so no transaction
        // stays open meanwhile.
        transactions.executeWithoutResult(status -> hold(workspace, session));
        var answer = JsonNodeFactory.instance.objectNode();
        return switch (reviews.request(look, questions.begin(workspace, session, look.key()))) {
            case AnotherLook.Answer.Asked asked ->
                answer.put("review", asked.review().toString());
            case AnotherLook.Answer.Refused refused -> answer.put("refused", refused.reason());
        };
    }
}
