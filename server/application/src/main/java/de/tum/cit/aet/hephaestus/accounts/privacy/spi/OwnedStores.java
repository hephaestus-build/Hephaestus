package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.ObjectMapper;

/** The local stores of one owner. Only their names and projected values leave the module. */
public abstract class OwnedStores {
    private final ObjectMapper mapper;
    private final Map<String, PersonDataCatalog.Store> stores;

    protected OwnedStores(ObjectMapper mapper, PersonDataCatalog... catalogs) {
        this.mapper = mapper;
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
                .map(store -> section(
                        store.store(),
                        store.export(Objects.requireNonNull(frozen.selections().get(store.store())), frozen.scope())))
                .toList();
    }

    protected final DataOwner.Section section(String name, @Nullable Object value) {
        return new DataOwner.Section(name, mapper.valueToTree(value));
    }
}
