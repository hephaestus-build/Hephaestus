package de.tum.cit.aet.hephaestus.work.sync.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.WorkReferences;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.work.sync.activity.ConnectionActivityRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.transaction.support.TransactionTemplate;

@TestConfiguration(proxyBeanMethods = false)
public class SyncControllerTestConfiguration {

    @Bean
    SyncControllerTestDriver syncControllerTestDriver() {
        return new SyncControllerTestDriver(mock(ConnectionSyncStateProvider.class), mock(IntegrationSyncRunner.class));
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
            @Qualifier("syncJobExecutor") AsyncTaskExecutor taskExecutor,
            SyncControllerTestDriver driver) {
        // The controller and the worker must see the same runner. Run the worker on the request thread.
        when(driver.runner().kind()).thenReturn(IntegrationKind.GITHUB);
        when(driver.runner().schedule()).thenReturn(Optional.of("-"));
        var syncRuns = new SyncRuns(
                syncJobService,
                rows,
                syncJobRepository,
                syncConnections,
                requests,
                transactions,
                new TaskExecutorAdapter(Runnable::run),
                List.of(driver.runner()),
                new SimpleMeterRegistry(),
                new IntegrationManifestRegistry(List.of()));
        return new SyncStatusService(
                syncConnections,
                syncJobService,
                syncRuns,
                syncJobRepository,
                connectionActivityRepository,
                taskExecutor,
                List.of(driver.stateProvider()),
                List.of(driver.runner()),
                mock(SyncTargetProvider.class),
                mock(WorkReferences.class));
    }

    public record SyncControllerTestDriver(ConnectionSyncStateProvider stateProvider, IntegrationSyncRunner runner) {}
}
