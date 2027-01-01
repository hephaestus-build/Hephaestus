package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog.ProviderStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderTable;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
record InstalledIntegrations(
        List<Integration<?, ?, ?, ?>> providers,
        List<ProviderTransport> transports,
        List<ProviderStores> declarations,
        ProviderTables schema)
        implements SmartInitializingSingleton {
    @Override
    public void afterSingletonsInstantiated() {
        var tables = declarations.stream()
                .flatMap(d -> d.providerTables().stream())
                .collect(Collectors.groupingBy(
                        ProviderTable::provider, Collectors.mapping(ProviderTable::name, Collectors.toList())));
        var names = providers.stream().map(Integration::provider).toList();
        var clients = transports.stream().map(ProviderTransport::provider).toList();
        for (String name : names) {
            if (Collections.frequency(names, name) != 1)
                throw new IllegalStateException("Declare one integration for " + name);
            if (Collections.frequency(clients, name) != 1)
                throw new IllegalStateException("Declare one transport for " + name);
            var declared = tables.get(name);
            if (declared == null) throw new IllegalStateException("Declare the personal data tables for " + name);
            var expected = new TreeSet<>(schema.names(name));
            for (String table : declared) {
                if (!expected.remove(table)) throw new IllegalStateException("Duplicate or unknown table " + table);
            }
            if (!expected.isEmpty()) throw new IllegalStateException("Declare the personal data tables " + expected);
        }
        for (String client : clients) {
            if (!names.contains(client)) throw new IllegalStateException("Declare the integration for " + client);
        }
    }
}
