package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.operations.settings.RestoreBarrierEngagement;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/**
 * Starts the whole server with the profiles that the restore guide sets. The production profile brings its startup
 * guards, and its required settings carry the names that the chart sets.
 */
@ActiveProfiles({"prod", "erasure-recovery"})
@TestPropertySource(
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
            // The test container has no TLS, and the first test context migrates its database.
            "hephaestus.database.allow-insecure-remote=true",
            "spring.liquibase.enabled=true",
            "spring.liquibase.contexts=dev"
        })
@Import(PersonDataRecoveryStartupIntegrationTest.Ordering.class)
class PersonDataRecoveryStartupIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataRecovery recovery;

    @Autowired
    private Observed observed;

    @Autowired
    private Environment environment;

    @DynamicPropertySource
    static void recoveryManifest(DynamicPropertyRegistry registry) throws IOException {
        var directory = Files.createTempDirectory("erasure-recovery-startup-");
        directory.toFile().deleteOnExit();
        var manifest = Files.writeString(
                directory.resolve("manifest.json"),
                "{\"version\":6,\"restorePoint\":\"2026-01-01T00:00:00Z\",\"noLaterFacts\":true,\"facts\":[]}");
        manifest.toFile().deleteOnExit();
        registry.add("hephaestus.privacy.recovery-manifest", manifest::toString);
        registry.add(RuntimeRole.SERVER_PROPERTY, () -> "true");
    }

    // A real recovery also marks live rows left by earlier tests in the shared database.
    @AfterEach
    void clearBarrier(@Autowired JdbcTemplate jdbc) {
        jdbc.update("""
                UPDATE agent_action SET restore_outcome = NULL, restore_barrier_at = NULL, check_after = NULL,
                    check_leased_until = NULL, check_token = NULL
                WHERE ended_at IS NULL AND restore_barrier_at = (SELECT held_since FROM restore_barrier WHERE id = 1)
                """);
        jdbc.update("DELETE FROM restore_barrier");
    }

    @Test
    void shouldBindTheRecoveryProfileAndCompleteBeforeSchedulersAndConsumersStart() {
        assertThat(environment.matchesProfiles("prod & erasure-recovery")).isTrue();
        assertThat(recovery.isRunning()).isTrue();
        assertThat(observed.beforeRequests()).isTrue();
        assertThat(observed.beforeSchedulers()).isTrue();
        assertThat(observed.beforeConsumers()).isTrue();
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
