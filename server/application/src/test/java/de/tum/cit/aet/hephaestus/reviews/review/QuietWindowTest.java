package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.events.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.IssueItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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

class QuietWindowTest extends BaseUnitTest {
    private static final ItemEventName PUSH = ScmItemEvents.PULL_REQUEST_SYNCHRONIZED;

    private final MutableClock clock = MutableClock.atFixedInstant();
    private final ReviewWindows windows = new ReviewWindows(
            clock,
            new Binder(new MapConfigurationPropertySource())
                    .bindOrCreate("hephaestus.item-event-ledger", ItemEventLedgerProperties.class),
            new ItemDescriptorRegistry(
                    List.of(new PullRequestItemDescriptor(), new IssueItemDescriptor(), new ThreadItemDescriptor())));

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
        var occasions = new ArrayList<ReviewOccasions.Open>();
        for (int minute = 0; minute < capMinutes; minute += gapMinutes) {
            occasions.add(recorded(name));
            assertThat(windows.windowCloses(kind, occasions))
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
        assertThat(windows.windowCloses(ScmItemEvents.PULL_REQUEST, List.of(waiting)))
                .isEqualTo(clock.instant());
    }

    @Test
    void shouldGiveAnOccasionThatWaitedForAnotherReasonAFullWindowWhenItRejoins() {
        var refused = new ReviewOccasions.Open(
                UUID.randomUUID(),
                PUSH,
                "v",
                ItemEventState.WAITING,
                ReviewRequestReason.BUDGET_EXHAUSTED,
                clock.instant(),
                clock.instant());
        clock.advance(Duration.ofHours(1));
        assertThat(windows.windowCloses(ScmItemEvents.PULL_REQUEST, List.of(refused, recorded(PUSH))))
                .isEqualTo(clock.instant().plus(Duration.ofMinutes(30)));
    }

    @Test
    void shouldOfferAWindowTogetherAndAMergeAlone() {
        var opened = waiting(ScmItemEvents.PULL_REQUEST_OPENED, clock.instant());
        var pushed = recorded(PUSH);
        var merged = waiting(ScmItemEvents.PULL_REQUEST_MERGED, clock.instant());
        var open = List.of(opened, pushed, merged);

        assertThat(windows.offered(ScmItemEvents.PULL_REQUEST, open, pushed.id()))
                .containsExactly(opened, pushed);
        assertThat(windows.offered(ScmItemEvents.PULL_REQUEST, open, merged.id()))
                .containsExactly(merged);
        assertThat(windows.offered(ScmItemEvents.PULL_REQUEST, open, UUID.randomUUID()))
                .isEmpty();
    }

    private ReviewOccasions.Open recorded(ItemEventName name) {
        return new ReviewOccasions.Open(
                UUID.randomUUID(), name, "v", ItemEventState.RECORDED, null, clock.instant(), clock.instant());
    }

    private static ReviewOccasions.Open waiting(ItemEventName name, Instant since) {
        return new ReviewOccasions.Open(
                UUID.randomUUID(), name, "v", ItemEventState.WAITING, ReviewRequestReason.QUIET_WINDOW, since, since);
    }
}
