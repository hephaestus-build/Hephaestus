package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationRows;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.connections.integrations.notebook.NotebookProvider;
import de.tum.cit.aet.hephaestus.connections.integrations.notebook.NotebookTables;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class InstalledIntegrationsTest {
    @Test
    void refusesAMissingTransportOrUnregisteredPersonalDataBeforeTheFirstRequest() {
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(String.class), eq("notebook"))).thenReturn(List.of("notebook.note"));
        var provider = new NotebookProvider(Map.of()).integration();
        var transport = mock(ProviderTransport.class);
        when(transport.provider()).thenReturn("notebook");
        var tables = new NotebookTables(new IntegrationRows(mock(), new ObjectMapper()));
        new InstalledIntegrations(List.of(provider), List.of(transport), List.of(tables), jdbc)
                .afterSingletonsInstantiated();
        assertThatThrownBy(() -> new InstalledIntegrations(List.of(provider), List.of(), List.of(tables), jdbc)
                        .afterSingletonsInstantiated())
                .hasMessage("Declare one transport for notebook");
        assertThatThrownBy(() -> new InstalledIntegrations(List.of(provider), List.of(transport), List.of(), jdbc)
                        .afterSingletonsInstantiated())
                .hasMessage("Declare the personal data tables for notebook");
    }
}
