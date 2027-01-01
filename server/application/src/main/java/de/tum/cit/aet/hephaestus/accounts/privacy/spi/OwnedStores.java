package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Admit;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Copies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Done;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.EraseActions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.EraseReferences;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.EraseRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Found;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Left;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.LockWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.OutsideCopies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Policy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Prepare;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Removal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Result;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Rows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Search;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Selected;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Sources;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.AnnotatedElementUtils;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The stores of one owner, which hands them each request that is about a store. Each owner keeps this value private.
 * DataOwnerArchitectureTest limits direct calls to a store's export to this record and the restricted identity sweep in
 * Work.
 */
public record OwnedStores(Map<String, PersonDataCatalog.Store> stores) {
    public OwnedStores {
        stores = Map.copyOf(stores);
    }

    public static OwnedStores of(PersonDataCatalog... catalogs) {
        var stores = new HashMap<String, PersonDataCatalog.Store>();
        var tables = new HashSet<String>();
        for (var catalog : catalogs) {
            if (catalog instanceof IntegrationTables tool) {
                for (var table : tool.tables())
                    if (!tables.add(table.table()))
                        throw new IllegalStateException("Duplicate tool table " + table.table());
            }
            var declared = AnnotatedElementUtils.findMergedAnnotation(catalog.getClass(), PersonDataStores.class);
            var contributors = List.copyOf(catalog.contributors());
            if (declared == null
                    ? !(catalog instanceof IntegrationTables)
                    : !Set.of(declared.value())
                            .equals(contributors.stream()
                                    .map(PersonDataContributor::store)
                                    .collect(Collectors.toSet())))
                throw new IllegalStateException("Person data catalog does not implement its store declaration: "
                        + catalog.getClass().getName());
            for (var store : contributors)
                if (stores.put(store.store(), (PersonDataCatalog.Store) store) != null)
                    throw new IllegalStateException("Duplicate person data store " + store.store());
        }
        return new OwnedStores(stores);
    }

    public Map<String, Policy> policies() {
        return stores.values().stream()
                .collect(Collectors.toUnmodifiableMap(
                        PersonDataContributor::store,
                        store -> new Policy(
                                store.selectionMustStayUnchanged(),
                                store.reapplyOnRetry(),
                                store instanceof HoldsWorkspaceRows)));
    }

    public Found find(Search search) {
        return switch (search) {
            case Sources _ -> throw new IllegalStateException("This module knows nothing more about a person");
            case Rows rows -> new Selected(store(rows.store()).select(rows.scope()));
            case Left left -> new Selected(store(left.store()).left(left.scope()));
            case OutsideCopies copies -> new Copies(store(copies.store()).externalDeliveries(copies.selection()));
        };
    }

    public Result erase(Removal removal) {
        switch (removal) {
            case Admit admit -> {
                if (store(admit.store()) instanceof TellsReaders readers)
                    readers.admitErasure(admit.selection(), admit.scope());
            }
            case Prepare prepare -> store(prepare.store()).prepareErasure(prepare.selection(), prepare.scope());
            case LockWorkspaces lock ->
                ((HoldsWorkspaceRows) store(lock.store())).holdWorkspaceRows(lock.selection(), lock.scope());
            case EraseRows rows -> {
                return erase(rows);
            }
            case EraseActions _, EraseReferences _ ->
                throw new IllegalStateException("This module keeps nothing else for an account");
        }
        return new Done(0);
    }

    private Result erase(EraseRows rows) {
        var store = store(rows.store());
        // A step that re-applies its redaction redacts only the rows that still name the person, on its first pass
        // too: a row that a sync gave another author by now is no longer theirs.
        var stillMatching = reapplies(store);
        return new Done(
                stillMatching == null
                        ? store.erase(rows.selection(), rows.scope())
                        : stillMatching.eraseStillMatching(rows.selection(), rows.scope()));
    }

    private static @Nullable StillMatchingErasure reapplies(PersonDataContributor store) {
        return store instanceof StillMatchingErasure matching && matching.reapplyOnRetry() ? matching : null;
    }

    private PersonDataCatalog.Store store(String name) {
        return Objects.requireNonNull(stores.get(name), name);
    }

    public List<DataOwner.Section> records(DataOwner.Frozen frozen) {
        return stores.values().stream()
                .map(store -> {
                    var keys = Objects.requireNonNull(frozen.selections().get(store.store()));
                    var rows = JsonNodeFactory.instance.arrayNode();
                    rows.addAll(store.export(keys, frozen.scope()));
                    return new DataOwner.Section(store.store(), rows);
                })
                .toList();
    }
}
