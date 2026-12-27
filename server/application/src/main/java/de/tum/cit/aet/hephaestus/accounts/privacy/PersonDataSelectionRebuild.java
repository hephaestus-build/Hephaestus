package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.ObjectMapper;

/**
 * Rebuilds an erasure's scope and selection: when an instance admin resumes it (#5258), and before a pass's first step
 * when the request did not select again yet or lacks a store that this release registers. Data that matched the person
 * after the admission, such as an Outline document or a feedback copy, is then erased too.
 *
 * <p>The identities stay fixed, because the restrictions belong to them. Every derived scope list and every store's
 * selection keeps what it froze and adds what the current scope finds. It never drops a frozen row, because an active
 * request's selection also keeps its rows suppressed. A store whose step erased its rows and whose selection grew loses
 * its receipt, so a server of the previous release runs the step again over the whole selection. The selection names
 * the added rows as unerased and keeps the step's count, so this release erases only those rows and adds their count. A
 * merged selection describes no preview, so it carries no delivery revision. The line of a DM's unconfirmed Slack
 * answers is the one row that a newer one replaces: it names no stored row, only a count.
 */
final class PersonDataSelectionRebuild {
    private PersonDataSelectionRebuild() {}

    /**
     * In the caller's transaction, after it locked the request. It resolves the scope as the owner, so a store also
     * selects the person's owner-protected rows. Returns the rebuilt selections.
     */
    static Map<String, PersonDataSelection> rebuild(
            PersonDataScopeResolver scopes,
            PersonDataRegistry registry,
            ObjectMapper mapper,
            PersonDataRequest request,
            PersonScope frozenScope,
            Map<String, PersonDataSelection> frozen) {
        var person = widened(scopes, frozenScope);
        var fresh = registry.select(person);
        // A frozen store that this release does not know keeps its selection. The erasure pass then stops with
        // STORE_ERASURE_FAILED, and a Resume on a release that knows the store erases it.
        Map<String, PersonDataSelection> merged = new TreeMap<>(frozen);
        var receipts = new TreeMap<>(PersonDataStoreReceipt.read(mapper, request.getCompletedJson()));
        for (var store : registry.stores()) {
            var now = fresh.get(store.store());
            if (now == null) continue;
            var before = frozen.get(store.store());
            if (before == null) {
                merged.put(store.store(), now);
                continue;
            }
            var rows = store.store().equals(SlackReplyDeletion.STORE)
                    ? replies(before.rows(), now.rows(), receipts.containsKey(store.store()))
                    : union(before.rows(), now.rows());
            // A live store erases its current matches on every pass and has no unerased rows. A store whose step has
            // not run erases its whole selection. A receipt commits with its step's erasure, so it covers every row of
            // the selection. Without one, an earlier Resume left unerased rows, and the other rows are erased. Only the
            // rest stays unerased, so a second Resume never adds a row twice.
            var receipt = receipts.get(store.store());
            List<PersonDataSelection.RowKey> unerased = List.of();
            long erasedBefore = 0;
            if (store.policy().stable()
                    && (receipt != null || !before.unerased().isEmpty())) {
                var erased = new HashSet<>(before.rows());
                if (receipt == null) erased.removeAll(before.unerased());
                unerased = rows.stream().filter(row -> !erased.contains(row)).toList();
                erasedBefore = receipt == null ? before.erasedBefore() : receipt.count();
                if (!unerased.isEmpty()) receipts.remove(store.store());
            }
            merged.put(
                    store.store(),
                    new PersonDataSelection(rows, null, unerased, unerased.isEmpty() ? 0 : erasedBefore));
        }
        keep(registry, mapper, request, frozenScope, person, merged, receipts);
        return merged;
    }

    /**
     * After the last step, in the caller's transaction, after it locked the request: finds the rows that still hold
     * something of the person, also one that a step erased and a later write filled again. Without one, the request stays
     * as it is. Otherwise the request keeps them as unerased rows, and their stores lose their receipts, so the next
     * round erases them. The step that looks for copies loses its receipt too, because a copy can hold what these rows
     * held.
     *
     * @return the number of rows left in each store that has some
     */
    static Map<String, Integer> left(
            PersonDataScopeResolver scopes,
            PersonDataRegistry registry,
            ObjectMapper mapper,
            PersonDataRequest request,
            PersonScope frozenScope,
            Map<String, PersonDataSelection> frozen) {
        var person = widened(scopes, frozenScope);
        var rows = new TreeMap<String, List<PersonDataSelection.RowKey>>();
        for (var store : registry.stores()) {
            var left = store.left(person).rows();
            if (!left.isEmpty()) rows.put(store.store(), left);
        }
        if (rows.isEmpty()) return Map.of();
        var counts = new TreeMap<String, Integer>();
        rows.forEach((store, left) -> counts.put(store, left.size()));
        for (var store : registry.stores())
            if (store.store().equals(ErasureOrder.COPIES))
                rows.put(store.store(), store.select(person).rows());

        var merged = new TreeMap<>(frozen);
        var receipts = new TreeMap<>(PersonDataStoreReceipt.read(mapper, request.getCompletedJson()));
        for (var store : registry.stores()) {
            var now = rows.get(store.store());
            if (now == null) continue;
            var all = union(Objects.requireNonNull(frozen.get(store.store())).rows(), now);
            // A live store erases its current matches on every pass and adds them to its receipt.
            var receipt = store.policy().stable() ? receipts.remove(store.store()) : null;
            merged.put(
                    store.store(),
                    receipt == null
                            ? new PersonDataSelection(all)
                            : new PersonDataSelection(all, null, now, receipt.count()));
        }
        keep(registry, mapper, request, frozenScope, person, merged, receipts);
        return counts;
    }

    /** The frozen scope with everything that the person resolves to now, as an erasure selects it. */
    private static PersonScope widened(PersonDataScopeResolver scopes, PersonScope frozenScope) {
        var resolved = Stream.concat(Stream.of(frozenScope), current(scopes, frozenScope).stream())
                .toList();
        return scopes.forErasure(new PersonScope(
                frozenScope.accountId(),
                frozenScope.identities(),
                union(resolved, PersonScope::userIds),
                union(resolved, PersonScope::conversationIds),
                union(resolved, PersonScope::outlineDocumentIds),
                union(resolved, PersonScope::scmArtifactIds),
                union(resolved, PersonScope::derivedJobIds),
                union(resolved, PersonScope::names),
                union(resolved, PersonScope::derivedResultIds)));
    }

    private static void keep(
            PersonDataRegistry registry,
            ObjectMapper mapper,
            PersonDataRequest request,
            PersonScope frozenScope,
            PersonScope person,
            Map<String, PersonDataSelection> selections,
            Map<String, PersonDataStoreReceipt> receipts) {
        // The request keeps its own identities. The lists keep the sources at the other addresses: once a step took the
        // person off a document, no later step can find that document by the person.
        request.setScopeJson(mapper.writeValueAsString(new PersonScope(
                frozenScope.accountId(),
                frozenScope.identities(),
                person.userIds(),
                person.conversationIds(),
                person.outlineDocumentIds(),
                person.scmArtifactIds(),
                person.derivedJobIds(),
                person.names(),
                person.derivedResultIds())));
        request.setSelectionsJson(mapper.writeValueAsString(selections));
        request.setCountsJson(mapper.writeValueAsString(registry.counts(selections)));
        request.setCompletedJson(mapper.writeValueAsString(receipts));
    }

    /**
     * The scope as it resolves now. An account resolves from the account: supplying the frozen closure would hit the
     * resolver's limit on supplied identities for a person with many links. An identity that the administrator added
     * next to the account, and that the account does not link, resolves too, so its new matches are found as well.
     *
     * <p>Supplied identities resolve in groups within that limit. After the identity stores ran, the account links none
     * of its identities, so every frozen identity counts as added.
     */
    private static List<PersonScope> current(PersonDataScopeResolver scopes, PersonScope frozen) {
        if (frozen.accountId() == null) return inGroups(scopes, null, frozen.identities());
        var account = scopes.resolve(frozen.accountId(), List.of());
        var added = frozen.identities().stream()
                .filter(identity -> !account.identities().contains(identity))
                .toList();
        return Stream.concat(Stream.of(account), inGroups(scopes, frozen.accountId(), added).stream())
                .toList();
    }

    private static List<PersonScope> inGroups(
            PersonDataScopeResolver scopes, @Nullable Long accountId, List<PersonIdentity> identities) {
        int group = PersonIdentityResolver.MAX_SUPPLIED_IDENTITIES;
        return IntStream.iterate(0, start -> start < identities.size(), start -> start + group)
                .mapToObj(start -> scopes.resolve(
                        accountId, identities.subList(start, Math.min(start + group, identities.size()))))
                .toList();
    }

    /**
     * The frozen replies and the current ones, with one line for the unconfirmed answers of each DM. Once the step has
     * passed, no send is under way, and a later step can have dropped the proof that Slack refused an answer. So no
     * unconfirmed line is new then, as in a pass.
     */
    private static List<PersonDataSelection.RowKey> replies(
            List<PersonDataSelection.RowKey> frozen, List<PersonDataSelection.RowKey> current, boolean passed) {
        var now = passed
                ? current.stream()
                        .filter(row -> SlackReplyRows.unconfirmedDm(row) == null)
                        .toList()
                : current;
        return union(SlackReplyRows.withoutReplaced(frozen, now), now);
    }

    private static <T> List<T> union(List<PersonScope> scopes, Function<PersonScope, List<T>> ids) {
        return union(
                List.of(),
                scopes.stream().flatMap(scope -> ids.apply(scope).stream()).toList());
    }

    private static <T> List<T> union(List<T> frozen, List<T> current) {
        return List.copyOf(new LinkedHashSet<>(
                Stream.concat(frozen.stream(), current.stream()).toList()));
    }
}
