package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.inbox.IntegrationEvents;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Facts;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Route;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTriggers;
import de.tum.cit.aet.hephaestus.work.api.ObservedItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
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
    public ConnectionClient client(Receiver receiver) {
        return clients.open(receiver);
    }

    private final SilentModeQuery silent;

    @Override
    public Facts facts(Observed source, Principal identity, Optional<State> current) {
        var receiver = source.cause().receiver();
        long workspace = receiver.workspaceId();
        var fact = source.event();

        var account = fact.subject()
                .flatMap(subject -> accounts.resolveActiveAccountId(
                        identity.server(), subject, identity.team().isEmpty() ? null : identity.team()))
                .filter(person -> members.activeRole(workspace, person).isPresent());
        boolean own = fact.subject().filter(identity.account()::equals).isPresent();
        if (fact.address() == Observation.Address.DIRECT) {
            return new Facts(
                    true,
                    source.cause().run().isEmpty() && account.isPresent(),
                    silent.isSilentModeEngaged(),
                    false,
                    true,
                    own,
                    false,
                    account,
                    Set.of(),
                    Set.of());
        }
        String id = Objects.requireNonNull(fact.item());
        long item = Long.parseLong(id);
        var kind = items.hold(identity, item);
        if (kind.isEmpty() || current.isEmpty() || source.cause().run().isPresent())
            return new Facts(false, false, true, false, false, false, false, Optional.empty(), Set.of(), Set.of());
        if (fact.messageAddress()
                .filter(address -> !address.kind().equals(kind.orElseThrow().value()))
                .isPresent()) throw new SecurityException("The message belongs to another kind of item");
        var findings = fact.parent()
                .map(message -> actions.findings(workspace, receiver.connectionId(), id, message))
                .orElse(Set.of());
        return new Facts(
                fact.version().map(current.orElseThrow().version()::equals).orElse(true),
                true,
                silent.isSilentModeEngaged(),
                reviews.enabled(source, kind.orElseThrow()),
                fact.thread().isPresent(),
                own,
                fact.message().isPresent()
                        && fact.thread().isPresent()
                        && actions.reaction(identity).isPresent(),
                account,
                findings,
                moments.matching(source, item));
    }

    @Override
    public void capture(Observed event) {
        events.publishEvent(event);
    }

    @Override
    public void apply(Route route, Principal principal, Optional<State> current) {
        var source = route.source();
        var cause = source.cause();
        var receiver = cause.receiver();
        long ws = receiver.workspaceId();
        switch (route.to()) {
            case PERSONAL -> {
                long account = route.account().orElseThrow();
                if (source.event().address() == Observation.Address.DIRECT) {
                    var kind = source.event().kind();
                    if (route.effect() == Effect.TURN
                            || kind == Observation.Kind.MESSAGE_EDITED
                            || kind == Observation.Kind.MESSAGE_REMOVED)
                        events.publishEvent(new Observation.DirectMessage(account, source));
                } else if (route.effect() == Effect.TURN) {
                    events.publishEvent(
                            SessionWoken.from(ws, Sessions.personal(ws, account), cause.id(), cause.at(), false));
                }
            }
            case REVIEW -> {
                long item = itemId(route);
                reviews.record(source, item, items.hold(principal, item).orElseThrow());
            }
            case AUTOMATION ->
                moments.observed(
                        source,
                        itemId(route),
                        UUID.fromString(route.automation().orElseThrow()));
            case SHARED -> {
                long item = itemId(route);
                var event = source.event();
                var step = plans.lock(ws, item);
                if (step.arrived(cause.id()) != null) return;
                String what = route.finding()
                        .map(f -> "check:" + f.check() + "/finding:" + f.finding())
                        .orElse(event.kind().name());
                var touches = event.thread().map(t -> List.of(Touch.thread(t))).orElse(List.of());
                if (event.kind() == Observation.Kind.VERSION)
                    event.version().ifPresent(version -> step.head.revision(version.value()));
                var wake = SessionWoken.from(ws, Sessions.shared(item), cause.id(), cause.at(), true);
                step.observed(
                        wake,
                        SessionDeliveries.Input.of(route),
                        what,
                        touches,
                        route.effect() == Effect.NOTE ? Stops.NEVER : Stops.ONCE);
                if (route.acknowledge())
                    actions.reaction(principal).ifPresent(name -> {
                        var address = new ActionInput.Address(Long.toString(item), event.thread());
                        var location = new Location(
                                event.message().orElseThrow().value(),
                                event.thread().orElseThrow());
                        var decision = new IntegrationActions.Source(
                                principal,
                                cause,
                                QuestionActions.AUTHORITY,
                                wake.id().toString(),
                                address.item(),
                                address.thread(),
                                current.orElseThrow(),
                                name,
                                "eyes:" + wake.id(),
                                false,
                                List.of(Set.of()));
                        actions.acknowledge(
                                decision,
                                new ActionInput.React(address, location, "eyes"),
                                null,
                                null,
                                cause.at().plus(Duration.ofMinutes(30)));
                    });
            }
        }
    }

    private static long itemId(Route route) {
        return Long.parseLong(Objects.requireNonNull(route.source().event().item()));
    }
}
