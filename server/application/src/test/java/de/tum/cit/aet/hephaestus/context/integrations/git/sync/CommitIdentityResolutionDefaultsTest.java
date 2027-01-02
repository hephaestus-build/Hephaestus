package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeProvider;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitErasure;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityResolutionProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityResolutionService;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitAccountQuestionRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

class CommitIdentityResolutionDefaultsTest extends BaseUnitTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Defaults.class)
            .withBean(OrganizationJobs.class, () -> mock(OrganizationJobs.class))
            .withBean(GitAccountQuestionRepository.class, () -> mock(GitAccountQuestionRepository.class))
            .withBean(ProviderCredentialPauseRepository.class, () -> mock(ProviderCredentialPauseRepository.class))
            .withBean(ActiveConnections.class, () -> mock(ActiveConnections.class))
            .withBean(ActiveConnections.ConnectionStatus.class, () -> mock(ActiveConnections.ConnectionStatus.class))
            .withBean(CommitIdentityResolutionService.class, () -> mock(CommitIdentityResolutionService.class))
            .withBean(CommitErasure.class, () -> mock(CommitErasure.class))
            .withBean(IdentityProviderLookup.class, () -> mock(IdentityProviderLookup.class))
            .withBean(RepositoryScopeProvider.class, () -> mock(RepositoryScopeProvider.class))
            .withBean(StoredWorkReader.class, () -> mock(StoredWorkReader.class))
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new);

    @Test
    void aggregatesTheActiveQueuesAfterStartupWithoutKeepingDepartedOrganizations() {
        runner.run(context -> {
            var job = context.getBean(CommitIdentityResolutionJob.class);
            var organizations = context.getBean(OrganizationJobs.class);
            var queue = context.getBean(GitAccountQuestionRepository.class);
            var origins = context.getBean(IdentityProviderLookup.class);
            var waiting = context.getBean(MeterRegistry.class)
                    .get(ScmMetrics.COMMIT_IDENTITY_WAITING_FOR_CONNECTION)
                    .gauge();
            verifyNoInteractions(queue);
            var first = new OrganizationContext(1, "one.example.org", true);
            var second = new OrganizationContext(2, "two.example.org", false);
            when(organizations.active()).thenReturn(List.of(first, second)).thenReturn(List.of(second));
            when(origins.requireByIds(Set.of(3L)))
                    .thenReturn(Map.of(
                            3L,
                            new IdentityProviderLookup.Provider(
                                    3, IdentityProviderType.GITLAB, "https://gitlab.example.org")));
            var repository = mock(GitAccountQuestionRepository.PendingRepository.class);
            when(repository.getServerId()).thenReturn(3L);
            when(repository.getRepositoryId()).thenReturn(4L);
            when(repository.getNativeId()).thenReturn(5L);
            when(repository.getEmails())
                    .thenAnswer(call -> OrganizationJobs.requireCurrent().id() * 2);
            when(queue.findPendingRepositories()).thenReturn(List.of(repository));
            job.measureAtStartup();
            assertThat(waiting.value()).isEqualTo(6);
            job.measureAtStartup();
            assertThat(waiting.value()).isEqualTo(4);
            assertThat(OrganizationContext.current()).isEmpty();
        });
    }

    @Test
    void shouldEnableTheJobWithoutAnInstanceSwitch() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(CommitIdentityResolutionJob.class);
            assertThat(context.getBean(CommitIdentityResolutionProperties.class).enabled())
                    .isTrue();
            assertThat(context.getBean(CommitIdentityResolutionProperties.class).batchSize())
                    .isEqualTo(50);
        });
    }

    @Test
    void shouldKeepTheExplicitOffSwitch() {
        runner.withPropertyValues("hephaestus.commit-identity-resolution.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(CommitIdentityResolutionJob.class);
                    assertThat(context.getBean(CommitIdentityResolutionProperties.class)
                                    .enabled())
                            .isFalse();
                });
    }

    @Test
    void shouldKeepTheJobOutOfANonServerRuntime() {
        runner.withPropertyValues(RuntimeRole.SERVER_PROPERTY + "=false")
                .run(context -> assertThat(context).doesNotHaveBean(CommitIdentityResolutionJob.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"specs", "cds-training"})
    void shouldKeepBuildProfilesFromReadingTheRepairQueue(String profile) {
        runner.withPropertyValues("spring.profiles.active=" + profile)
                .run(context -> assertThat(context).doesNotHaveBean(CommitIdentityResolutionJob.class));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CommitIdentityResolutionProperties.class)
    @Import(CommitIdentityResolutionJob.class)
    static class Defaults {}
}
