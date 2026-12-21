package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.adapter.PersonalGoalRecoveryAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.operations.settings.RestoreBarrierEngagement;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnBackgroundWork;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.platform.runtime.ServerSchedulingConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

class RestoreBarrierEngagementIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationContext server;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private InstanceSettingsService settings;

    @Autowired
    private RestoreBarrier barrier;

    @Autowired
    private ActionExecutor executor;

    @TempDir
    Path directory;

    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    @BeforeEach
    void restoredDatabase() {
        databaseTestUtils.cleanDatabase();
        jdbc.update("INSERT INTO instance_settings (id, silent_mode_engaged) VALUES (1, false)");
        admit(first);
    }

    @AfterEach
    void clearRestore() {
        jdbc.update("DELETE FROM agent_action WHERE id IN (?, ?)", first, second);
        jdbc.update("DELETE FROM restore_barrier");
        jdbc.update("""
                UPDATE instance_settings SET restored_at = NULL, restore_point = NULL,
                    silent_mode_engaged = true, silent_mode_reason = NULL WHERE id = 1
                """);
    }

    @Test
    void shouldKeepTheSameBarrierAndCheckProgressWhenRecoveryRestarts() throws IOException {
        recover();
        var held = heldSince();
        var instance = settings.get();
        assertThat(instance.isSilentModeEngaged()).isTrue();
        assertThat(instance.getSilentModeReason()).isEqualTo("Database restore");
        jdbc.update("UPDATE agent_action SET checks = 2 WHERE id = ?", first);
        var progress = action(first);

        recover();

        assertThat(heldSince()).isEqualTo(held);
        assertThat(action(first)).isEqualTo(progress);
        assertThat(settings.get().getVersion()).isEqualTo(instance.getVersion());
    }

    @Test
    void shouldKeepALiftedBarrierWhenTheSameRecoveryStartsAgain() throws IOException {
        recover();
        var held = heldSince();
        jdbc.update("UPDATE agent_action SET restore_outcome = 'ABSENT', check_after = NULL WHERE id = ?", first);
        server.getBean(RestoreChecks.class).runDue();
        assertThat(barrier.isUp()).isFalse();

        recover();

        assertThat(heldSince()).isEqualTo(held);
        assertThat(barrier.isUp()).isFalse();
        assertThat(action(first)).containsEntry("restore_outcome", "ABSENT");
    }

    @Test
    void shouldMarkEveryLiveActionAgainWhenTheBackupHeldAnOlderBarrier() throws IOException {
        admit(second);
        jdbc.update("INSERT INTO restore_barrier (id, held_since) VALUES (1, now() - interval '1 day')");
        jdbc.update("""
                UPDATE agent_action SET restore_barrier_at = (SELECT held_since FROM restore_barrier WHERE id = 1),
                    restore_outcome = 'ABSENT', checks = 1 WHERE id IN (?, ?)
                """, first, second);
        settings.updateSilentMode(true, "Maintenance", null, null);
        var older = heldSince();

        recover();

        var held = heldSince();
        assertThat(held)
                .isAfter(older)
                .isAfterOrEqualTo(Objects.requireNonNull(settings.get().getRestoredAt()));
        assertThat(settings.get().getSilentModeReason()).isEqualTo("Maintenance");
        for (var id : new UUID[] {first, second}) {
            assertThat(action(id))
                    .containsEntry("restore_barrier_at", Timestamp.from(held))
                    .containsEntry("restore_outcome", "PENDING")
                    .containsEntry("checks", 0);
        }
    }

    @Test
    void shouldEngageNeitherHoldWhenReplayFails() throws IOException {
        try (var context = recovery(false)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("Erasure recovery is incomplete");
        }

        assertThat(jdbc.queryForList("SELECT held_since FROM restore_barrier WHERE id = 1", Timestamp.class))
                .isEmpty();
        assertThat(settings.get().getRestoredAt()).isNull();
        assertThat(settings.isSilentModeEngaged()).isFalse();
        assertThat(barrier.isUp()).isFalse();
        assertThat(action(first)).containsEntry("restore_barrier_at", null).containsEntry("restore_outcome", null);
    }

    @Test
    void shouldHoldTheFirstClaimWhenTheContextRefreshes() throws IOException {
        var tried = new AtomicBoolean();
        try (var context = recovery(true)) {
            // Spring activates scheduled methods on refresh. Try a claim at that boundary, without the initial delay.
            context.addApplicationListener(event -> {
                if (event instanceof ContextRefreshedEvent) {
                    assertThat(barrier.isUp()).isTrue();
                    executor.runDue();
                    assertThat(executor.runNow(first)).isEmpty();
                    tried.set(true);
                }
            });
            context.refresh();
            assertThat(context.getBeansOfType(ServerSchedulingConfig.class)).isEmpty();
            assertThat(tried).isTrue();
        }

        assertThat(barrier.isUp()).isTrue();
        assertThat(action(first))
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("attempts", 0);
    }

    private void recover() throws IOException {
        try (var context = recovery(true)) {
            context.refresh();
        }
    }

    /** Start just the recovery profile's beans against the same database on each boot. */
    private AnnotationConfigApplicationContext recovery(boolean noLaterFacts) throws IOException {
        var manifest = Files.writeString(directory.resolve("manifest.json"), """
                {"version":6,"restorePoint":"2026-01-01T00:00:00Z","noLaterFacts":%s,"facts":[]}
                """.formatted(noLaterFacts));
        var context = new AnnotationConfigApplicationContext();
        context.setParent(server);
        var environment = new MockEnvironment()
                .withProperty(RuntimeRole.SERVER_PROPERTY, "true")
                .withProperty(ConditionalOnBackgroundWork.PROPERTY, "false");
        environment.setActiveProfiles("erasure-recovery");
        context.setEnvironment(environment);
        context.registerBean(
                PersonDataRecoveryProperties.class,
                () -> new PersonDataRecoveryProperties(manifest.toString()),
                definition -> definition.setPrimary(true));
        context.register(
                RestoreBarrierEngagement.class,
                PersonDataRecovery.class,
                PersonalGoalRecoveryAdapter.class,
                RecoveryJournal.class,
                RecoveryResearchSteps.class,
                RecoverySteps.class,
                RecoveryWorkspaceSteps.class,
                RestoredOwnerContent.class,
                RestoredPersonErasures.class,
                ServerSchedulingConfig.class);
        return context;
    }

    private void admit(UUID id) {
        jdbc.update("""
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, state, payload,
                    max_attempts, next_attempt_at, created_at, updated_at)
                VALUES (?, 'FILE_ISSUE', ?, ?, ?, 'ADMITTED', '{}'::jsonb, 3, now(), now(), now())
                """, id, "lane:" + id, "key:" + id, "delivery:" + id);
    }

    private Instant heldSince() {
        return Objects.requireNonNull(
                        jdbc.queryForObject("SELECT held_since FROM restore_barrier WHERE id = 1", Timestamp.class))
                .toInstant();
    }

    private Map<String, @Nullable Object> action(UUID id) {
        return jdbc.queryForMap("""
                SELECT state, attempts, restore_barrier_at, restore_outcome, checks, check_after
                FROM agent_action WHERE id = ?
                """, id);
    }
}
