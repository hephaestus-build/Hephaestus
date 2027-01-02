package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition.Signal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPermission;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class ReviewTriggers {
    private final WorkspaceQueries workspaces;
    private final ItemDescriptorRegistry descriptors;
    private final ItemIndexService items;
    private final ReviewPermission permission;

    private Optional<ItemEventName> event(Observed source, ItemKind kind) {
        var fact = source.event();
        Signal signal = switch (fact.kind()) {
            case OPENED -> Signal.OPENED;
            case READY -> Signal.READY;
            case VERSION -> Signal.VERSION;
            case STATE ->
                switch (fact.state()) {
                    case "closed" -> Signal.CLOSED;
                    case "merged" -> Signal.MERGED;
                    case "archived" -> Signal.ARCHIVED;
                    default -> Signal.OTHER;
                };
            default -> Signal.OTHER;
        };
        if (signal == Signal.OTHER || (!signal.terminal() && fact.version().isEmpty())) return Optional.empty();
        return descriptors
                .descriptorFor(kind)
                .filter(descriptor -> descriptor.reviewable())
                .flatMap(descriptor -> descriptor.events().stream()
                        .filter(event ->
                                event.trigger() == ItemEventDefinition.Trigger.PROVIDER && event.signal() == signal)
                        .map(ItemEventDefinition::name)
                        .findFirst());
    }

    public boolean enabled(Observed source, ItemKind kind) {
        return !source.event().state().equals("draft")
                && event(source, kind).isPresent()
                && permission.enabled()
                && workspaces
                        .findById(source.cause().receiver().workspaceId())
                        .filter(w -> w.active()
                                && w.features().practicesEnabled()
                                && w.features().eventReviewsEnabled())
                        .isPresent();
    }

    /** ItemEventRecorded goes through the same admission and quiet window as a sync. */
    public void record(Observed source, long item, ItemKind kind) {
        var cause = source.cause();
        var fact = source.event();
        var receiver = cause.receiver();
        event(source, kind)
                .ifPresent(name -> record(new ProviderOccasion(
                        new ItemRef(receiver.workspaceId(), item, kind, receiver.connectionId()),
                        name,
                        fact.version().orElse(null),
                        fact.occurredAt().orElse(null),
                        source.delivery().isPresent() ? FoundBy.WEBHOOK : FoundBy.SYNC,
                        null,
                        null,
                        null)));
    }

    /** Runs synchronously while the importer holds the selected connection and generation. */
    @EventListener
    public void record(ProviderOccasion event) {
        var descriptor = descriptors.descriptorFor(event.item().kind()).orElseThrow();
        if (descriptor.events().stream()
                .noneMatch(entry ->
                        entry.name().equals(event.name()) && entry.trigger() == ItemEventDefinition.Trigger.PROVIDER))
            throw new IllegalArgumentException("The item has no such provider event");
        items.recordObservation(descriptor, event);
    }
}
