package de.tum.cit.aet.hephaestus.context.actions.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelJoinActions;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.LogCapture;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What one restore check logs, so that an operator sees each check that keeps the barrier up. */
class RestoreChecksTest extends BaseUnitTest {
    private static final UUID ID = UUID.randomUUID();
    private final RestoreCheckStore store = mock(RestoreCheckStore.class);

    @Test
    void shouldNameTheActionWithoutProviderTextWhenItsCheckProvesNothing() {
        when(store.settle(any(), any(), any(), any())).thenReturn(Optional.empty());

        try (var logs = new LogCapture(RestoreChecks.class)) {
            checks(new CheckResult.Unknown()).run(claim());

            assertThat(logs.events("restore.check.unknown"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsOnlyKeys("event.name", "action.id", "action.kind")
                            .containsEntry("action.id", ID.toString())
                            .containsEntry("action.kind", "SLACK_JOIN"));
            assertThat(logs.messagesAtLeast(Level.WARN)).containsExactly("Restore check proved nothing");
            assertThat(logs.events("restore.check.failed")).isEmpty();
        }
        verify(store).settle(eq(claim()), eq(new CheckResult.Unknown()), any(), any());
    }

    @Test
    void shouldLogNoUnknownCheckWhenTheCheckDecides() {
        when(store.settle(any(), any(), any(), any())).thenReturn(Optional.empty());

        try (var logs = new LogCapture(RestoreChecks.class)) {
            checks(new CheckResult.Absent()).run(claim());

            assertThat(logs.events("restore.check.unknown")).isEmpty();
        }
    }

    private RestoreChecks checks(CheckResult result) {
        var adapter = new ActionAdapter() {
            @Override
            public ActionKind kind() {
                return SlackChannelJoinActions.KIND;
            }

            @Override
            public void holdOwner(ActionRef action) {}

            @Override
            public void ended(ActionEnded ended) {}

            @Override
            public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
                return true;
            }

            @Override
            public @Nullable ActionStopReason switchedOff(
                    @Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
                return null;
            }

            @Override
            public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
                return InactiveWorkspace.ADAPTER_DECIDES;
            }

            @Override
            public ActionResult execute(ActionAttempt attempt) {
                throw new UnsupportedOperationException("A restore check never sends");
            }

            @Override
            public CheckResult check(ActionCheck check) {
                assertThat(OrganizationJobs.currentWorkspace()).contains(42L);
                return result;
            }
        };
        return new RestoreChecks(
                GaugeFixtures.organizations(),
                store,
                JsonMapper.builder().build(),
                List.of(adapter),
                new SimpleMeterRegistry());
    }

    private static RestoreCheckStore.CheckClaim claim() {
        return new RestoreCheckStore.CheckClaim(
                ID,
                42L,
                SlackChannelJoinActions.KIND,
                "slack_join:42:11:1",
                "slack_join:42:11:1",
                "{}",
                null,
                null,
                Instant.EPOCH,
                ID,
                1,
                false);
    }
}
