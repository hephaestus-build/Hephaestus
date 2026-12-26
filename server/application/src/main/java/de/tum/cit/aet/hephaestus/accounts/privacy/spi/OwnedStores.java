package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Each owner keeps this value private. DataOwnerArchitectureTest limits direct calls to a store's export to this
 * record and the restricted identity sweep in Work.
 */
public record OwnedStores(Map<String, PersonDataCatalog.Store> stores) {
    public OwnedStores {
        stores = Map.copyOf(stores);
    }

    public static OwnedStores of(PersonDataCatalog... catalogs) {
        return new OwnedStores(Arrays.stream(catalogs)
                .flatMap(catalog -> catalog.contributors().stream())
                .map(PersonDataCatalog.Store.class::cast)
                .collect(Collectors.toUnmodifiableMap(PersonDataContributor::store, Function.identity())));
    }

    public Set<String> names() {
        return stores.keySet();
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
