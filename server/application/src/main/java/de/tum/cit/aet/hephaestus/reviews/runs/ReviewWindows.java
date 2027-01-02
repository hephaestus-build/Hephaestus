package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventTiming;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasions.Open;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ReviewWindows {
    private final Clock clock;
    private final ItemEventTiming properties;
    private final ItemDescriptorRegistry itemOptions;

    public List<String> terminalNames(ItemKind kind) {
        return itemOptions.descriptorFor(kind).stream()
                .flatMap(descriptor -> descriptor.events().stream())
                .filter(event -> event.signal().terminal())
                .map(event -> event.name().value())
                .toList();
    }

    /** Whether an occasion of this name joins the item's quiet window. Every other occasion is decided alone. */
    public boolean joins(ItemKind kind, ItemEventName name) {
        return itemOptions.occasion(kind, name).joinsWindow();
    }

    /** The open occasions that an offer of this event decides together. It is empty when the event is not open. */
    public List<Open> offered(ItemKind kind, List<Open> open, UUID eventId) {
        var offered = open.stream().filter(event -> event.id().equals(eventId)).toList();
        if (offered.isEmpty() || !joins(kind, offered.getFirst().name())) return offered;
        return open.stream().filter(event -> joins(kind, event.name())).toList();
    }

    /**
     * When the quiet window of these occasions closes: one window after the newest joined, and at most one cap after
     * the first joined. An occasion joins when it first waits in the window; one recorded or waiting for another reason
     * joins now.
     */
    public Instant windowCloses(ItemKind kind, List<Open> window) {
        Instant now = clock.instant();
        Instant first = now;
        Instant last = null;
        for (var event : window) {
            Instant joined = inWindow(event) ? event.decidedAt() : now;
            if (joined.isBefore(first)) first = joined;
            if (last == null || joined.isAfter(last)) last = joined;
        }
        if (last == null) return now;
        var closes = last.plus(quietWindow(kind));
        var cap = first.plus(quietWindowCap(kind));
        return closes.isBefore(cap) ? closes : cap;
    }

    private static boolean inWindow(Open event) {
        return event.state() == ItemEventState.WAITING
                && (event.reason() == ReviewRequestReason.QUIET_WINDOW
                        || event.reason() == ReviewRequestReason.REVIEW_IN_PROGRESS);
    }

    /** How long a quiet window stays open after its newest occasion. */
    public Duration quietWindow(ItemKind kind) {
        return properties.quietWindowFor(kind);
    }

    /** The longest an item's quiet window stays open, counted from its first occasion. */
    public Duration quietWindowCap(ItemKind kind) {
        return properties.quietWindowCapFor(kind);
    }
}
