package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Facts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Route;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.DirectMessages;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.SwitchLevel;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import de.tum.cit.aet.hephaestus.reviews.triggers.ReviewTriggers;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class IntegrationRouting implements EventRouter.Routing {
    private final ObservedItems items;
    private final AccountIdentityQuery accounts;
    private final WorkspaceMemberships members;
    private final IntegrationActions actions;
    private final ReviewTriggers reviews;
    private final SessionMoments moments;
    private final PlanLock plans;
    private final ApplicationEventPublisher events;

    private final RestoreHold restore;
    private final MentoringPermission permission;
    private final Optional<DirectMessages> personal;

    @Override
    public Facts facts(Observed source, Principal identity, Optional<State> current) {
        var receiver = source.cause().receiver();
        long workspace = receiver.workspaceId();
        var fact = source.event();

        var account = writer(source, identity);
        boolean alone =
                fact.address() == Observation.Address.DIRECT || fact.address() == Observation.Address.PRIVATE_DRAFT;
        var off = off(workspace, receiver.connectionId(), alone ? Conversations.PRIVATE : Conversations.SHARED);
        boolean own = fact.subject().filter(identity.account()::equals).isPresent();
        if (fact.address() == Observation.Address.DIRECT) {
            return new Facts(
                    true,
                    source.cause().run().isEmpty() && account.isPresent(),
                    off,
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
            return new Facts(false, false, off, false, false, false, false, Optional.empty(), Set.of(), Set.of());
        if (fact.messageAddress()
                .filter(address -> !address.kind().equals(kind.orElseThrow().value()))
                .isPresent()) throw new SecurityException("The message belongs to another kind of item");
        var findings = fact.parent()
                .map(message -> actions.findings(workspace, receiver.connectionId(), id, message))
                .orElse(Set.of());
        return new Facts(
                fact.version().map(current.orElseThrow().version()::equals).orElse(true),
                true,
                off,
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

    private Optional<Unanswered> off(long workspace, @Nullable Long connection, Conversations which) {
        if (restore.isUp()) return Optional.of(Unanswered.RESTORE_HOLD);
        return permission.off(workspace, connection, which).map(SwitchLevel::unanswered);
    }

    /** The member who caused the event, if their account of the tool is linked. */
    private Optional<Long> writer(Observed source, Principal identity) {
        return source.event()
                .subject()
                .flatMap(subject -> accounts.resolveActiveAccountId(
                        identity.server(), subject, identity.team().isEmpty() ? null : identity.team()))
                .filter(person -> members.activeRole(source.cause().receiver().workspaceId(), person)
                        .isPresent());
    }

    @Override
    public void capture(Observed event) {
        events.publishEvent(event);
    }

    @Override
    public void record(Observed event, Principal principal) {
        long item = itemId(event);
        items.hold(principal, item).ifPresent(kind -> reviews.record(event, item, kind));
    }

    @Override
    public void direct(Observation.DirectMessage message) {
        personal.ifPresent(intake -> intake.receive(message));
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
                // A direct message of a tool also obeyed its connection. An event about work reaches the person in the
                // app.
                if (route.effect() == Effect.TURN
                        && off(ws, null, Conversations.PRIVATE).isEmpty()) {
                    events.publishEvent(
                            SessionWoken.from(ws, Sessions.personal(ws, account), cause.id(), cause.at(), null));
                }
            }
            case REVIEW -> {
                // The recorded event starts the Review. People get no second note about it.
            }
            case AUTOMATION ->
                moments.observed(
                        source,
                        itemId(source),
                        UUID.fromString(route.automation().orElseThrow()));
            case SHARED -> {
                long item = itemId(source);
                var event = source.event();
                var step = plans.lock(ws, item);
                if (step.arrived(cause.id()) != null) return;
                String what = route.finding()
                        .map(f -> "check:" + f.check() + "/finding:" + f.finding())
                        .orElse(event.type().wire());
                var touches = new ArrayList<String>();
                event.thread().map(Touch::thread).ifPresent(touches::add);
                if (event.message().isPresent() && route.effect() != Effect.NOTE)
                    writer(source, principal).map(Touch::person).ifPresent(touches::add);
                if (event.type().equals(EventType.NEW_VERSION))
                    event.version().ifPresent(version -> step.head.revision(version.value()));
                // A review writes under the item. People talk in the place, which can hold other items too.
                var wake = SessionWoken.from(ws, Sessions.place(items.place(ws, item)), cause.id(), cause.at(), item);
                step.observed(
                        wake,
                        SessionDeliveries.Input.of(
                                route,
                                wake.session(),
                                event.thread()
                                        .filter(thread -> items.onItem(ws, item, thread))
                                        .isPresent()),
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

    private static long itemId(Observed source) {
        return Long.parseLong(Objects.requireNonNull(source.event().item()));
    }
}
