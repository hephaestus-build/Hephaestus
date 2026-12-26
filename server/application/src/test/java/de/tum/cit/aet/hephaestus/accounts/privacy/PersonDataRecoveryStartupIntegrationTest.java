package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatcher;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.kubernetes.KubernetesSandboxProperties;
import de.tum.cit.aet.hephaestus.operations.settings.RestoreBarrierEngagement;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.testconfig.IsolatedTests;
import de.tum.cit.aet.hephaestus.testconfig.OwnApplication;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAsyncConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.TestSecurityConfig;
import io.fabric8.kubernetes.client.KubernetesClient;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Starts the whole server with the profiles that the restore guide sets. The production profile brings its startup
 * guards, and its required settings carry the names that the chart sets.
 */
@Tag("integration")
@ResourceLock(providers = IsolatedTests.class)
class PersonDataRecoveryStartupIntegrationTest {

    /**
     * It has a database of its own, because a recovery holds the one restore barrier of its instance. It has no
     * double of the agent runtime or of a provider, so its start also proves that a server without agents resolves
     * every bean.
     */
    @SpringBootTest(
            webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {
                "DATABASE_URL=postgresql://localhost:5432/test",
                "DATABASE_USERNAME=test",
                "DATABASE_PASSWORD=test",
                "APPLICATION_HOST_URL=https://hephaestus.example.org",
                "HEPHAESTUS_AUTH_ISSUER=https://hephaestus.example.org",
                "HEPHAESTUS_AUTH_STATE_COOKIE_KEY=MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTIzNDU2Nzg5MDE=",
                "HEPHAESTUS_TRUSTED_PROXIES=127\\.0\\.0\\.1",
                "hephaestus.agent.image.reference=ghcr.io/hephaestus-build/agent@sha256:"
                        + "0000000000000000000000000000000000000000000000000000000000000000",
                // The test container has no TLS.
                "hephaestus.database.allow-insecure-remote=true",
                // Its database is a copy that is already migrated, with the changes of the context dev.
                "spring.liquibase.enabled=false",
                "spring.liquibase.contexts=dev",
                "hephaestus.llm.display-currency=",
                "hephaestus.email.from=noreply@hephaestus.test",
                RuntimeRole.SERVER_PROPERTY + "=true"
            })
    @ActiveProfiles({"test", "prod", "erasure-recovery"})
    @Import({Ordering.class, TestSecurityConfig.class, TestAsyncConfiguration.class})
    abstract static class Server {
        @DynamicPropertySource
        static void databaseAndManifest(DynamicPropertyRegistry registry) throws IOException {
            var database = PostgreSQLTestContainer.createApplicationDatabase("erasure_recovery_startup");
            registry.add("spring.datasource.url", database::jdbcUrl);
            registry.add("spring.datasource.username", database::username);
            registry.add("spring.datasource.password", database::password);

            var directory = Files.createTempDirectory("erasure-recovery-startup-");
            directory.toFile().deleteOnExit();
            var manifest = Files.writeString(
                    directory.resolve("manifest.json"),
                    "{\"version\":6,\"restorePoint\":\"2026-01-01T00:00:00Z\",\"noLaterFacts\":true,\"facts\":[]}");
            manifest.toFile().deleteOnExit();
            registry.add("hephaestus.privacy.recovery-manifest", manifest::toString);
        }
    }

    @Test
    void shouldBindTheRecoveryProfileAndCompleteBeforeSchedulersAndConsumersStart() {
        try (var server = OwnApplication.start(Server.class)) {
            assertThat(server.getEnvironment().matchesProfiles("prod & erasure-recovery"))
                    .isTrue();
            assertThat(server.getBean(PersonDataRecovery.class).isRunning()).isTrue();
            // Nothing of the agent runtime starts, so the server needs neither a cluster nor the metadata of its pod.
            for (Class<?> agents :
                    List.of(SandboxDispatcher.class, KubernetesSandboxProperties.class, KubernetesClient.class)) {
                assertThat(server.getBeanNamesForType(agents))
                        .as(agents.getSimpleName())
                        .isEmpty();
            }
            var observed = server.getBean(Observed.class);
            assertThat(observed.beforeRequests()).isTrue();
            assertThat(observed.beforeSchedulers()).isTrue();
            assertThat(observed.beforeConsumers()).isTrue();
        }
    }

    private record Observed(
            AtomicBoolean beforeRequests, AtomicBoolean beforeSchedulers, AtomicBoolean beforeConsumers) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class Ordering {
        @Bean
        Observed observed() {
            return new Observed(new AtomicBoolean(), new AtomicBoolean(), new AtomicBoolean());
        }

        @Bean
        ApplicationListener<WebServerInitializedEvent> beforeRequests(
                PersonDataRecovery recovery, RestoreBarrierEngagement engagement, Observed observed) {
            return event -> observed.beforeRequests().set(recovery.isRunning() && engagement.isRunning());
        }

        @Bean
        ApplicationListener<ContextRefreshedEvent> beforeSchedulers(
                PersonDataRecovery recovery, RestoreBarrierEngagement engagement, Observed observed) {
            return event -> observed.beforeSchedulers().set(recovery.isRunning() && engagement.isRunning());
        }

        @Bean
        ApplicationListener<ApplicationReadyEvent> beforeConsumers(
                PersonDataRecovery recovery, RestoreBarrierEngagement engagement, Observed observed) {
            return event -> observed.beforeConsumers().set(recovery.isRunning() && engagement.isRunning());
        }
    }
}
