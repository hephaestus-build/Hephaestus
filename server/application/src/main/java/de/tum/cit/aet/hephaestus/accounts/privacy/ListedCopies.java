package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemoval;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The copies outside Hephaestus that an erasure lists. */
final class ListedCopies {
    private static final Logger log = LoggerFactory.getLogger(ListedCopies.class);

    private ListedCopies() {}

    /**
     * Every copy outside Hephaestus, with who acts on it. The replies that the selection froze for deletion come from
     * their own store.
     *
     * @throws PersonDataCopyUnresolved when a copy's provider write is unresolved: an admission stops on it
     */
    static List<ListedCopy> listed(
            PersonDataRegistry registry,
            PersonDataReplyDeletions replies,
            Map<String, PersonDataSelection> selected,
            @Nullable UUID request,
            @Nullable PersonScope scope) {
        return listed(registry, replies, selected, request, scope, false);
    }

    /**
     * The copies that a preview or a request page shows. A copy whose provider write is unresolved is listed for the
     * administrator by the text that names it and its delivery check, so the page opens while the erasure waits for it.
     */
    static List<ListedCopy> shown(
            PersonDataRegistry registry,
            PersonDataReplyDeletions replies,
            Map<String, PersonDataSelection> selected,
            @Nullable UUID request,
            @Nullable PersonScope scope) {
        return listed(registry, replies, selected, request, scope, true);
    }

    /** @param listUnresolved whether an unresolved copy is listed, as in {@link #shown}, instead of refusing */
    static List<ListedCopy> listed(
            PersonDataRegistry registry,
            PersonDataReplyDeletions replies,
            Map<String, PersonDataSelection> selected,
            @Nullable UUID request,
            @Nullable PersonScope scope,
            boolean listUnresolved) {
        var copies = new ArrayList<>(replies.listed(
                deliveries(registry, selected, listUnresolved), selected.get(SlackReplyDeletion.STORE), request));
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
            PersonDataRegistry registry, Map<String, PersonDataSelection> selected, boolean listUnresolved) {
        // A preview that an earlier release made has no selection for a store added since. It still opens, and its
        // erasure is refused because its stores differ from the inventory.
        return registry.stores().stream()
                .filter(s -> selected.containsKey(s.store()))
                .flatMap(s -> deliveries(s, Objects.requireNonNull(selected.get(s.store())), listUnresolved).stream())
                .distinct()
                .toList();
    }

    private static List<PersonDataContributor.ExternalDelivery> deliveries(
            PersonDataContributor store, PersonDataSelection selection, boolean listUnresolved) {
        try {
            return store.externalDeliveries(selection);
        } catch (PersonDataCopyUnresolved unresolved) {
            if (!listUnresolved) throw unresolved;
            return unresolved.copies();
        }
    }

    /**
     * Records an erasure that stopped for a copy whose provider write is unresolved. The refusal names the copy and its
     * delivery check, for the administrator only.
     */
    static void stopped(MeterRegistry meters, UUID request, PersonDataCopyUnresolved unresolved) {
        meters.counter(CoreMetrics.PERSON_DATA_ERASURE_FAILURES).increment();
        log.atError()
                .addKeyValue("event.name", "person_data.erasure.failed")
                .addKeyValue("person_data.request.id", request)
                .addKeyValue("person_data.refusal", unresolved.getReason())
                .addKeyValue("error.type", unresolved.getClass().getName())
                .addKeyValue("person_data.failure_recorded", true)
                .log("Person data erasure stopped; an instance admin must resume it");
    }
}
