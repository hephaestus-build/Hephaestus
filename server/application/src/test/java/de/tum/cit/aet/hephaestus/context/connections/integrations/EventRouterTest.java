package de.tum.cit.aet.hephaestus.context.connections.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Destination;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Facts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Observed;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class EventRouterTest {
    private static Observed event(Actor actor, Address address) {
        return event(EventType.COMMENT_ADDED, actor, address);
    }

    private static Observed event(EventType type, Actor actor, Address address) {
        var event = new Observation(
                type,
                address == Address.DIRECT ? null : "note",
                "open",
                Optional.of(new ProviderVersion("1")),
                address == Address.DIRECT ? Optional.of("channel") : Optional.empty(),
                Optional.of(new MessageId("reply")),
                Optional.of(new MessageId("parent")),
                actor,
                Optional.of("writer"),
                Optional.empty(),
                address);
        return new Observed(
                new Observation.Cause(new Requests.Receiver(1, 2), Optional.empty(), "cause", Instant.EPOCH),
                Optional.empty(),
                event);
    }

    private static Facts facts(boolean off, Set<Finding> findings) {
        return new Facts(
                true,
                true,
                off ? Optional.of(Unanswered.OFF_FOR_WORKSPACE) : Optional.empty(),
                false,
                false,
                false,
                true,
                Optional.of(5L),
                findings,
                Set.of("remind"));
    }

    @Test
    void anEditCanAddressHephaestusForTheFirstTime() {
        var edit = event(EventType.COMMENT_EDITED, Actor.PERSON, Address.MENTION);
        assertThat(EventRouter.decide(edit, facts(false, Set.of())).getFirst().effect())
                .isEqualTo(Effect.TURN);
        assertThat(EventRouter.decide(edit, facts(false, Set.of()), true)
                        .getFirst()
                        .effect())
                .isEqualTo(Effect.NOTE);
        var other = event(EventType.COMMENT_EDITED, Actor.PERSON, Address.SHARED);
        assertThat(EventRouter.decide(other, facts(false, Set.of())).getFirst().effect())
                .isEqualTo(Effect.NOTE);
    }

    @Test
    void shouldAnswerWhenFeedbackIsOff() {
        var asked = event(Actor.PERSON, Address.MENTION);
        var routes = EventRouter.decide(asked, facts(false, Set.of()));
        assertThat(routes).extracting(EventRouter.Route::effect).containsExactly(Effect.TURN, Effect.NOTE, Effect.WAKE);
        assertThat(routes.getFirst().acknowledge()).isTrue();
        assertThat(routes).allMatch(route -> route.source().equals(asked));
    }

    @Test
    void shouldNotAnswerOrWakeAutomationsWhenOffOrAskedByABot() {
        for (var actor : Actor.values()) {
            var routes = EventRouter.decide(event(actor, Address.MENTION), facts(actor == Actor.PERSON, Set.of()));
            assertThat(routes).allMatch(route -> route.effect() == Effect.NOTE && !route.acknowledge());
        }
    }

    @Test
    void shouldSendDirectQuestionsToTheLinkedPersonalConversation() {
        var routes = EventRouter.decide(event(Actor.PERSON, Address.DIRECT), facts(false, Set.of()));
        assertThat(routes).singleElement().satisfies(route -> {
            assertThat(route.to()).isEqualTo(Destination.PERSONAL);
            assertThat(route.account()).contains(5L);
        });
    }

    @Test
    void shouldRememberWhatAsksNothingWithoutStartingASessionTurn() {
        for (var type : Set.of(EventType.REOPENED, EventType.COMMENT_REMOVED)) {
            var routes = EventRouter.decide(event(type, Actor.PERSON, Address.REPLY_TO_US), facts(false, Set.of()));
            assertThat(routes)
                    .filteredOn(route -> route.to() != Destination.AUTOMATION)
                    .extracting(EventRouter.Route::effect)
                    .containsExactly(Effect.NOTE, Effect.NOTE);
            assertThat(routes).noneMatch(EventRouter.Route::acknowledge);
        }
    }

    @Test
    void shouldRememberALateQuestionWithoutStartingWork() {
        var routes = EventRouter.decide(event(Actor.PERSON, Address.MENTION), facts(false, Set.of()), true);
        assertThat(routes).extracting(EventRouter.Route::to).containsExactly(Destination.SHARED, Destination.PERSONAL);
        assertThat(routes).allMatch(route -> route.effect() == Effect.NOTE && !route.acknowledge());
    }

    @Test
    void shouldSayWhyAQuestionGetsNoAnswer() {
        var mention = event(Actor.PERSON, Address.MENTION);
        var open = facts(false, Set.of());
        assertThat(EventRouter.unanswered(mention, open, false)).isEmpty();
        assertThat(EventRouter.unanswered(mention, open, true)).contains(Unanswered.TOO_LATE);
        assertThat(EventRouter.unanswered(mention, facts(true, Set.of()), true)).contains(Unanswered.OFF_FOR_WORKSPACE);
        assertThat(EventRouter.unanswered(event(Actor.PERSON, Address.SHARED), facts(true, Set.of()), false))
                .isEmpty();
        assertThat(EventRouter.unanswered(mention, known(false, true), false)).contains(Unanswered.OLD_VERSION);
        assertThat(EventRouter.unanswered(mention, known(false, false), true)).contains(Unanswered.NOT_AVAILABLE);
        assertThat(EventRouter.unanswered(event(Actor.PERSON, Address.DIRECT), known(true, false), false))
                .contains(Unanswered.NOT_LINKED);
    }

    @Test
    void shouldSayNothingAboutAMessageThatAskedNothing() {
        var unreadable = known(false, false);
        assertThat(EventRouter.unanswered(event(Actor.PERSON, Address.SHARED), unreadable, true))
                .isEmpty();
        assertThat(EventRouter.unanswered(event(Actor.BOT, Address.MENTION), unreadable, true))
                .isEmpty();
        assertThat(EventRouter.unanswered(
                        event(EventType.COMMENT_EDITED, Actor.PERSON, Address.DIRECT), unreadable, true))
                .isEmpty();
        assertThat(EventRouter.unanswered(
                        event(EventType.COMMENT_REMOVED, Actor.PERSON, Address.REPLY_TO_US), unreadable, true))
                .isEmpty();
    }

    private static Facts known(boolean current, boolean readable) {
        return new Facts(
                current, readable, Optional.empty(), false, false, false, false, Optional.empty(), Set.of(), Set.of());
    }

    @Test
    void shouldAskWhichFindingWhenSeveralWereWrittenTogether() {
        var reply = event(Actor.PERSON, Address.REPLY_TO_US);
        var first = new Finding("check", "first", new ProviderVersion("version"));
        var second = new Finding("check", "second", new ProviderVersion("version"));
        var one = EventRouter.decide(reply, facts(false, Set.of(first))).getFirst();
        assertThat(one.effect()).isEqualTo(Effect.RECHECK);
        assertThat(one.finding()).contains(first);
        var several =
                EventRouter.decide(reply, facts(false, Set.of(first, second))).getFirst();
        assertThat(several.effect()).isEqualTo(Effect.CLARIFY);
        assertThat(several.finding()).isEmpty();
    }

    @Test
    void shouldReviewWhereHephaestusMayNotComment() {
        var off = new Facts(
                true,
                true,
                Optional.of(Unanswered.OFF_FOR_CONNECTION),
                true,
                false,
                false,
                false,
                Optional.empty(),
                Set.of(),
                Set.of("remind"));
        for (var type : Set.of(EventType.OPENED, EventType.READY_FOR_REVIEW, EventType.NEW_VERSION))
            assertThat(EventRouter.decide(event(type, Actor.PERSON, Address.SHARED), off))
                    .extracting(EventRouter.Route::effect)
                    .containsExactly(Effect.REVIEW);
    }
}
