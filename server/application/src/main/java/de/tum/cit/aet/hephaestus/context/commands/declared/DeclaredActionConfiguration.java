package de.tum.cit.aet.hephaestus.context.commands.declared;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapters;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** Reads the declarations of the integrations once, and gives the outbox one adapter for each performed name. */
@Configuration(proxyBeanMethods = false)
class DeclaredActionConfiguration {

    @Bean
    DeclaredActionCatalog declaredActionCatalog(List<ToolActions> tools) {
        return new DeclaredActionCatalog(tools);
    }

    /**
     * Runs when every bean exists, and still stops the start.
     *
     * @param adapters the outbox adapters that are beans themselves. A server role without the outbox has none, and
     *     there no declaration is checked against them
     */
    @Bean
    SmartInitializingSingleton declaredActionAdaptersCheck(
            DeclaredActionCatalog catalog, ObjectProvider<ActionAdapter> adapters, Connections connections) {
        return () -> {
            Set<ActionName> carried = adapters.stream()
                    .map(adapter -> new ActionName(adapter.kind().name()))
                    .collect(Collectors.toSet());
            var installed = connections.tools();
            catalog.requireAdapters(carried, tool -> {
                var connectable = installed.get(tool.path());
                return !carried.isEmpty() && connectable != null && connectable.turnedOn();
            });
        };
    }

    @Bean
    ActionAdapters declaredActionAdapters(
            DeclaredActionCatalog catalog,
            ActionSettings settings,
            ToolActionStore store,
            ConnectionLocks connections,
            OutboundEgressGuard egress,
            SilentModeQuery silentMode,
            ObjectMapper mapper) {
        List<ActionAdapter> adapters = catalog.kinds().values().stream()
                .<ActionAdapter>map(kind -> new DeclaredActionAdapter(
                        kind, catalog, settings, store, connections, egress, silentMode, mapper))
                .toList();
        return () -> adapters;
    }
}
