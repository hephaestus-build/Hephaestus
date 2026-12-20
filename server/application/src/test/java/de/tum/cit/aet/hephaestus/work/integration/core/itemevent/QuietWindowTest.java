package de.tum.cit.aet.hephaestus.work.integration.core.itemevent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemEventState;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.ApplicationEventPublisher;

class QuietWindowTest extends BaseUnitTest {
    private static final ItemEventName PUSH = ScmItemEvents.PULL_REQUEST_SYNCHRONIZED;

    private final MutableClock clock = MutableClock.atFixedInstant();
    private final ItemEventService events = new ItemEventService(
            mock(ItemEventRepository.class),
            mock(ItemRepository.class),
            mock(ApplicationEventPublisher.class),
            clock,
            new Binder(new MapConfigurationPropertySource())
                    .bindOrCreate("hephaestus.item-event-ledger", ItemEventLedgerProperties.class),
            new SimpleMeterRegistry());

    static Stream<Arguments> itemWindows() {
        return Stream.of(
                Arguments.of(ScmItemEvents.PULL_REQUEST, PUSH, 30, 60, 25),
                Arguments.of(ScmItemEvents.ISSUE, ScmItemEvents.ISSUE_UPDATED, 2, 10, 1),
                Arguments.of(ThreadEvents.THREAD, ThreadEvents.SETTLED, 2, 10, 1));
    }

    @ParameterizedTest(name = "{0} waits {2} minutes up to a {3}-minute cap")
    @MethodSource("itemWindows")
    void shouldExtendTheWindowUpToTheItemKindsCapWhenOccasionsKeepArriving(
            ItemKind kind, ItemEventName name, int minutes, int capMinutes, int gapMinutes) {
        Instant first = clock.instant();
        var occasions = new ArrayList<ItemEventService.Open>();
        for (int minute = 0; minute < capMinutes; minute += gapMinutes) {
            occasions.add(recorded(name));
            assertThat(events.windowCloses(kind, occasions))
                    .as("window after the occasion at minute %s", minute)
                    .isEqualTo(first.plus(Duration.ofMinutes(Math.min(minute + minutes, capMinutes))));
            occasions.set(occasions.size() - 1, waiting(name, clock.instant()));
            clock.advance(Duration.ofMinutes(gapMinutes));
        }
    }

    @Test
    void shouldCloseAWindowWhoseOccasionsAllWaitedLongEnough() {
        var waiting = waiting(PUSH, clock.instant());
        clock.advance(Duration.ofMinutes(30));
        assertThat(events.windowCloses(ScmItemEvents.PULL_REQUEST, List.of(waiting)))
                .isEqualTo(clock.instant());
    }

    @Test
    void shouldGiveAnOccasionThatWaitedForAnotherReasonAFullWindowWhenItRejoins() {
        var refused = new ItemEventService.Open(
                UUID.randomUUID(),
                PUSH,
                "v",
                ItemEventState.WAITING,
                ReviewRequestReason.BUDGET_EXHAUSTED,
                clock.instant(),
                clock.instant());
        clock.advance(Duration.ofHours(1));
        assertThat(events.windowCloses(ScmItemEvents.PULL_REQUEST, List.of(refused, recorded(PUSH))))
                .isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));
    }

    private ItemEventService.Open recorded(ItemEventName name) {
        return new ItemEventService.Open(
                UUID.randomUUID(), name, "v", ItemEventState.RECORDED, null, clock.instant(), clock.instant());
    }

    private static ItemEventService.Open waiting(ItemEventName name, Instant since) {
        return new ItemEventService.Open(
                UUID.randomUUID(), name, "v", ItemEventState.WAITING, ReviewRequestReason.QUIET_WINDOW, since, since);
    }
}
