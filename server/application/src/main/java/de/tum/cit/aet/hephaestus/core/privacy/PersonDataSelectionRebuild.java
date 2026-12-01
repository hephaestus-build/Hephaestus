package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import tools.jackson.databind.ObjectMapper;

/**
 * Rebuilds a stopped erasure's scope and selection when an instance admin resumes it (#5258). Data that matched the
 * person after the admission, such as an Outline document or a feedback copy, is then erased too.
 *
 * <p>The identities stay fixed, because the restrictions belong to them. Every derived scope list and every store's
 * selection keeps what it froze and adds what the current scope finds. It never drops a frozen row, because an active
 * request's selection also keeps its rows suppressed. A store whose selection grew loses its receipt and runs again;
 * stores are idempotent. A merged selection describes no preview, so it carries no delivery revision.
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
        // An account's identities resolve from the account. Supplying the frozen closure would hit the resolver's
        // limit on supplied identities for a person with many links.
        PersonScope current = scopes.resolve(
                frozenScope.accountId(), frozenScope.accountId() == null ? frozenScope.identities() : List.of());
        var scope = new PersonScope(
                frozenScope.accountId(),
                frozenScope.identities(),
                union(frozenScope.userIds(), current.userIds()),
                union(frozenScope.conversationIds(), current.conversationIds()),
                union(frozenScope.outlineDocumentIds(), current.outlineDocumentIds()),
                union(frozenScope.scmArtifactIds(), current.scmArtifactIds()),
                union(frozenScope.derivedJobIds(), current.derivedJobIds()));
        var fresh = registry.select(scope);
        // A store that a newer release froze keeps its selection: that release erases it.
        Map<String, PersonDataSelection> merged = new TreeMap<>(frozen);
        var receipts = new TreeMap<>(PersonDataStoreReceipt.read(mapper, request.getCompletedJson()));
        for (var store : registry.stores()) {
            var now = fresh.get(store.store());
            if (now == null) continue;
            var before = frozen.get(store.store());
            var after = before == null ? now : new PersonDataSelection(union(before.rows(), now.rows()));
            merged.put(store.store(), after);
            if (before == null || !new HashSet<>(before.rows()).containsAll(after.rows()))
                receipts.remove(store.store());
        }
        request.setScopeJson(mapper.writeValueAsString(scope));
        request.setSelectionsJson(mapper.writeValueAsString(merged));
        request.setCountsJson(mapper.writeValueAsString(registry.counts(merged)));
        request.setCompletedJson(mapper.writeValueAsString(receipts));
        return merged;
    }

    private static <T> List<T> union(List<T> frozen, List<T> current) {
        return List.copyOf(new LinkedHashSet<>(
                Stream.concat(frozen.stream(), current.stream()).toList()));
    }
}
