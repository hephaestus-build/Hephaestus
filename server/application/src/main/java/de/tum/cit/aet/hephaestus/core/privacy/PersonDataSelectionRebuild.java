package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.DefersSelectedRows;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.ObjectMapper;

/**
 * Rebuilds a stopped erasure's scope and selection when an instance admin resumes it (#5258). Data that matched the
 * person after the admission, such as an Outline document or a feedback copy, is then erased too.
 *
 * <p>The identities stay fixed, because the restrictions belong to them. Every derived scope list and every store's
 * selection keeps what it froze and adds what the current scope finds. It never drops a frozen row, because an active
 * request's selection also keeps its rows suppressed. A store whose step erased its rows and whose selection grew loses
 * its receipt, so a server of the previous release runs the step again over the whole selection. The selection names
 * the added rows as unerased and keeps the step's count, so this release erases only those rows and adds their count. A
 * merged selection describes no preview, so it carries no delivery revision.
 */
final class PersonDataSelectionRebuild {
    private PersonDataSelectionRebuild() {}

    /**
     * In the transaction that resumes the request, after it locked the request. It resolves the scope as the owner, so a
     * store also selects the person's owner-protected rows. Returns the rebuilt selections.
     */
    static Map<String, PersonDataSelection> rebuild(
            PersonDataScopeResolver scopes,
            PersonDataRegistry registry,
            ObjectMapper mapper,
            PersonDataRequest request,
            PersonScope frozenScope,
            Map<String, PersonDataSelection> frozen) {
        var resolved = Stream.concat(Stream.of(frozenScope), current(scopes, frozenScope).stream())
                .toList();
        var scope = new PersonScope(
                frozenScope.accountId(),
                frozenScope.identities(),
                union(resolved, PersonScope::userIds),
                union(resolved, PersonScope::conversationIds),
                union(resolved, PersonScope::outlineDocumentIds),
                union(resolved, PersonScope::scmArtifactIds),
                union(resolved, PersonScope::derivedJobIds));
        var fresh = registry.select(scope);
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
            var rows = union(before.rows(), now.rows());
            // A live store erases its current matches on every pass and has no unerased rows. A store whose step has
            // not run erases its whole selection. A receipt commits with its step's erasure, so it covers every row of
            // the selection. Without one, an earlier Resume left unerased rows, and the other rows are erased. Only the
            // rest stays unerased, so a second Resume never adds a row twice.
            var receipt = receipts.get(store.store());
            List<PersonDataSelection.RowKey> unerased = List.of();
            long erasedBefore = 0;
            if (store.selectionMustStayUnchanged()
                    && (receipt != null || !before.unerased().isEmpty())) {
                var erased = new HashSet<>(before.rows());
                // A step that defers selected rows erased only some of them. It keeps its receipt until the selection
                // grows, as on main, and then runs again over its whole selection.
                if (store instanceof DefersSelectedRows) {
                    if (receipt == null || rows.size() > before.rows().size()) erased.clear();
                } else if (receipt == null) erased.removeAll(before.unerased());
                unerased = rows.stream().filter(row -> !erased.contains(row)).toList();
                // A deferring step counts every selected row again, so it carries no earlier count.
                erasedBefore = store instanceof DefersSelectedRows
                        ? 0
                        : receipt == null ? before.erasedBefore() : receipt.count();
                if (!unerased.isEmpty()) receipts.remove(store.store());
            }
            merged.put(
                    store.store(),
                    new PersonDataSelection(rows, null, unerased, unerased.isEmpty() ? 0 : erasedBefore));
        }
        request.setScopeJson(mapper.writeValueAsString(scope));
        request.setSelectionsJson(mapper.writeValueAsString(merged));
        request.setCountsJson(mapper.writeValueAsString(registry.counts(merged)));
        request.setCompletedJson(mapper.writeValueAsString(receipts));
        return merged;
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
