package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** The copies outside Hephaestus that an erasure lists. */
final class ListedCopies {
    private ListedCopies() {}

    /**
     * One place that a preview showed.
     *
     * @param rows the digest of the rows that name the place. Several comments can have the address of their work, so an
     *     answer covers a place only with the same rows
     */
    record Shown(long workspaceId, String locator, CopyHandler handler, String rows) {
        private ExternalDelivery place() {
            return new ExternalDelivery(workspaceId, locator);
        }
    }

    /** What a preview keeps of the places that it shows. */
    static String shown(ObjectMapper mapper, PersonDataRegistry registry, Map<String, PersonDataSelection> selected) {
        var rows = rows(mapper, registry, selected);
        return mapper.writeValueAsString(listed(registry, selected).copies().stream()
                .map(copy -> new Shown(
                        copy.workspaceId(),
                        copy.locator(),
                        copy.handler(),
                        rows.getOrDefault(new ExternalDelivery(copy.workspaceId(), copy.locator()), "")))
                .toList());
    }

    /** The places that the preview {@code request} showed. */
    static List<Shown> shown(ObjectMapper mapper, PersonDataRequest request) {
        String json = request.getListedCopiesJson();
        return json == null ? List.of() : mapper.readValue(json, new TypeReference<>() {});
    }

    /** The places for the administrator that the confirmation selects and that the preview did not show. */
    static List<ExternalDelivery> notShown(
            ObjectMapper mapper,
            PersonDataRegistry registry,
            List<Shown> shown,
            Map<String, PersonDataSelection> selected) {
        var rows = rows(mapper, registry, selected);
        return listed(registry, selected).deliveries().stream()
                .filter(place -> shown.stream()
                        .noneMatch(earlier -> covers(earlier.place(), place)
                                || (earlier.place().equals(place)
                                        && earlier.rows().equals(rows.getOrDefault(place, "")))))
                .toList();
    }

    /** The digest of the rows that name each place. */
    private static Map<ExternalDelivery, String> rows(
            ObjectMapper mapper, PersonDataRegistry registry, Map<String, PersonDataSelection> selected) {
        var rows = new HashMap<ExternalDelivery, List<String>>();
        for (var store : registry.stores()) {
            var selection = selected.get(store.store());
            if (selection == null || store.externalDeliveries(selection).isEmpty()) continue;
            for (var row : selection.rows())
                for (var place : store.externalDeliveries(new PersonDataSelection(List.of(row))))
                    rows.computeIfAbsent(place, _ -> new ArrayList<>())
                            .add(store.store() + mapper.writeValueAsString(new TreeMap<>(row.columns())));
        }
        return rows.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        named -> PersonDataReplyDeletions.digest(
                                named.getKey().workspaceId(),
                                mapper.writeValueAsString(
                                        named.getValue().stream().sorted().toList()))));
    }

    /**
     * The places for the administrator that {@code now} names and {@code before} does not. Hephaestus deletes its own
     * Slack replies, so only the line of a DM's unconfirmed answers counts. A comment that is still being sent has no
     * place yet: its row changes with the receipt.
     */
    static List<ExternalDelivery> appeared(
            PersonDataRegistry registry,
            Map<String, PersonDataSelection> before,
            Map<String, PersonDataSelection> now) {
        var places = new LinkedHashSet<ExternalDelivery>();
        var ownReply = amongReplies(replies(now.get(SlackReplyDeletion.STORE)));
        for (var store : registry.stores()) {
            var current = now.get(store.store());
            if (current == null) continue;
            var earlier = before.get(store.store());
            for (var row : without(current.rows(), earlier == null ? List.of() : earlier.rows())) {
                if (!store.store().equals(SlackReplyDeletion.STORE))
                    store.externalDeliveries(new PersonDataSelection(List.of(row))).stream()
                            .filter(ownReply.negate())
                            .forEach(places::add);
                else if (SlackReplyRows.unconfirmedDm(row) != null) places.add(SlackReplyRows.delivery(row));
            }
        }
        return List.copyOf(places);
    }

    /** The places of an admitted erasure that no administrator answered for yet. The erasure asks about them at its end. */
    static List<ExternalDelivery> unanswered(ObjectMapper mapper, PersonDataRequest request) {
        String json = request.getListedCopiesJson();
        return json == null ? List.of() : mapper.readValue(json, new TypeReference<>() {});
    }

    /** What {@code request} keeps once {@code more} places wait for an answer too. */
    static @Nullable String unanswered(ObjectMapper mapper, PersonDataRequest request, List<ExternalDelivery> more) {
        return record(mapper, join(unanswered(mapper, request), more));
    }

    /** The JSON of these places, or null when there is none. */
    static @Nullable String record(ObjectMapper mapper, List<ExternalDelivery> places) {
        return places.isEmpty() ? null : mapper.writeValueAsString(places);
    }

    /** The line of a DM's unconfirmed answers takes the place of the DM's earlier one: it counts the same answers again. */
    static List<ExternalDelivery> join(List<ExternalDelivery> places, List<ExternalDelivery> more) {
        var dms = more.stream().map(ListedCopies::dm).filter(Objects::nonNull).collect(Collectors.toSet());
        return Stream.concat(places.stream().filter(place -> !dms.contains(dm(place))), more.stream())
                .distinct()
                .toList();
    }

    /** The DM whose unconfirmed answers this place stands for, or null when it stands for none. */
    private static @Nullable ExternalDelivery dm(ExternalDelivery place) {
        String dm = SlackReplyDeletion.unconfirmedDm(place.locator());
        return dm == null ? null : new ExternalDelivery(place.workspaceId(), dm);
    }

    /** These places without each one that a replayed decision covers. */
    static List<ExternalDelivery> notReviewed(
            List<ExternalDelivery> places, Map<ExternalDelivery, String> proofs, Set<String> reviewed) {
        return places.stream()
                .filter(place -> !reviewed.contains(proofs.getOrDefault(place, "")))
                .toList();
    }

    /** The proof of a decision about each place that the selection names, and about the Slack places among {@code asked}. */
    static Map<ExternalDelivery, String> proofs(
            ObjectMapper mapper,
            PersonDataRegistry registry,
            Map<String, PersonDataSelection> selected,
            List<ExternalDelivery> asked) {
        var proofs = new LinkedHashMap<>(listed(registry, selected).proofs(mapper, selected));
        // No store lists a reply that Hephaestus could not delete, so the decision names it from the request.
        proofs.putAll(replyProofs(asked));
        return proofs;
    }

    /** The Slack places among these, each with the proof that a decision about it has. */
    private static Map<ExternalDelivery, String> replyProofs(List<ExternalDelivery> places) {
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
     * A work URL can name several comments. Bind the decision to the rows of each
     * store that supplied the locator. A change to that store can require a second review. Use sorted keys so
     * neither database order nor JSON object order can change the proof. Only the digests leave the request.
     */
    private record Listing(List<ListedCopy> copies, Map<ExternalDelivery, List<String>> sources) {
        List<ExternalDelivery> deliveries() {
            return PersonDataService.Snapshot.deliveries(copies);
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
                                "reviewed-copy-v2\n" + mapper.writeValueAsString(List.of(copy.locator(), revisions))));
            }
            return proofs;
        }

        private static String revision(ObjectMapper mapper, String store, PersonDataSelection selection) {
            var keys = selection.rows().stream()
                    .map(row -> mapper.writeValueAsString(new TreeMap<>(row.columns())))
                    .sorted()
                    .toList();
            return PersonDataReplyDeletions.digest(0, mapper.writeValueAsString(List.of(store, keys)));
        }
    }

    /**
     * Every copy outside Hephaestus, with who acts on it. The replies that the selection froze for deletion come from
     * their own store.
     */
    private static Listing listed(PersonDataRegistry registry, Map<String, PersonDataSelection> selected) {
        Map<ExternalDelivery, List<String>> sources = new LinkedHashMap<>();
        for (var store : registry.stores()) {
            var selection = selected.get(store.store());
            if (selection == null) continue;
            for (var copy : store.externalDeliveries(selection))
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
        var replies = replies(frozen);
        var ownReply = amongReplies(replies);
        var copies = new ArrayList<ListedCopy>();
        for (var copy : SlackReplyDeletion.grouped(deliveries))
            if (!ownReply.test(copy))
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

    private static Set<ExternalDelivery> replies(@Nullable PersonDataSelection frozen) {
        return frozen == null
                ? Set.of()
                : frozen.rows().stream()
                        .map(SlackReplyRows::delivery)
                        .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** Whether the store of these replies already lists a copy that another store names. */
    private static Predicate<ExternalDelivery> amongReplies(Set<ExternalDelivery> replies) {
        var messages = replies.stream().map(ListedCopies::message).collect(Collectors.toUnmodifiableSet());
        return copy -> messages.contains(message(copy)) || replies.stream().anyMatch(line -> covers(line, copy));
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
}
