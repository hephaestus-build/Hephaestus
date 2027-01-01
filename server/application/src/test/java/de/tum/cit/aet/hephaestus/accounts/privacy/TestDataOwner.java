package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnosticAspect;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.mockito.Mockito;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

/** A module of a test, which owns the stores that the test gives it. */
public record TestDataOwner(Owner owner, OwnedStores local) implements DataOwner {
    public static TestDataOwner of(Owner owner, Collection<? extends PersonDataContributor> stores) {
        return new TestDataOwner(
                owner,
                new OwnedStores(
                        operations(), stores.stream().collect(Collectors.toMap(PersonDataContributor::store, store ->
                                (PersonDataCatalog.Store) store))));
    }

    /** As in the server, where each call may read the person's rows of every workspace. */
    private static PersonDataRows operations() {
        var proxy = new AspectJProxyFactory(new PersonDataRows());
        proxy.addAspect(WorkspaceAgnosticAspect.class);
        return proxy.getProxy();
    }

    /** A module that does not start in the test still has to declare its part of the erasure order. */
    public static TestDataOwner standIn(Owner owner) {
        return of(
                owner,
                ErasureOrder.STEPS.stream()
                        .filter(step -> step.owner() == owner)
                        .map(step -> {
                            var store = Mockito.mock(PersonDataCatalog.Store.class);
                            Mockito.when(store.store()).thenReturn(step.store());
                            return store;
                        })
                        .toList());
    }

    /** A registry of these stores alone. The erasure runs them in this order. */
    public static PersonDataRegistry registry(PersonDataContributor... stores) {
        var modules = Arrays.stream(Owner.values())
                .map(owner -> (DataOwner) of(owner, owner == Owner.ACCOUNTS ? List.of(stores) : List.of()))
                .toList();
        return new PersonDataRegistry(
                modules,
                Arrays.stream(stores)
                        .map(store -> new ErasureOrder.Step(Owner.ACCOUNTS, store.store()))
                        .toList());
    }

    /** The place of a store in the order of a person's erasure. */
    public static int position(String store) {
        return IntStream.range(0, ErasureOrder.STEPS.size())
                .filter(place -> ErasureOrder.STEPS.get(place).store().equals(store))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No step of the erasure order is " + store));
    }

    /**
     * The stores that these catalogs hold, in the order of a person's erasure. It refuses one that no module registers:
     * the server starts only if the order and the stores of the modules are the same.
     */
    public static List<PersonDataContributor> contributors(Collection<? extends PersonDataCatalog> catalogs) {
        Map<String, PersonDataContributor> stores = catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .collect(Collectors.toMap(PersonDataContributor::store, Function.identity()));
        return stores.values().stream()
                .sorted((one, other) -> Integer.compare(position(one.store()), position(other.store())))
                .toList();
    }

    /** The module, with these stores in place of its own stores of the same names. */
    public static DataOwner replacing(DataOwner module, Collection<? extends PersonDataContributor> stores) {
        return new Replaced(module, of(module.owner(), stores));
    }

    @Override
    public Map<String, Policy> stores() {
        return local.policies();
    }

    @Override
    public Found find(Search search) {
        return search instanceof Sources(var person) ? new Person(person) : local.find(search);
    }

    @Override
    public List<Section> export(ExportRequest request) {
        if (request instanceof Frozen frozen) return local.records(frozen);
        throw new AssertionError("A test module has no portable file");
    }

    @Override
    public Result erase(Removal removal) {
        return local.erase(removal);
    }

    private record Replaced(DataOwner module, TestDataOwner replacement) implements DataOwner {
        @Override
        public Owner owner() {
            return module.owner();
        }

        @Override
        public Map<String, Policy> stores() {
            var stores = new HashMap<>(module.stores());
            stores.putAll(replacement.stores());
            return Map.copyOf(stores);
        }

        @Override
        public Found find(Search search) {
            return ownerOf(
                            switch (search) {
                                case Sources _ -> "";
                                case Rows rows -> rows.store();
                                case Left left -> left.store();
                                case OutsideCopies copies -> copies.store();
                            })
                    .find(search);
        }

        @Override
        public List<Section> export(ExportRequest request) {
            return module.export(request);
        }

        @Override
        public Result erase(Removal removal) {
            return ownerOf(
                            switch (removal) {
                                case Admit admit -> admit.store();
                                case Prepare prepare -> prepare.store();
                                case LockWorkspaces lock -> lock.store();
                                case EraseRows rows -> rows.store();
                                case EraseActions _, EraseReferences _ -> "";
                            })
                    .erase(removal);
        }

        private DataOwner ownerOf(String store) {
            return replacement.stores().containsKey(store) ? replacement : module;
        }
    }
}
