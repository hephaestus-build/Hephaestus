package de.tum.cit.aet.hephaestus.work.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SyncJobZombieSweeperTest extends BaseUnitTest {
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(SyncJobZombieSweeper.class);

    @ParameterizedTest
    @ValueSource(strings = {"specs", "cds-training"})
    void shouldNotRequireDatabaseServicesInBuildProfiles(String profile) {
        runner.withPropertyValues("spring.profiles.active=" + profile)
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SyncJobZombieSweeper.class));
    }

    @Test
    void shouldNotRequireDatabaseServicesWithoutTheServerRole() {
        runner.withPropertyValues("hephaestus.runtime.server.enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(SyncJobZombieSweeper.class));
    }

    @Test
    void shouldReapAbandonedJobsWhenTheServerIsReady() {
        var service = mock(SyncJobService.class);
        var runs = mock(SyncRuns.class);
        var kinds = Set.of(IntegrationKind.GITHUB);
        when(runs.kindsThatDoNotContinue()).thenReturn(kinds);
        runner.withBean(SyncJobService.class, () -> service)
                .withBean(SyncRuns.class, () -> runs)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(SyncJobZombieSweeper.class);
                    context.publishEvent(mock(ApplicationReadyEvent.class));
                    verify(service).reapAbandonedJobs(kinds);
                });
    }
}
