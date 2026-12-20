package de.tum.cit.aet.hephaestus.work.sync.api;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.api.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.spi.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.work.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.activity.ConnectionActivityRepository;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.task.AsyncTaskExecutor;

@TestConfiguration(proxyBeanMethods = false)
public class SyncControllerTestConfiguration {

    @Bean
    SyncControllerTestDriver syncControllerTestDriver() {
        return new SyncControllerTestDriver(mock(ConnectionSyncStateProvider.class), mock(IntegrationSyncRunner.class));
    }

    @Bean
    @Primary
    SyncStatusService testSyncStatusService(
            ConnectionAdminService connectionAdminService,
            ConnectionQueries connectionQueries,
            SyncJobService syncJobService,
            SyncJobRepository syncJobRepository,
            ConnectionActivityRepository connectionActivityRepository,
            @Qualifier("syncJobExecutor") AsyncTaskExecutor taskExecutor,
            SyncControllerTestDriver driver,
            List<ConnectionStrategy> connectionStrategies,
            IntegrationManifestRegistry manifests) {
        return new SyncStatusService(
                connectionAdminService,
                connectionQueries,
                syncJobService,
                syncJobRepository,
                connectionActivityRepository,
                taskExecutor,
                List.of(driver.stateProvider()),
                List.of(driver.runner()),
                mock(SyncTargetProvider.class),
                connectionStrategies,
                manifests);
    }

    public record SyncControllerTestDriver(ConnectionSyncStateProvider stateProvider, IntegrationSyncRunner runner) {}
}
