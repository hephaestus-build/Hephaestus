package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Policy;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Step;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** The modules that own a person's data, and their stores in the order of {@link ErasureOrder}. */
@Component
@ConditionalOnServerRole
public class PersonDataRegistry {
    private final Map<Owner, DataOwner> owners;
    private final List<Store> stores;

    @Autowired
    public PersonDataRegistry(List<DataOwner> owners) {
        this(owners, ErasureOrder.STEPS);
    }

    /** In the transaction that admits or resumes an erasure. */
    void admit(Map<String, PersonDataSelection> selections, PersonScope scope) {
        for (var store : stores) {
            var selection = selections.get(store.store());
            if (selection != null && !selection.rows().isEmpty()) store.step().admit(selection, scope);
        }
    }

    PersonDataRegistry(List<DataOwner> modules, List<ErasureOrder.Step> order) {
        owners = new EnumMap<>(Owner.class);
        for (var module : modules)
            if (owners.put(module.owner(), module) != null)
                throw new IllegalStateException("Duplicate data owner " + module.owner());
        if (!owners.keySet().equals(EnumSet.allOf(Owner.class)))
            throw new IllegalStateException("Missing data owner: only " + owners.keySet() + " are registered");
        var unordered = new HashMap<ErasureOrder.Step, Step>();
        owners.forEach((owner, module) ->
                module.stores().forEach((store, step) -> unordered.put(new ErasureOrder.Step(owner, store), step)));
        stores = new ArrayList<>();
        for (var step : order) {
            var operation = unordered.remove(step);
            if (operation == null)
                throw new IllegalStateException("No module registers this step of the erasure order once: " + step);
            stores.add(new Store(step.store(), Objects.requireNonNull(owners.get(step.owner())), operation));
        }
        if (!unordered.isEmpty()) throw new IllegalStateException("The erasure order lacks " + unordered.keySet());
        if (stores.stream().map(Store::store).distinct().count() != stores.size())
            throw new IllegalStateException("Two modules own a store of the same name");
    }

    /** One store of a module, and the requests that only it answers. */
    public record Store(String store, DataOwner owner, Step step) {
        public Policy policy() {
            return step.policy();
        }

        public PersonDataSelection select(PersonScope scope) {
            return step.select(scope);
        }

        public PersonDataSelection left(PersonScope scope) {
            return step.left(scope);
        }

        List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
            return step.externalDeliveries(selection);
        }
    }

    DataOwner owner(Owner owner) {
        return Objects.requireNonNull(owners.get(owner));
    }

    public PersonScope withSources(Owner owner, PersonScope person) {
        return owner(owner).withSources(person);
    }

    public List<Store> stores() {
        return Collections.unmodifiableList(stores);
    }

    Set<String> names() {
        return stores.stream().map(Store::store).collect(Collectors.toUnmodifiableSet());
    }

    public Map<String, PersonDataSelection> select(PersonScope scope) {
        Map<String, PersonDataSelection> selected = new TreeMap<>();
        for (var store : stores) selected.put(store.store(), store.select(scope));
        return Collections.unmodifiableMap(selected);
    }

    /**
     * Whether the frozen selections still hold for this inventory: the request froze exactly its stores, and each store
     * whose selection must stay unchanged selects the same rows.
     */
    public boolean unchanged(PersonScope scope, Map<String, PersonDataSelection> frozen) {
        return frozen.keySet().equals(names())
                && stores.stream()
                        .filter(store -> store.policy().stable())
                        .allMatch(store -> store.select(scope).equals(frozen.get(store.store())));
    }

    public Map<String, Long> counts(Map<String, PersonDataSelection> selected) {
        Map<String, Long> counts = new TreeMap<>();
        selected.forEach((k, v) -> counts.put(k, (long) v.rows().size()));
        return counts;
    }
}
