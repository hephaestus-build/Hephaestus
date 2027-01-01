package de.tum.cit.aet.hephaestus.connections.integrations;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Destination;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Facts;
import de.tum.cit.aet.hephaestus.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Actor;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Kind;
import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Observed;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class EventRouterTest {
    private static Observed event(Actor actor, Address address) {
        var event = new Observation(
                Kind.MESSAGE_ADDED,
                "note",
                "open",
                Optional.of("1"),
                Optional.empty(),
                Optional.of("reply"),
                Optional.of("parent"),
                actor,
                Optional.of("writer"),
                Optional.empty(),
                address);
        return new Observed(
                new Observation.Cause(new Requests.Receiver(1, 2), Optional.empty(), "cause", Instant.EPOCH),
                Optional.empty(),
                event);
    }

    private static Facts facts(boolean silent, Set<Finding> findings) {
        return new Facts(true, true, silent, false, false, false, true, Optional.of(5L), findings, Set.of("remind"));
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
    void shouldNotAnswerOrWakeAutomationsWhenSilentOrAskedByABot() {
        for (var actor : Actor.values()) {
            var routes = EventRouter.decide(event(actor, Address.MENTION), facts(actor == Actor.PERSON, Set.of()));
            assertThat(routes).allMatch(route -> route.effect() == Effect.NOTE && !route.acknowledge());
        }
    }

    @Test
    void shouldKeepDirectQuestionsInTheirOwnConversation() {
        var routes = EventRouter.decide(event(Actor.PERSON, Address.DIRECT), facts(false, Set.of()));
        assertThat(routes).singleElement().satisfies(route -> {
            assertThat(route.to()).isEqualTo(Destination.PERSONAL);
            assertThat(route.account()).contains(5L);
        });
    }

    @Test
    void shouldRememberALateQuestionWithoutStartingWork() {
        var routes = EventRouter.decide(event(Actor.PERSON, Address.MENTION), facts(false, Set.of()), true);
        assertThat(routes).extracting(EventRouter.Route::to).containsExactly(Destination.SHARED, Destination.PERSONAL);
        assertThat(routes).allMatch(route -> route.effect() == Effect.NOTE && !route.acknowledge());
    }

    @Test
    void shouldTakeSharedReviewsToTheItemFirstAndPrivateDraftsOnlyToTheirAuthor() {
        var facts = facts(false, Set.of());
        var shared = event(Actor.SELF, Address.SHARED);
        assertThat(EventRouter.decide(shared, facts)).isEmpty();
        assertThat(EventRouter.reviewed(shared, facts))
                .extracting(EventRouter.Route::to)
                .containsExactly(Destination.SHARED, Destination.PERSONAL);
        assertThat(EventRouter.reviewed(event(Actor.SELF, Address.PRIVATE_DRAFT), facts))
                .extracting(EventRouter.Route::to)
                .containsExactly(Destination.PERSONAL);
    }

    @Test
    void shouldAskWhichFindingWhenSeveralWereWrittenTogether() {
        var reply = event(Actor.PERSON, Address.REPLY_TO_US);
        var first = new Finding("check", "first", "version");
        var second = new Finding("check", "second", "version");
        var one = EventRouter.decide(reply, facts(false, Set.of(first))).getFirst();
        assertThat(one.effect()).isEqualTo(Effect.RECHECK);
        assertThat(one.finding()).contains(first);
        var several =
                EventRouter.decide(reply, facts(false, Set.of(first, second))).getFirst();
        assertThat(several.effect()).isEqualTo(Effect.CLARIFY);
        assertThat(several.finding()).isEmpty();
    }
}
