package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionChecks;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class RuntimePersonDataTest {
    @Test
    void shouldRefuseToSwitchOwnersBeforeReadingOrErasingFrozenKeys() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject("SELECT public.current_owner_account()", Long.class))
                .thenReturn(11L);
        var owners = mock(OwnerScope.class);
        var workspaces = mock(Workspaces.class);
        var transactions = mock(PlatformTransactionManager.class);
        var catalog = new ReviewPeoplePersonDataCatalog(
                new NamedParameterJdbcTemplate(jdbc),
                JsonMapper.builder().build(),
                owners,
                workspaces,
                transactions,
                mock(ItemIndexService.class),
                mock(CriterionChecks.class));
        var store = (PersonDataCatalog.Store) catalog.contributors().stream()
                .filter(s -> s.store().equals("review_target"))
                .findFirst()
                .orElseThrow();
        var scope = new PersonScope(12L, List.of(), List.of());
        var selection = new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of("workspace_id", "7"))));
        assertThatThrownBy(() -> store.select(scope)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> store.export(selection, scope)).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> store.erase(selection, scope)).isInstanceOf(SecurityException.class);
        assertThat(store.select(new PersonScope(null, List.of(), List.of())).rows())
                .isEmpty();
        verifyNoInteractions(owners, workspaces, transactions);
    }
}
