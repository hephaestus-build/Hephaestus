package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows.Held;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection.RowKey;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class RestoredIntegrationLinksTest extends BaseUnitTest {
    private final ErasureRequestRows requests = mock(ErasureRequestRows.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final PersonDataCatalog.Store store = mock(PersonDataCatalog.Store.class);
    private final PersonIdentity identity = new PersonIdentity(1, "reader", "team");
    private final PersonScope scope = new PersonScope(null, List.of(identity), List.of());
    private final RowKey renewed = new RowKey(Map.of("id", "2"));

    private RestoredIntegrationLinks repair(IdentityProviderType type, Held held) {
        var link = mock(IntegrationTable.class);
        when(link.owner()).thenReturn(IntegrationTable.Owner.LINK);
        when(link.stores()).thenReturn(List.of(store));
        when(requests.providerTypes()).thenReturn(List.of(type.name()));
        when(requests.erased(type.name())).thenReturn(List.of(identity));
        when(requests.held(identity)).thenReturn(held);
        IntegrationTables tables =
                () -> List.of(link, IntegrationTable.item("fixture.work", IntegrationTable.internal("id")));
        return new RestoredIntegrationLinks(
                new PersonDataRows(),
                List.of(tables),
                requests,
                new TransactionTemplate(mock(PlatformTransactionManager.class)),
                owners);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"OUTLINE", "FIGMA"})
    void repairsOnlyTheRestoredRowsOutsideAnUnfinishedErasure(IdentityProviderType type) {
        var frozen = new RowKey(Map.of("id", "1"));
        var recovery = repair(type, new Held(false, Map.of("fixture.link", Set.of(frozen))));
        when(store.store()).thenReturn("fixture.link");
        when(store.select(scope)).thenReturn(new PersonDataSelection(List.of(frozen, renewed)));
        var extra = new PersonDataSelection(List.of(renewed));
        when(store.erase(extra, scope)).thenReturn(1L);
        assertThat(recovery.repairAll()).isOne();
        verify(owners).ofPerson(null, List.of(identity));
        verify(store).erase(extra, scope);
    }

    @Test
    void leavesEveryRowWhenTheRequestHasNotFrozenItsSelection() {
        var recovery = repair(IdentityProviderType.OUTLINE, new Held(true, Map.of()));
        assertThat(recovery.repairAll()).isZero();
        verifyNoInteractions(store);
    }

    @Test
    void keepsRecoveryClosedWhenTheStoreCannotRemoveTheRestoredLink() {
        var recovery = repair(IdentityProviderType.OUTLINE, new Held(false, Map.of()));
        when(store.store()).thenReturn("fixture.link");
        when(store.select(scope)).thenReturn(new PersonDataSelection(List.of(renewed)));
        assertThatThrownBy(recovery::repairAll).isInstanceOf(IllegalStateException.class);
    }
}
