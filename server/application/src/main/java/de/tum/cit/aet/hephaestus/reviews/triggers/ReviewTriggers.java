package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Observed;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.OccasionKind;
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
    private final IntegrationManifestRegistry manifests;
    private final ItemIndexService items;
    private final ReviewPermission permission;

    private Optional<EventType> event(Observed source, ItemKind kind) {
        var fact = source.event();
        return Optional.of(fact.type())
                .filter(type -> descriptors
                        .descriptorFor(kind)
                        .filter(ItemDescriptor::reviewable)
                        .isPresent())
                .filter(type -> reported(kind, type))
                .filter(type -> OccasionKind.ends(type) || fact.version().isPresent());
    }

    private boolean reported(ItemKind kind, EventType name) {
        return manifests
                .kind(kind)
                .map(declared -> declared.events().get(name))
                .filter(use -> !use.byClock())
                .isPresent();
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
        if (!reported(event.item().kind(), event.name()))
            throw new IllegalArgumentException("The item has no such provider event");
        items.recordObservation(event);
    }
}
