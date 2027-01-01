package de.tum.cit.aet.hephaestus.context.sync.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.context.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.context.sync.SyncTestSchedules;
import de.tum.cit.aet.hephaestus.context.sync.activity.ConnectionActivityRepository;
import java.util.List;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.transaction.support.TransactionTemplate;

@TestConfiguration(proxyBeanMethods = false)
public class SyncControllerTestConfiguration {

    @Bean
    SyncControllerTestDriver syncControllerTestDriver() {
        return new SyncControllerTestDriver(mock(ConnectionSyncStateProvider.class), mock());
    }

    @Bean
    @Primary
    SyncStatusService testSyncStatusService(
            SyncConnections syncConnections,
            SyncJobService syncJobService,
            SyncRunRepository rows,
            SyncRequests requests,
            TransactionTemplate transactions,
            SyncJobRepository syncJobRepository,
            ConnectionActivityRepository connectionActivityRepository,
            SyncControllerTestDriver driver) {
        // The controller and the worker must see the same runner. Run the worker on the request thread.
        when(driver.runner().schedule()).thenReturn("-");
        var schedules = SyncTestSchedules.of(syncConnections, Map.of(IntegrationKind.GITHUB, driver.runner()));
        var syncRuns = new SyncRuns(
                syncJobService,
                rows,
                syncJobRepository,
                syncConnections,
                requests,
                transactions,
                new TaskExecutorAdapter(Runnable::run),
                schedules);
        return new SyncStatusService(
                syncConnections,
                syncJobService,
                syncRuns,
                syncJobRepository,
                connectionActivityRepository,
                List.of(driver.stateProvider()),
                schedules,
                mock(WorkReferences.class));
    }

    public record SyncControllerTestDriver(ConnectionSyncStateProvider stateProvider, IntegrationSync<?, ?> runner) {}
}
