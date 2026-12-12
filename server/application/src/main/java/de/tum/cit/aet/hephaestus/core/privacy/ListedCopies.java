package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ExternalRemoval;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ExternalRemovals;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.SlackReplyDeletion;
import java.util.ArrayList;
import java.util.HashMap;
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
            @Nullable UUID request,
            @Nullable PersonScope scope) {
        var copies = new ArrayList<>(
                replies.listed(deliveries(registry, selected), selected.get(SlackReplyDeletion.STORE), request));
        // The copies that a store removes itself exist only on a request's record; a preview has none.
        if (request != null) copies.addAll(replies.listedRemovals(request, live(registry, selected, scope)));
        return copies;
    }

    /** How each store's removals stand now, so a listing shows a removal that ended late without writing it. */
    private static Map<UUID, ExternalRemoval> live(
            PersonDataRegistry registry, Map<String, PersonDataSelection> selected, @Nullable PersonScope scope) {
        if (scope == null) return Map.of();
        var live = new HashMap<UUID, ExternalRemoval>();
        for (var store : registry.stores())
            if (store instanceof ExternalRemovals source && selected.containsKey(store.store()))
                for (var removal : source.externalRemovals(Objects.requireNonNull(selected.get(store.store())), scope))
                    live.put(removal.removalId(), removal);
        return live;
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
