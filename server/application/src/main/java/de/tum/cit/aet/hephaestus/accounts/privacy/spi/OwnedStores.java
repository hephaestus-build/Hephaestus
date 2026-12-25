package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import tools.jackson.databind.node.JsonNodeFactory;

/** The local stores of one owner. Only their names and projected values leave the module. */
public abstract class OwnedStores {
    private final Map<String, PersonDataCatalog.Store> stores;

    protected OwnedStores(PersonDataCatalog... catalogs) {
        stores = Arrays.stream(catalogs)
                .flatMap(catalog -> catalog.contributors().stream())
                .map(PersonDataCatalog.Store.class::cast)
                .collect(Collectors.toUnmodifiableMap(PersonDataContributor::store, Function.identity()));
    }

    public final Set<String> stores() {
        return stores.keySet();
    }

    protected final List<DataOwner.Section> records(DataOwner.Frozen frozen) {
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
