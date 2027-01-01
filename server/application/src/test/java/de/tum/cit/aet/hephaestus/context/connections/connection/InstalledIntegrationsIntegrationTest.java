package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog.ProviderStores;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class InstalledIntegrationsIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private InstalledIntegrations installed;

    @Test
    void refusesToStartWithoutTheSlackMembershipCatalogOrOneOfItsTables() {
        var catalogs = new ArrayList<>(installed.declarations());
        var members = catalogs.stream()
                .filter(c -> c.providerTables().stream().anyMatch(t -> t.name().equals("slack.team_member")))
                .findFirst()
                .orElseThrow();
        catalogs.remove(members);
        assertThatThrownBy(() -> start(catalogs))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("slack.channel_member")
                .hasMessageContaining("slack.team_member");
        var incomplete = mock(ProviderStores.class);
        when(incomplete.providerTables())
                .thenReturn(members.providerTables().stream()
                        .filter(t -> !t.name().equals("slack.team_member"))
                        .toList());
        catalogs.add(incomplete);
        assertThatThrownBy(() -> start(catalogs))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Declare the personal data tables [slack.team_member]");
    }

    private void start(List<ProviderStores> catalogs) {
        new InstalledIntegrations(installed.providers(), installed.transports(), catalogs, installed.schema())
                .afterSingletonsInstantiated();
    }
}
