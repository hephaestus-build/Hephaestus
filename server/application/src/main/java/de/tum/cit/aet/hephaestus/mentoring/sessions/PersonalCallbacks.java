package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.ai.models.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.ai.models.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import java.time.Clock;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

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
    private final PersonalSubjects subjects;
    private final PersonalChecks checks;
    private final SessionReplies replies;
    private final PersonalRecurringFeedback recurring;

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
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode pay(Binding b, String op, Function<ModelRoute, JsonNode> charge) {
        return charge.apply(route(b, hold(b)));
    }

    @Override
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode invoke(Binding b, String op, JsonNode body) {
        var caller = new SessionCalls.Caller(
                b.workspace(),
                PersonalSessionOperations.address(b.workspace(), b.account()),
                b.account(),
                () -> hold(b),
                go -> models.find(b.workspace(), RunModelUse.CONVERSATION, b.account(), go.models()));
        return switch (op) {
            case "profile" -> profile(b, caller, body);
            case "checks" -> held(b, () -> checks.read(b.workspace(), b.account(), body.path("request")));
            case "about" -> held(b, () -> subjects.now(b.workspace(), b.account(), body.path("subject")));
            case "told" -> held(b, () -> calls.compare(b.workspace(), b.account(), body));
            case "recurring" -> held(b, () -> recurring.answer(b.workspace(), b.account(), body));
            case "reply" -> held(b, () -> replies.reply(b.workspace(), b.account(), body));
            default -> calls.invoke(caller, op, body);
        };
    }

    private JsonNode profile(Binding b, SessionCalls.Caller caller, JsonNode body) {
        if (!body.has("change")) return calls.held(caller, go -> profiles.read(b.workspace(), b.account()));
        return Objects.requireNonNull(transactions.execute(status -> {
            // The write fence of the person comes before the member's rows. A refusal below takes the change back.
            var saved =
                    profiles.change(b.workspace(), b.account(), SessionCalls.text(body, "key"), body.path("change"));
            hold(b);
            return saved;
        }));
    }

    /** The source can answer slowly, so no transaction stays open meanwhile. */
    private JsonNode held(Binding b, Supplier<JsonNode> work) {
        transactions.executeWithoutResult(status -> hold(b));
        var value = work.get();
        transactions.executeWithoutResult(status -> hold(b));
        return value;
    }
}
