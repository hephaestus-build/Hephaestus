package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnosticAspect;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

class PersonDataRowsTest extends BaseUnitTest {
    @Test
    void shouldLimitTheAccountScopeToTheStoreCallEvenWhenErasureFails() {
        var factory = new AspectJProxyFactory(new PersonDataRows());
        factory.addAspect(WorkspaceAgnosticAspect.class);
        PersonDataRows operations = factory.getProxy();
        var store = mock(PersonDataCatalog.Store.class);
        var person = new PersonScope(8L, List.of(), List.of());
        var selection = new PersonDataSelection(List.of());
        when(store.select(person)).thenAnswer(call -> {
            assertThat(TenancyBypass.isActive()).isTrue();
            return selection;
        });
        when(store.left(person)).thenAnswer(call -> {
            assertThat(TenancyBypass.isActive()).isTrue();
            return selection;
        });
        when(store.export(selection, person)).thenAnswer(call -> {
            assertThat(TenancyBypass.isActive()).isTrue();
            return List.of();
        });
        doAnswer(call -> {
                    assertThat(TenancyBypass.isActive()).isTrue();
                    return null;
                })
                .when(store)
                .prepareErasure(selection, person);
        when(store.erase(selection, person)).thenAnswer(call -> {
            assertThat(TenancyBypass.isActive()).isTrue();
            throw new IllegalStateException("store unavailable");
        });

        assertThat(operations.select(store, person)).isSameAs(selection);
        assertThat(TenancyBypass.isActive()).isFalse();
        assertThat(operations.left(store, person)).isSameAs(selection);
        assertThat(TenancyBypass.isActive()).isFalse();
        assertThat(operations.export(store, selection, person)).isEmpty();
        assertThat(TenancyBypass.isActive()).isFalse();
        operations.prepare(store, selection, person);
        assertThat(TenancyBypass.isActive()).isFalse();
        assertThatThrownBy(() -> operations.erase(store, selection, person))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("store unavailable");
        assertThat(TenancyBypass.isActive()).isFalse();
    }
}
