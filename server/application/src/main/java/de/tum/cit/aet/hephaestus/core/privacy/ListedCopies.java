package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The copies outside Hephaestus that an erasure lists. */
final class ListedCopies {
    private ListedCopies() {}

    /**
     * Every copy outside Hephaestus, with who acts on it. The replies that the selection froze for deletion come from
     * their own store.
     */
    static List<ListedCopy> listed(
            PersonDataRegistry registry,
            PersonDataReplyDeletions replies,
            Map<String, PersonDataSelection> selected,
            @Nullable UUID request) {
        return replies.listed(deliveries(registry, selected), selected.get(SlackReplyDeletion.STORE), request);
    }

    private static List<PersonDataContributor.ExternalDelivery> deliveries(
            PersonDataRegistry registry, Map<String, PersonDataSelection> selected) {
        // A preview that an earlier release made has no selection for a store added since. It still opens, and its
        // erasure is refused because its stores differ from the inventory.
        return registry.stores().stream()
                .filter(s -> selected.containsKey(s.store()))
                .flatMap(s -> s.externalDeliveries(Objects.requireNonNull(selected.get(s.store()))).stream())
                .distinct()
                .toList();
    }
}
