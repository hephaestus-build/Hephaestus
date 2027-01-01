package de.tum.cit.aet.hephaestus.connections.connection;

import java.util.Collections;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTables;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
record InstalledIntegrations(
        List<Integration<?, ?, ?, ?>> providers,
        List<ProviderTransport> transports,
        List<IntegrationTables> declarations)
        implements SmartInitializingSingleton {
    @Override
    public void afterSingletonsInstantiated() {
        var tables = declarations.stream()
                .flatMap(d -> d.tables().stream())
                .map(table -> table.table().split("\\.", 2)[0])
                .collect(Collectors.toSet());
        var names = providers.stream().map(Integration::provider).toList();
        var clients = transports.stream().map(ProviderTransport::provider).toList();
        for (String name : names) {
            if (Collections.frequency(names, name) != 1)
                throw new IllegalStateException("Declare one integration for " + name);
            if (Collections.frequency(clients, name) != 1)
                throw new IllegalStateException("Declare one transport for " + name);
            if (!tables.contains(name)) throw new IllegalStateException("Declare the personal data tables for " + name);
        }
        for (String client : clients) {
            if (!names.contains(client)) throw new IllegalStateException("Declare the integration for " + client);
        }
    }
}
