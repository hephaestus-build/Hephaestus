package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Copies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Left;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.OutsideCopies;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.OutsideRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Person;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Policy;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.RemovalStates;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Rows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Selected;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Sources;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemoval;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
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

    PersonDataRegistry(List<DataOwner> modules, List<ErasureOrder.Step> order) {
        owners = new EnumMap<>(Owner.class);
        for (var module : modules)
            if (owners.put(module.owner(), module) != null)
                throw new IllegalStateException("Duplicate data owner " + module.owner());
        if (!owners.keySet().equals(EnumSet.allOf(Owner.class)))
            throw new IllegalStateException("Missing data owner: only " + owners.keySet() + " are registered");
        var unordered = new HashMap<ErasureOrder.Step, Policy>();
        owners.forEach((owner, module) ->
                module.stores().forEach((store, policy) -> unordered.put(new ErasureOrder.Step(owner, store), policy)));
        stores = new ArrayList<>();
        for (var step : order) {
            var policy = unordered.remove(step);
            if (policy == null)
                throw new IllegalStateException("No module registers this step of the erasure order once: " + step);
            stores.add(new Store(step.store(), Objects.requireNonNull(owners.get(step.owner())), policy));
        }
        if (!unordered.isEmpty()) throw new IllegalStateException("The erasure order lacks " + unordered.keySet());
        if (stores.stream().map(Store::store).distinct().count() != stores.size())
            throw new IllegalStateException("Two modules own a store of the same name");
    }

    /** One store of a module, and the requests that only it answers. */
    public record Store(String store, DataOwner owner, Policy policy) {
        public PersonDataSelection select(PersonScope scope) {
            if (owner.find(new Rows(store, scope)) instanceof Selected found) return found.selection();
            throw unanswered();
        }

        PersonDataSelection left(PersonScope scope) {
            if (owner.find(new Left(store, scope)) instanceof Selected found) return found.selection();
            throw unanswered();
        }

        List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
            if (owner.find(new OutsideCopies(store, selection)) instanceof Copies found) return found.copies();
            throw unanswered();
        }

        List<ExternalRemoval> externalRemovals(PersonDataSelection selection, PersonScope scope) {
            if (owner.find(new OutsideRemovals(store, selection, scope)) instanceof RemovalStates found)
                return found.removals();
            throw unanswered();
        }

        private IllegalStateException unanswered() {
            return new IllegalStateException(owner.owner() + " gave no answer for " + store);
        }
    }

    DataOwner owner(Owner owner) {
        return Objects.requireNonNull(owners.get(owner));
    }

    /** The person with what this module adds ({@link Sources}). */
    PersonScope withSources(Owner owner, PersonScope person) {
        if (owner(owner).find(new Sources(person)) instanceof Person found) return found.scope();
        throw new IllegalStateException(owner + " gave no answer for a person");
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
