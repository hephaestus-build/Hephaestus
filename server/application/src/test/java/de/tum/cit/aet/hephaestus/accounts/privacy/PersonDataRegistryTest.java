package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class PersonDataRegistryTest extends BaseUnitTest {
    private static final ErasureOrder.Step PROFILE = new ErasureOrder.Step(Owner.ACCOUNTS, "profile");
    private static final ErasureOrder.Step GOAL = new ErasureOrder.Step(Owner.MENTORING, "goal");

    @Test
    void shouldRunTheStoresOfTheModulesInTheGivenOrder() {
        var modules = modules(Map.of(Owner.ACCOUNTS, List.of("profile"), Owner.MENTORING, List.of("goal")));

        assertThat(new PersonDataRegistry(modules, List.of(PROFILE, GOAL)).stores())
                .extracting(PersonDataRegistry.Store::store)
                .containsExactly("profile", "goal");
        assertThat(new PersonDataRegistry(modules, List.of(GOAL, PROFILE)).stores())
                .extracting(PersonDataRegistry.Store::store)
                .containsExactly("goal", "profile");
    }

    @Test
    void shouldRefuseAStoreWithoutAPlaceInTheOrder() {
        var modules = modules(Map.of(Owner.ACCOUNTS, List.of("profile"), Owner.MENTORING, List.of("goal")));

        assertThatThrownBy(() -> new PersonDataRegistry(modules, List.of(PROFILE)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("The erasure order lacks")
                .hasMessageContaining("goal");
    }

    @Test
    void shouldRefuseAPlaceThatNoModuleTakesOnce() {
        var modules = modules(Map.of(Owner.ACCOUNTS, List.of("profile"), Owner.REVIEWS, List.of("goal")));

        for (var order : List.of(List.of(PROFILE, GOAL), List.of(PROFILE, PROFILE)))
            assertThatThrownBy(() -> new PersonDataRegistry(modules, order))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("No module registers this step");
    }

    @Test
    void shouldRefuseAStoreNameThatTwoModulesUse() {
        var modules = modules(Map.of(Owner.ACCOUNTS, List.of("goal"), Owner.MENTORING, List.of("goal")));

        assertThatThrownBy(() ->
                        new PersonDataRegistry(modules, List.of(GOAL, new ErasureOrder.Step(Owner.ACCOUNTS, "goal"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Two modules own a store of the same name");
    }

    @Test
    void shouldRefuseAMissingAndASecondOwner() {
        var modules = new ArrayList<>(modules(Map.of()));
        var last = modules.removeLast();

        assertThatThrownBy(() -> new PersonDataRegistry(modules, List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Missing data owner");
        modules.add(last);
        modules.add(last);
        assertThatThrownBy(() -> new PersonDataRegistry(modules, List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Duplicate data owner " + last.owner());
    }

    /** The reasons are in {@link ErasureOrder}. */
    @Test
    void shouldEraseWhatFindsCopiesLast() {
        var order = ErasureOrder.STEPS;
        var identities = new ErasureOrder.Step(Owner.MENTORING, "review_item_copied_identity");

        assertThat(order.subList(order.indexOf(identities) + 1, order.size()))
                .extracting(ErasureOrder.Step::owner)
                .doesNotContain(Owner.PRACTICES, Owner.REVIEWS, Owner.MENTORING);
    }

    @Test
    void shouldKeepTheCheckedStoresWhenACatalogProducesDifferentOnes() {
        assertThat(OwnedStores.of(new PersonDataRows(), new ChangingCatalog()).stores())
                .containsOnlyKeys("profile");
    }

    @Test
    void shouldRefuseACatalogThatDoesNotHoldItsDeclaration() {
        assertThatThrownBy(() -> OwnedStores.of(new PersonDataRows(), new WrongCatalog()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Person data catalog does not implement its store declaration");
    }

    @Test
    void shouldRefuseAStoreThatTwoCatalogsOfAModuleHold() {
        assertThatThrownBy(() -> OwnedStores.of(new PersonDataRows(), new ChangingCatalog(), new ChangingCatalog()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Duplicate person data store profile");
    }

    private static List<DataOwner> modules(Map<Owner, List<String>> stores) {
        return Arrays.stream(Owner.values())
                .map(owner -> (DataOwner) TestDataOwner.of(
                        owner,
                        stores.getOrDefault(owner, List.of()).stream()
                                .map(SelectedStore::new)
                                .toList()))
                .toList();
    }

    @PersonDataStores({"profile"})
    private static final class ChangingCatalog implements PersonDataCatalog {
        private boolean produced;

        @Override
        public List<PersonDataContributor> contributors() {
            if (produced) return List.of(new SelectedStore("undeclared"));
            produced = true;
            return List.of(new SelectedStore("profile"));
        }
    }

    @PersonDataStores({"profile"})
    private static final class WrongCatalog implements PersonDataCatalog {
        @Override
        public List<PersonDataContributor> contributors() {
            return List.of(new SelectedStore("undeclared"));
        }
    }

    private record SelectedStore(String store) implements PersonDataCatalog.Store {
        @Override
        public PersonDataSelection select(PersonScope person) {
            return new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of("id", "42"))));
        }

        @Override
        public List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope) {
            return List.of();
        }

        @Override
        public long erase(PersonDataSelection selection, PersonScope frozenScope) {
            return selection.rows().size();
        }
    }
}
