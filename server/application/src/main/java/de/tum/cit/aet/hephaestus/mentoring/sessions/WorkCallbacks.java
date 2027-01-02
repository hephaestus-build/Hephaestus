package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.contract.UnansweredMessages;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.QuestionMeters;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlaceNews;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
import java.time.Clock;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
import tools.jackson.databind.node.ObjectNode;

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
    private final ObservedItems items;
    private final PlacePeople people;
    private final TransactionTemplate transactions;
    private final UnansweredMessages unanswered;
    private final QuestionMeters meters;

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
        return new Held(requester, serving(workspace, audience));
    }

    private ServingAnswer.Go serving(long workspace, Members.Audience audience) {
        return SessionCalls.go(members.mayServeHeld(
                new Members.Work(workspace, audience, ServingUse.STARTED_REVIEW, clock.instant())));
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
        String address = b.owner().substring(OWNER.length());
        return charge.apply(route(b.workspace(), holdPlace(b.workspace(), address)));
    }

    /** A place that several items share is no board, so nobody in particular pays for it. */
    private Held holdPlace(long workspace, String address) {
        return address.indexOf('/') < 0
                ? hold(workspace, address)
                : new Held(null, serving(workspace, new Members.Nobody()));
    }

    @Override
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode invoke(Binding b, String op, JsonNode body) {
        long workspace = b.workspace();
        if (op.equals("told")) {
            // A session can have read more than its own work. The answer holds no words.
            String address = b.owner().substring(OWNER.length());
            transactions.executeWithoutResult(status -> holdPlace(workspace, address));
            return calls.compare(workspace, 0, body);
        }
        String session = session(b, body);
        if (op.equals("news")) return news(b, session, body);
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
            var outcome = QuestionMeters.Outcome.valueOf(
                    body.required("outcome").asString().toUpperCase(Locale.ROOT));
            // It reads and sends nothing, so it needs no permission to serve. A question that ends because practices
            // are off, its requester left or the workspace is paused would otherwise stay open for ever.
            boolean recorded = Boolean.TRUE.equals(transactions.execute(status -> {
                calls.endTrace(workspace, session, body);
                long item = item(session);
                if (outcome == QuestionMeters.Outcome.UNREAD)
                    deliveries
                            .eventOf(workspace, item, id)
                            .ifPresent(event -> unanswered.record(workspace, event, Unanswered.TOOL_UNREACHABLE));
                if (!deliveries.decided(workspace, item, id, clock.instant())) return false;
                meters.ended(outcome, body.path("reason").asString(null));
                return true;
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
        String session = session(b, body);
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
        String session = session(b, body);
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

    /**
     * The shared session of the item that this call is about. People talk in the place, and the plan, the sends and the
     * locks belong to the item. So a question names its item, and only an item of this place.
     */
    private String session(Binding b, JsonNode body) {
        String address = b.owner().substring(OWNER.length());
        if (!body.has("item") && address.indexOf('/') < 0) return address;
        String item = SessionCalls.text(body, "item");
        String session = ITEM + item;
        if (!address.equals(session)
                && !Boolean.TRUE.equals(transactions.execute(
                        status -> address.equals(Sessions.place(items.place(b.workspace(), Long.parseLong(item)))))))
            throw new SecurityException();
        return session;
    }

    /** What the conversation of a question has not heard. The tool can answer slowly, so nothing stays locked meanwhile. */
    private JsonNode news(Binding b, String session, JsonNode body) {
        long workspace = b.workspace();
        transactions.executeWithoutResult(status -> hold(workspace, session));
        var found = work.news(
                workspace,
                item(session),
                SessionCalls.text(body, "thread"),
                SessionCalls.text(body, "message"),
                body.has("since") ? Optional.of(SessionCalls.text(body, "since")) : Optional.empty());
        String address = b.owner().substring(OWNER.length());
        var subjects = Objects.requireNonNull(transactions.execute(status -> {
            hold(workspace, session);
            return people.subjects(
                    workspace, address, found.map(PlaceNews::nameless).orElse(Set.of()));
        }));
        var answer = JsonNodeFactory.instance.objectNode();
        if (found.isEmpty()) return answer.put("state", "unavailable");
        var news = found.get();
        answer.put("state", "read")
                .put("read", news.read())
                .put("more", news.more())
                .put("fromTop", news.fromTop());
        var items = answer.putArray("items");
        news.items().forEach(items::add);
        var here = answer.putArray("here");
        news.here().forEach(line -> line(here.addObject(), line, subjects));
        var top = answer.putArray("top");
        news.top().forEach(line -> line(top.addObject(), line, subjects));
        var others = answer.putArray("others");
        news.others().forEach(other -> {
            var one = others.addObject()
                    .put("thread", other.thread())
                    .put("item", other.item())
                    .put("messages", other.messages());
            line(one.putObject("first"), other.first(), subjects);
            line(one.putObject("last"), other.last(), subjects);
        });
        var told = answer.putArray("told");
        news.told().forEach(one -> who(SessionCalls.told(told.addObject(), one.message()), one.nameless(), subjects));
        return answer;
    }

    private static void line(ObjectNode into, PlaceNews.Line line, Map<PersonIdentity, String> subjects) {
        if (line.by() != null) into.put("by", line.by());
        who(into, line.nameless(), subjects);
        into.put("at", line.at().toString()).put("text", line.text());
    }

    private static void who(ObjectNode into, @Nullable PersonIdentity nameless, Map<PersonIdentity, String> subjects) {
        if (nameless != null) into.put("who", subjects.get(nameless));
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
            if (!offer.reach().isEmpty()) {
                var reach = one.putArray("reach");
                offer.reach().stream().sorted().forEach(place -> reach.add(place.name()));
            }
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
        });
        work.answer(workspace, item, request, say.asBoolean());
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
