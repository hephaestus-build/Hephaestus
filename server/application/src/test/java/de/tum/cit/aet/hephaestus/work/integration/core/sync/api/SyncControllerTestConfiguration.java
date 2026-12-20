package de.tum.cit.aet.hephaestus.work.integration.core.sync.api;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.api.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.integration.core.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ConnectionSyncStateProvider;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.IntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.activity.ConnectionActivityRepository;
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
            List<ConnectionStrategy> connectionStrategies) {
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
                mock(IntegrationManifestRegistry.class));
    }

    public record SyncControllerTestDriver(ConnectionSyncStateProvider stateProvider, IntegrationSyncRunner runner) {}
}
