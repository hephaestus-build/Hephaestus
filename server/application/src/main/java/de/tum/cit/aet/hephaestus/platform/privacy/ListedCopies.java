package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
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
    static Listing listed(PersonDataRegistry registry, Map<String, PersonDataSelection> selected) {
        return listed(registry, selected, refusal -> {
            if (refusal.settles()) throw refusal;
            return withAnswer(refusal);
        });
    }

    /**
     * The copies of a store that refuses, without each one whose settled answer was deleted, for example by another
     * person's erasure. While the answer was there, the listing named its Slack reply. Now nothing can name the reply
     * or settle the copy, so a stop would give the administrator nothing to do and no Resume could end it.
     */
    private static List<ExternalDelivery> withAnswer(PersonDataCopyUnresolved refusal) {
        return refusal.copies().stream()
                .filter(copy -> !refusal.withoutAnswer().contains(copy))
                .toList();
    }

    /**
     * The copies that a preview or a request page shows. A copy whose provider write is unresolved is listed for the
     * administrator by the text that names it and its delivery check, so the page opens while the erasure waits for it.
     */
    static List<ListedCopy> shown(PersonDataRegistry registry, Map<String, PersonDataSelection> selected) {
        return listed(registry, selected, PersonDataCopyUnresolved::copies).copies();
    }

    /**
     * The copies that an admission lists for the administrator, as the request records them. Each later listing reads
     * what the rows say then, so only this record tells what the administrator confirmed (#6793). A Resume records its
     * own list ({@link PersonDataService#rebuildStopped}).
     */
    static String record(ObjectMapper mapper, PersonDataRegistry registry, Map<String, PersonDataSelection> selected) {
        return mapper.writeValueAsString(PersonDataService.Snapshot.deliveries(shown(registry, selected)));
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
    static List<ExternalDelivery> confirmed(
            ObjectMapper mapper,
            PersonDataRegistry registry,
            Map<String, PersonDataSelection> frozen,
            PersonDataRequest request) {
        if (request.getSelectedAgainAt() == null)
            return Objects.requireNonNullElse(recorded(mapper, request), List.of());
        var lines = frozenLines(frozen);
        return PersonDataService.Snapshot.deliveries(
                        listed(registry, frozen, ListedCopies::withAnswer).copies())
                .stream()
                .filter(copy -> SlackReplyDeletion.unconfirmedDm(copy.locator()) == null || lines.contains(copy))
                .toList();
    }

    /**
     * The copies of the rebuilt selection that are new for a request without a record: each one that the frozen rows
     * did not list, and each line of unconfirmed answers that only the rebuilt rows of the reply store hold. The frozen
     * rows of other stores give such a line too, as it is now, so they do not say that an earlier listing had it.
     */
    static List<ExternalDelivery> added(
            List<ExternalDelivery> shown,
            Map<String, PersonDataSelection> frozen,
            List<ExternalDelivery> listed,
            Map<String, PersonDataSelection> rebuilt) {
        var earlier = frozenLines(frozen);
        var now = frozenLines(rebuilt);
        return listed.stream()
                .filter(copy -> !shown.contains(copy) || (now.contains(copy) && !earlier.contains(copy)))
                .toList();
    }

    /** The lines of unconfirmed answers that the reply store froze. */
    private static Set<ExternalDelivery> frozenLines(Map<String, PersonDataSelection> selected) {
        var replies = selected.get(SlackReplyDeletion.STORE);
        if (replies == null) return Set.of();
        return replies.rows().stream()
                .filter(row -> SlackReplyRows.unconfirmedDm(row) != null)
                .map(SlackReplyRows::delivery)
                .collect(Collectors.toSet());
    }

    /**
     * The places that appeared after the confirmation and that no administrator answered yet: those of {@code request},
     * and those of each row in {@code now} that {@code before} does not hold. The erasure goes on, and asks about them
     * at its end.
     *
     * <p>A comment that is still being sent has no place yet. Its row changes with the receipt, so the step finds it
     * then. No receipt can come during a recovery, so {@link #confirmedAfterRebuild} stops for it.
     *
     * @return the record for the request, or null when there is no such place
     */
    static @Nullable String late(
            ObjectMapper mapper,
            PersonDataRegistry registry,
            PersonDataRequest request,
            Map<String, PersonDataSelection> before,
            Map<String, PersonDataSelection> now) {
        var late = new LinkedHashSet<>(late(mapper, request));
        for (var store : registry.stores()) {
            var current = now.get(store.store());
            if (!store.policy().latePlaces() || current == null) continue;
            var earlier = before.get(store.store());
            for (var row : without(current.rows(), earlier == null ? List.of() : earlier.rows()))
                late.addAll(deliveries(store, new PersonDataSelection(List.of(row)), _ -> List.of()));
        }
        return late.isEmpty() ? null : mapper.writeValueAsString(late);
    }

    /**
     * The places that {@code request} keeps for its end, and these of the reply store. The line of a DM's unconfirmed
     * answers takes the place of the DM's earlier one, because it counts the same answers again.
     */
    static @Nullable String withReplies(
            ObjectMapper mapper, PersonDataRequest request, List<PersonDataSelection.RowKey> rows) {
        var dms = rows.stream()
                .map(row -> dm(SlackReplyRows.delivery(row)))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var late = late(mapper, request).stream()
                .filter(place -> !dms.contains(dm(place)))
                .collect(Collectors.toCollection(LinkedHashSet::new));
        rows.forEach(row -> late.add(SlackReplyRows.delivery(row)));
        return late.isEmpty() ? null : mapper.writeValueAsString(late);
    }

    /** The DM whose unconfirmed answers this place stands for, or null when it stands for none. */
    private static @Nullable ExternalDelivery dm(ExternalDelivery place) {
        String dm = SlackReplyDeletion.unconfirmedDm(place.locator());
        return dm == null ? null : new ExternalDelivery(place.workspaceId(), dm);
    }

    /** The places that {@code request} keeps for its end. */
    static List<ExternalDelivery> late(ObjectMapper mapper, PersonDataRequest request) {
        String json = request.getListedCopiesJson();
        return json == null || request.getSelectedAgainAt() == null
                ? List.of()
                : mapper.readValue(json, new TypeReference<>() {});
    }

    /** The Slack places among these, each with the proof that a decision about it has. */
    static Map<ExternalDelivery, String> replyProofs(List<ExternalDelivery> places) {
        return places.stream()
                .filter(ListedCopies::isReply)
                .distinct()
                .collect(Collectors.toMap(
                        Function.identity(),
                        place -> PersonDataReplyDeletions.reviewedReply(place.workspaceId(), place.locator())));
    }

    private static boolean isReply(ExternalDelivery place) {
        return SlackReplyDeletion.namesMessage(place.locator()) || SlackReplyDeletion.listsUnconfirmed(place.locator());
    }

    static List<PersonDataSelection.RowKey> without(
            List<PersonDataSelection.RowKey> rows, List<PersonDataSelection.RowKey> known) {
        var before = Set.copyOf(known);
        return rows.stream().filter(row -> !before.contains(row)).toList();
    }

    /**
     * Whether the decisions still cover the new selection. Check for a new copy, a selected
     * copy that was posted since a record, and a line of unconfirmed answers that is new or counts more answers. A copy
     * whose provider write is unresolved is one of them.
     *
     * <p>A reply that Hephaestus deletes itself is not. Neither is a copy that {@link #withAnswer} leaves out. Outside a
     * recovery, a store with {@link PersonDataContributor#latePlaces()} does not count either: {@link #late} keeps its new
     * places.
     */
    static boolean confirmedAfterRebuild(
            ObjectMapper mapper,
            PersonDataRegistry registry,
            List<ExternalDelivery> confirmed,
            Map<String, PersonDataSelection> frozen,
            Map<String, PersonDataSelection> selected,
            PersonDataRequest request,
            @Nullable Set<String> reviewedInRecovery) {
        var now = listed(registry, selected, ListedCopies::withAnswer);
        if (reviewedInRecovery == null) now = now.withoutLatePlaces(registry);
        if (now.deliveries().isEmpty()) return true;
        var earlier = now.proofs(mapper, frozen);
        var current = now.proofs(mapper, selected);
        return now.deliveries().stream()
                .allMatch(copy -> (confirmed.contains(copy) && Objects.equals(earlier.get(copy), current.get(copy)))
                        || (reviewedInRecovery != null
                                && reviewedInRecovery.contains(Objects.requireNonNull(current.get(copy)))));
    }

    /**
     * A work URL can name several comments. Bind the decision to the rows and inspection revision of each
     * store that supplied the locator. A change to that store can require a second review. Use sorted keys so
     * neither database order nor JSON object order can change the proof. Only the digests leave the request.
     */
    record Listing(List<ListedCopy> copies, Map<ExternalDelivery, List<String>> sources) {
        List<ExternalDelivery> deliveries() {
            return PersonDataService.Snapshot.deliveries(copies);
        }

        /** Without the copies that only stores with late places name, and without these stores in the other proofs. */
        private Listing withoutLatePlaces(PersonDataRegistry registry) {
            var late = registry.stores().stream()
                    .filter(store -> store.policy().latePlaces())
                    .map(PersonDataRegistry.Store::store)
                    .collect(Collectors.toSet());
            var others = new LinkedHashMap<ExternalDelivery, List<String>>();
            sources.forEach((copy, stores) -> others.put(
                    copy, stores.stream().filter(store -> !late.contains(store)).toList()));
            return new Listing(
                    copies.stream()
                            .filter(copy -> {
                                var stores = others.get(new ExternalDelivery(copy.workspaceId(), copy.locator()));
                                return stores == null || !stores.isEmpty();
                            })
                            .toList(),
                    others);
        }

        Map<ExternalDelivery, String> proofs(ObjectMapper mapper, Map<String, PersonDataSelection> selected) {
            Map<String, String> versions = new HashMap<>();
            Map<ExternalDelivery, String> proofs = new LinkedHashMap<>();
            for (var copy : deliveries()) {
                if (isReply(copy)) {
                    proofs.put(copy, PersonDataReplyDeletions.reviewedReply(copy.workspaceId(), copy.locator()));
                    continue;
                }
                var stores = Objects.requireNonNull(sources.get(copy));
                if (!selected.keySet().containsAll(stores)) continue;
                var revisions = stores.stream()
                        .distinct()
                        .sorted()
                        .map(store -> versions.computeIfAbsent(
                                store, key -> revision(mapper, key, Objects.requireNonNull(selected.get(key)))))
                        .toList();
                proofs.put(
                        copy,
                        PersonDataReplyDeletions.digest(
                                copy.workspaceId(),
                                "reviewed-copy-v1\n" + mapper.writeValueAsString(List.of(copy.locator(), revisions))));
            }
            return proofs;
        }

        private static String revision(ObjectMapper mapper, String store, PersonDataSelection selection) {
            var keys = selection.rows().stream()
                    .map(row -> mapper.writeValueAsString(new TreeMap<>(row.columns())))
                    .sorted()
                    .toList();
            return PersonDataReplyDeletions.digest(
                    0,
                    mapper.writeValueAsString(List.of(
                            store, keys, Objects.requireNonNullElse(selection.externalDeliveryRevision(), ""))));
        }
    }

    /** The copies that the last confirmation covers, or null when the request has no record of them. */
    static @Nullable List<ExternalDelivery> recorded(ObjectMapper mapper, PersonDataRequest request) {
        String json = request.getListedCopiesJson();
        return json == null || request.getSelectedAgainAt() != null
                ? null
                : mapper.readValue(json, new TypeReference<>() {});
    }

    /** @param unresolved the copies of a store that refuses because the provider write of one is unresolved */
    private static Listing listed(
            PersonDataRegistry registry,
            Map<String, PersonDataSelection> selected,
            Function<PersonDataCopyUnresolved, List<ExternalDelivery>> unresolved) {
        // Older previews have no selection for a new store. Keep the sources from the same read as the list.
        Map<ExternalDelivery, List<String>> sources = new LinkedHashMap<>();
        for (var store : registry.stores()) {
            var selection = selected.get(store.store());
            if (selection == null) continue;
            for (var copy : deliveries(store, selection, unresolved))
                sources.computeIfAbsent(copy, _ -> new ArrayList<>()).add(store.store());
        }
        return new Listing(withReplies(List.copyOf(sources.keySet()), selected.get(SlackReplyDeletion.STORE)), sources);
    }

    /**
     * The copies with who acts on each one. Hephaestus deletes a reply that the selection froze. Its own store lists it,
     * so another store's entry for the same message is left out. No delete reaches unconfirmed answers, so their line is
     * the administrator's. A frozen line stands for each other line of its DM that counts no more answers.
     */
    private static List<ListedCopy> withReplies(
            List<ExternalDelivery> deliveries, @Nullable PersonDataSelection frozen) {
        var replies = frozen == null
                ? Set.<ExternalDelivery>of()
                : frozen.rows().stream()
                        .map(SlackReplyRows::delivery)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
        var messages = replies.stream().map(ListedCopies::message).collect(Collectors.toUnmodifiableSet());
        var copies = new ArrayList<ListedCopy>();
        for (var copy : SlackReplyDeletion.grouped(deliveries))
            if (!messages.contains(message(copy)) && replies.stream().noneMatch(line -> covers(line, copy)))
                copies.add(new ListedCopy(copy.workspaceId(), copy.locator(), CopyHandler.ADMINISTRATOR));
        for (var reply : replies)
            copies.add(new ListedCopy(
                    reply.workspaceId(),
                    reply.locator(),
                    SlackReplyDeletion.namesMessage(reply.locator())
                            ? CopyHandler.HEPHAESTUS
                            : CopyHandler.ADMINISTRATOR));
        return copies;
    }

    /** Whether {@code line} stands for at least as many unconfirmed answers of the same DM as {@code other}. */
    private static boolean covers(ExternalDelivery line, ExternalDelivery other) {
        String dm = SlackReplyDeletion.unconfirmedDm(other.locator());
        return dm != null
                && line.workspaceId() == other.workspaceId()
                && dm.equals(SlackReplyDeletion.unconfirmedDm(line.locator()))
                && SlackReplyDeletion.unconfirmedCount(line.locator())
                        >= SlackReplyDeletion.unconfirmedCount(other.locator());
    }

    /** The message that a delivery names, whichever DM its locator names. */
    private static ExternalDelivery message(ExternalDelivery delivery) {
        return new ExternalDelivery(delivery.workspaceId(), SlackReplyDeletion.messageOf(delivery.locator()));
    }

    private static List<ExternalDelivery> deliveries(
            PersonDataRegistry.Store store,
            PersonDataSelection selection,
            Function<PersonDataCopyUnresolved, List<ExternalDelivery>> unresolved) {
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
