package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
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

    private Optional<ItemEventName> event(Observed source, ItemKind kind) {
        var fact = source.event();
        if (fact.version().isEmpty()) return Optional.empty();
        List<String> names = switch (fact.kind()) {
            case OPENED -> List.of("opened");
            case READY -> List.of("ready");
            case VERSION -> List.of("synchronized", "updated", "edited");
            default -> List.of();
        };
        var descriptor = descriptors.descriptorFor(kind).orElse(null);
        if (descriptor == null || !descriptor.reviewable()) return Optional.empty();
        return names.stream()
                .map(name -> new ItemEventName(kind.value() + "." + name))
                .filter(name -> descriptor.events().stream()
                        .anyMatch(event ->
                                event.name().equals(name) && event.trigger() == ItemEventDefinition.Trigger.PROVIDER))
                .findFirst();
    }

    public boolean enabled(Observed source, ItemKind kind) {
        return !source.event().state().equals("draft")
                && event(source, kind).isPresent()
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
        items.recordObservation(
                cause.receiver(),
                new ItemEventInput(
                        cause.receiver().workspaceId(),
                        item,
                        event(source, kind).orElseThrow(),
                        fact.version().orElseThrow(),
                        null,
                        fact.occurredAt().orElse(cause.at()),
                        source.delivery().isPresent() ? FoundBy.WEBHOOK : FoundBy.SYNC,
                        null,
                        null,
                        null,
                        cause.id(),
                        null));
    }
}
