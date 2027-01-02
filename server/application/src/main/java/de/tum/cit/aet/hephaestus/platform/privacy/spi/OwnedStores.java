package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Step;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The stores of one owner, which hands them each request that is about a store. Each owner keeps this value private.
 * DataOwnerArchitectureTest limits direct calls to a store's export to PersonDataRows and the restricted identity sweep in
 * Work.
 */
public record OwnedStores(PersonDataRows operations, Map<String, PersonDataCatalog.Store> stores) {
    public OwnedStores {
        stores = Map.copyOf(stores);
    }

    public static OwnedStores of(PersonDataRows operations, PersonDataCatalog... catalogs) {
        var stores = new HashMap<String, PersonDataCatalog.Store>();
        var tables = new HashSet<String>();
        for (var catalog : catalogs) {
            if (catalog instanceof IntegrationTables tool) {
                for (var table : tool.tables())
                    if (!tables.add(table.table()))
                        throw new IllegalStateException("Duplicate tool table " + table.table());
            }
            var contributors = catalog.contributors();
            if (contributors.isEmpty())
                throw new IllegalStateException(
                        "Empty person data catalog " + catalog.getClass().getName());
            for (var store : contributors)
                if (stores.put(store.store(), store) != null)
                    throw new IllegalStateException("Duplicate person data store " + store.store());
        }
        return new OwnedStores(operations, stores);
    }

    public Map<String, Step> steps() {
        return stores.values().stream()
                .collect(Collectors.toUnmodifiableMap(
                        PersonDataContributor::store, store -> new Step(operations, store)));
    }

    public List<DataOwner.Section> records(DataOwner.Selected frozen) {
        return stores.values().stream()
                .map(store -> {
                    var keys = Objects.requireNonNull(frozen.selections().get(store.store()));
                    var rows = JsonNodeFactory.instance.arrayNode();
                    rows.addAll(operations.export(store, keys, frozen.scope()));
                    return new DataOwner.Section(store.store(), rows);
                })
                .toList();
    }
}
