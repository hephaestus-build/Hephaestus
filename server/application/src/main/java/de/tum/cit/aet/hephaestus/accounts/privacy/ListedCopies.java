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
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** The copies outside Hephaestus that an erasure lists. */
final class ListedCopies {
    private static final Logger log = LoggerFactory.getLogger(ListedCopies.class);

    private ListedCopies() {}

    /**
     * Every copy outside Hephaestus, with who acts on it. The replies that the selection froze for deletion come from
     * their own store.
     *
     * @throws PersonDataCopyUnresolved when a copy's provider write is unresolved and can still settle: the erasure
     *     waits for it. A copy whose settled answer was deleted is left out instead, as {@link #withAnswer} says
     */
    static List<ListedCopy> listed(
            PersonDataRegistry registry,
            PersonDataReplyDeletions replies,
            Map<String, PersonDataSelection> selected,
            @Nullable UUID request,
            @Nullable PersonScope scope) {
        return listed(registry, replies, selected, request, scope, refusal -> {
            if (refusal.settles()) throw refusal;
            return withAnswer(refusal);
        });
    }

    /**
     * The copies of a store that refuses, without each one whose settled answer was deleted, for example by another
     * person's erasure. While the answer was there, the listing named its Slack reply. Now nothing can name the reply
     * or settle the copy, so a stop would give the administrator nothing to do and no Resume could end it.
     */
    private static List<PersonDataContributor.ExternalDelivery> withAnswer(PersonDataCopyUnresolved refusal) {
        return refusal.copies().stream()
                .filter(copy -> !refusal.withoutAnswer().contains(copy))
                .toList();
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
        return listed(registry, replies, selected, request, scope, PersonDataCopyUnresolved::copies);
    }

    /**
     * The copies that an admission lists for the administrator, as the request records them. Each later listing reads
     * what the rows say then, so only this record tells what the administrator confirmed (#6793). A Resume records its
     * own list ({@link PersonDataService#rebuildStopped}).
     */
    static String record(
            ObjectMapper mapper,
            PersonDataRegistry registry,
            PersonDataReplyDeletions replies,
            Map<String, PersonDataSelection> selected) {
        return mapper.writeValueAsString(
                PersonDataService.Snapshot.deliveries(shown(registry, replies, selected, null, null)));
    }

    /**
     * The copies for the administrator that a confirmation covers, read before a pass selects the person's data again:
     * the recorded ones. A request that an earlier release admitted has no record. It then stops once for every copy
     * listed now, also for one that was confirmed: the administrator confirms again, and no copy is passed over.
     *
     * <p>A request that selected again before has no record either. It went on because a confirmation covered every copy,
     * so those that its frozen rows list now count as confirmed. A line of unconfirmed answers counts only as the reply
     * store froze it: the rows also give the line of a send that ended since, and once the new selection freezes that
     * line, the reply step does not find it new.
     */
    static List<PersonDataContributor.ExternalDelivery> confirmed(
            ObjectMapper mapper,
            PersonDataRegistry registry,
            PersonDataReplyDeletions replies,
            Map<String, PersonDataSelection> frozen,
            PersonDataRequest request,
            PersonScope scope) {
        if (request.getSelectedAgainAt() == null)
            return Objects.requireNonNullElse(recorded(mapper, request), List.of());
        var lines = frozenLines(frozen);
        return PersonDataService.Snapshot.deliveries(
                        listed(registry, replies, frozen, request.getId(), scope, ListedCopies::withAnswer))
                .stream()
                .filter(copy -> SlackReplyDeletion.unconfirmedDm(copy.locator()) == null || lines.contains(copy))
                .toList();
    }

    /**
     * The copies of the rebuilt selection that are new for a request without a record: each one that the frozen rows
     * did not list, and each line of unconfirmed answers that only the rebuilt rows of the reply store hold. The frozen
     * rows of other stores give such a line too, as it is now, so they do not say that an earlier listing had it.
     */
    static List<PersonDataContributor.ExternalDelivery> added(
            List<PersonDataContributor.ExternalDelivery> shown,
            Map<String, PersonDataSelection> frozen,
            List<PersonDataContributor.ExternalDelivery> listed,
            Map<String, PersonDataSelection> rebuilt) {
        var earlier = frozenLines(frozen);
        var now = frozenLines(rebuilt);
        return listed.stream()
                .filter(copy -> !shown.contains(copy) || (now.contains(copy) && !earlier.contains(copy)))
                .toList();
    }

    /** The lines of unconfirmed answers that the reply store froze. It selects none while Slack is off on this server. */
    private static Set<PersonDataContributor.ExternalDelivery> frozenLines(Map<String, PersonDataSelection> selected) {
        var replies = selected.get(SlackReplyDeletion.STORE);
        if (replies == null) return Set.of();
        return replies.rows().stream()
                .filter(row -> SlackReplyRows.unconfirmedDm(row) != null)
                .map(row -> new PersonDataContributor.ExternalDelivery(
                        Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id"))),
                        SlackReplyRows.locator(row)))
                .collect(Collectors.toSet());
    }

    /**
     * The copies for the administrator that the new selection lists and {@code confirmed} lacks: a new copy, a selected
     * copy that was posted since a record, and a line of unconfirmed answers that is new or counts more answers. A copy
     * whose provider write is unresolved is one of them.
     *
     * <p>A reply that Hephaestus deletes itself is not. Neither is a copy that {@link #withAnswer} leaves out.
     *
     * <p>Once the reply step has passed, a line of unconfirmed answers is not one either, as in a pass: that step waited for
     * every send and for the administrator, and a later step can have dropped the proof that Slack refused an answer. Only
     * a request from before an upgrade can have passed it before this selection.
     */
    static List<PersonDataContributor.ExternalDelivery> unconfirmed(
            ObjectMapper mapper,
            PersonDataRegistry registry,
            PersonDataReplyDeletions replies,
            List<PersonDataContributor.ExternalDelivery> confirmed,
            Map<String, PersonDataSelection> selected,
            PersonDataRequest request,
            PersonScope scope) {
        var now = listed(registry, replies, selected, request.getId(), scope, ListedCopies::withAnswer);
        var replyRows = selected.get(SlackReplyDeletion.STORE);
        // The rebuild takes the receipt of a step whose selection grew, and then names the added rows as unerased.
        boolean repliesPassed =
                PersonDataStoreReceipt.read(mapper, request.getCompletedJson()).containsKey(SlackReplyDeletion.STORE)
                        || (replyRows != null && !replyRows.unerased().isEmpty());
        return PersonDataService.Snapshot.deliveries(now).stream()
                .filter(copy -> !confirmed.contains(copy))
                .filter(copy -> !repliesPassed || SlackReplyDeletion.unconfirmedDm(copy.locator()) == null)
                .toList();
    }

    /** The recorded copies, or null when the request has no record. */
    static @Nullable List<PersonDataContributor.ExternalDelivery> recorded(
            ObjectMapper mapper, PersonDataRequest request) {
        String json = request.getListedCopiesJson();
        return json == null ? null : mapper.readValue(json, new TypeReference<>() {});
    }

    /** @param unresolved the copies of a store that refuses because the provider write of one is unresolved */
    private static List<ListedCopy> listed(
            PersonDataRegistry registry,
            PersonDataReplyDeletions replies,
            Map<String, PersonDataSelection> selected,
            @Nullable UUID request,
            @Nullable PersonScope scope,
            Function<PersonDataCopyUnresolved, List<PersonDataContributor.ExternalDelivery>> unresolved) {
        var copies = new ArrayList<>(replies.listed(
                deliveries(registry, selected, unresolved), selected.get(SlackReplyDeletion.STORE), request));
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
            PersonDataRegistry registry,
            Map<String, PersonDataSelection> selected,
            Function<PersonDataCopyUnresolved, List<PersonDataContributor.ExternalDelivery>> unresolved) {
        // A preview that an earlier release made has no selection for a store added since. It still opens, and its
        // erasure is refused because its stores differ from the inventory.
        return registry.stores().stream()
                .filter(s -> selected.containsKey(s.store()))
                .flatMap(s -> deliveries(s, Objects.requireNonNull(selected.get(s.store())), unresolved).stream())
                .distinct()
                .toList();
    }

    private static List<PersonDataContributor.ExternalDelivery> deliveries(
            PersonDataContributor store,
            PersonDataSelection selection,
            Function<PersonDataCopyUnresolved, List<PersonDataContributor.ExternalDelivery>> unresolved) {
        try {
            return store.externalDeliveries(selection);
        } catch (PersonDataCopyUnresolved refusal) {
            return unresolved.apply(refusal);
        }
    }

    /**
     * Records an erasure that stopped for a copy whose provider write is unresolved. The refusal names the copy and its
     * delivery check, for the administrator only. The check of each copy starts when the caller's transaction ends.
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
        unresolved.startChecks();
    }
}
