package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.inbox.IntegrationEvents;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Facts;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Route;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTriggers;
import de.tum.cit.aet.hephaestus.work.api.ObservedItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class IntegrationRouting implements IntegrationEvents.Routing {
    private final ConnectionClients clients;
    private final ObservedItems items;
    private final AccountIdentityQuery accounts;
    private final WorkspaceMemberships members;
    private final IntegrationActions actions;
    private final ReviewTriggers reviews;
    private final SessionMoments moments;
    private final PlanLock plans;
    private final ApplicationEventPublisher events;

    @Override
    public Facts facts(Observed source) {
        var receiver = source.cause().receiver();
        long workspace = receiver.workspaceId();
        var fact = source.event();
        var identity = clients.open(receiver).principal();
        long item = Long.parseLong(fact.item());
        var kind = items.hold(identity, item);
        if (kind.isEmpty() || source.cause().run().isPresent())
            return new Facts(false, false, true, false, false, false, false, Optional.empty(), Set.of(), Set.of());
        var account = fact.subject()
                .flatMap(subject -> accounts.resolveActiveAccountId(
                        identity.server(), subject, identity.team().isEmpty() ? null : identity.team()))
                .filter(person -> members.activeRole(workspace, person).isPresent());
        var findings = fact.parent()
                .map(message -> actions.findings(workspace, receiver.connectionId(), fact.item(), message))
                .orElse(Set.of());
        boolean own = fact.subject().filter(identity.account()::equals).isPresent();
        return new Facts(
                true,
                true,
                false,
                reviews.enabled(source, kind.orElseThrow()),
                fact.thread().isPresent(),
                own,
                false,
                account,
                findings,
                moments.matching(source, item));
    }

    @Override
    public void apply(Route route) {
        var source = route.source();
        var cause = source.cause();
        var receiver = cause.receiver();
        long ws = receiver.workspaceId();
        long item = Long.parseLong(source.event().item());
        switch (route.to()) {
            case PERSONAL -> {
                if (route.effect() == Effect.TURN)
                    events.publishEvent(SessionWoken.from(
                            ws, Sessions.personal(ws, route.account().orElseThrow()), cause.id()));
            }
            case REVIEW -> {
                var principal = clients.open(receiver).principal();
                reviews.record(source, item, items.hold(principal, item).orElseThrow());
            }
            case AUTOMATION ->
                moments.observed(
                        source, item, UUID.fromString(route.automation().orElseThrow()));
            case SHARED -> {
                var event = source.event();
                var step = plans.lock(ws, item);
                String what = route.finding()
                        .map(f -> "check:" + f.check() + "/finding:" + f.finding())
                        .orElse(event.kind().name());
                var touches = event.thread().map(t -> List.of(Touch.thread(t))).orElse(List.of());
                if (event.kind() == Observation.Kind.VERSION) event.version().ifPresent(step.head::revision);
                step.arrive(cause.id(), what, touches, route.effect() == Effect.NOTE ? Stops.NEVER : Stops.ONCE, null);
            }
        }
    }
}
