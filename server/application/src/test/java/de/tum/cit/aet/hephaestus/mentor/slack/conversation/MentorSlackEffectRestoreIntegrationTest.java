package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreBarrier;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreChecks;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackHephaestusUiLinks;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.RestoreReadback;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * The restore barrier over live mentor effects, against PostgreSQL: each one is read back in Slack by its delivery key,
 * ends when Slack proves its effect, and keeps the barrier while Slack cannot be read. The barrier is instance-wide, so
 * each test sets aside the live rows that earlier tests left, and lowers the barrier when it ends.
 */
class MentorSlackEffectRestoreIntegrationTest extends BaseIntegrationTest {
    private static final long WORKSPACE = 997_982L;
    private static final Route ROUTE =
            new Route(Transport.SLACK, "T1", "D1", null, "100.000001", WORKSPACE, 42L, 9L, "U1");

    @Autowired
    private AgentActions actions;

    @Autowired
    private RestoreBarrier barrier;

    @Autowired
    private ModelLinkHosts linkHosts;

    @Autowired
    private WorkspaceSummaryQuery workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private ApplicationContext context;

    private final MentorEffectProof runtime = mock();
    private final SlackMessageService.BoundRoute bound = mock();

    @AfterEach
    void lowerTheBarrier() {
        jdbc.update(
                "UPDATE agent_action SET restore_outcome = NULL, restore_barrier_at = NULL, check_after = NULL,"
                        + " check_leased_until = NULL, check_token = NULL WHERE ended_at IS NULL AND restore_outcome IS NOT NULL");
        jdbc.update("DELETE FROM restore_barrier");
    }

    @Test
    void shouldEndAPostedOriginalAndADoneRetractAndLiftTheBarrier() {
        workspace();
        UUID original = live(EffectKind.ANSWER, "original-key", null);
        String removedPost = SlackTs.ofInstant(Instant.now().minus(Duration.ofHours(1)));
        UUID retract = live(EffectKind.RETRACT, "removed-key", removedPost);
        when(bound.readPost("original-key", MentorSlackWire.READBACK_PAGES))
                .thenReturn(new SlackMessageService.Matches(List.of("101.000001"), false));
        when(bound.readPost("removed-key", MentorSlackWire.READBACK_PAGES))
                .thenReturn(new SlackMessageService.Matches(List.of(), false));
        raise(List.of(original, retract));

        restoreChecks().runDue();

        assertThat(row(original))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry("readback_ref", "101.000001");
        assertThat(row(retract))
                .containsEntry("state", "DONE")
                .containsEntry("restore_outcome", "FOUND")
                .containsEntry("readback_ref", removedPost);
        verify(runtime).settleAction(original, new EffectOutcome.Delivered("101.000001"));
        verify(runtime).settleAction(retract, new EffectOutcome.Delivered(removedPost));
        verify(bound, never()).post(anyList(), anyString(), any(DeliveryKeys.SlackPayload.class), any());
        verify(bound, never()).delete(anyString(), any());

        restoreChecks().runDue();

        assertThat(barrier.isUp()).isFalse();
    }

    @Test
    void shouldKeepTheBarrierAndTheEffectPendingWhileSlackCannotBeRead() {
        workspace();
        UUID original = live(EffectKind.RECEIPT, "unread-key", null);
        when(bound.readPost("unread-key", MentorSlackWire.READBACK_PAGES))
                .thenThrow(new SlackSendException(WORKSPACE, "D1", "ratelimited", 30_000));
        raise(List.of(original));

        restoreChecks().runDue();
        restoreChecks().runDue();

        assertThat(row(original))
                .containsEntry("state", "ADMITTED")
                .containsEntry("restore_outcome", "PENDING")
                .containsEntry("attempts", 0)
                .containsEntry("checks", 1);
        assertThat(barrier.isUp()).isTrue();
        verify(runtime, never()).settleAction(any(), any());
    }

    /** A token that the restore brought back but Slack revoked never reads again, so it holds no send. */
    @Test
    void shouldEndAnEffectWhoseTokenSlackRevokedAndLiftTheBarrier() {
        workspace();
        UUID original = live(EffectKind.ANSWER, "revoked-key", null);
        when(bound.readPost("revoked-key", MentorSlackWire.READBACK_PAGES))
                .thenThrow(new SlackSendException(WORKSPACE, "D1", "token_revoked"));
        raise(List.of(original));

        restoreChecks().runDue();

        assertThat(row(original))
                .containsEntry("state", "UNCERTAIN")
                .containsEntry("restore_outcome", "UNPROVEN")
                .containsEntry("restore_reason", "token_revoked");
        verify(runtime).settleAction(original, new EffectOutcome.Unconfirmed());

        restoreChecks().runDue();

        assertThat(barrier.isUp()).isFalse();
    }

    /** A live action of an effect whose source time is before any barrier, and what Slack is read for. */
    private UUID live(EffectKind kind, String postKey, @Nullable String receipt) {
        var ref = new EffectRef(UUID.randomUUID());
        String key = "test-effect:" + ref.effectId();
        UUID action = actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.MENTOR_EFFECT,
                WORKSPACE,
                key,
                key,
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", ref.effectId().toString()),
                new ActionRequest.Options(null, 3, null, null, new RestoreScope.SourceTime(Instant.EPOCH))));
        when(runtime.restoreReadback(ref)).thenReturn(Optional.of(new RestoreReadback(kind, ROUTE, postKey, receipt)));
        return action;
    }

    /** Raises the barrier as a restore does, and sets aside the live rows that earlier tests left. */
    private void raise(List<UUID> ours) {
        ActionTestSupport.raiseBarrier(context, adapter());
        jdbc.update(
                "UPDATE agent_action SET restore_outcome = 'REPEATS', check_after = NULL"
                        + " WHERE restore_outcome = 'PENDING' AND NOT (CAST(id AS text) = ANY (string_to_array(?, ',')))",
                String.join(",", ours.stream().map(UUID::toString).toList()));
    }

    private RestoreChecks restoreChecks() {
        return ActionTestSupport.restoreChecksWith(context, adapter());
    }

    private MentorSlackEffectAdapter adapter() {
        SlackMessageService slack = mock();
        when(slack.bind(eq(ROUTE), any())).thenReturn(Optional.of(bound));
        return new MentorSlackEffectAdapter(
                provider(slack),
                provider(mock(SlackHephaestusUiLinks.class)),
                provider(runtime),
                linkHosts,
                workspaces,
                context.getBean(ObjectMapper.class),
                Clock.systemUTC(),
                transactions);
    }

    private static <T> ObjectProvider<T> provider(T value) {
        ObjectProvider<T> provider = mock();
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    private Map<String, @Nullable Object> row(UUID id) {
        return jdbc.queryForMap(
                "SELECT state, restore_outcome, restore_reason, readback_ref, attempts, checks FROM agent_action WHERE id = ?",
                id);
    }

    private void workspace() {
        // Its slug is reserved on insert, so the row is added once rather than upserted.
        Long existing = jdbc.queryForObject("SELECT count(*) FROM workspace WHERE id = ?", Long.class, WORKSPACE);
        if (existing == null || existing == 0) jdbc.update("""
                    INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
                    VALUES (?, 'mentor-restore-check', 'Mentor restore check', 'mentor-restore-check', 'ORG', 'ACTIVE')
                    """, WORKSPACE);
    }
}
