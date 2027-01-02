package de.tum.cit.aet.hephaestus.context.actions.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions.Source;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** An uncertain action in a tool can be looked up once more, and nothing sends it again. */
class UnconfirmedActionIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final Duration LEASE = Duration.ofMinutes(5);

    @Autowired
    private UnconfirmedActions unconfirmed;

    @Autowired
    private ActionStore store;

    @Autowired
    private IntegrationOutbox outbox;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate rows;

    private final List<ActionEnded> ended = new ArrayList<>();
    private long workspace;
    private long other;
    private long connection;

    @BeforeEach
    void connect() {
        unconfirmed = fixtureSql.asWorkspaceCaller(unconfirmed);
        String unique = UUID.randomUUID().toString().substring(0, 8);
        var owner = persistUser("unconfirmed-" + unique);
        workspace = createWorkspace("unconfirmed-a-" + unique, "A", "org-a-" + unique, AccountType.ORG, owner)
                .getId();
        other = createWorkspace("unconfirmed-b-" + unique, "B", "org-b-" + unique, AccountType.ORG, owner)
                .getId();
        var slack = ConnectionFixtures.slack(
                workspace, new SlackConfig("T" + unique.toUpperCase(Locale.ROOT), "UBOT", null, "Slack", null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        connection = Objects.requireNonNull(connections.saveAndFlush(slack).getId());
    }

    @Test
    void shouldListAnUncertainActionOnlyForItsConnectionAndKeepItWithoutAnAnswer() {
        UUID id = uncertain("first", null);

        assertThat(unconfirmed.list(workspace, connection, null, 10).content())
                .singleElement()
                .satisfies(action -> {
                    assertThat(action.id()).isEqualTo(id);
                    assertThat(action.itemId()).isEqualTo(7);
                    assertThat(action.undo()).isFalse();
                });
        assertThat(unconfirmed.list(other, connection, null, 10).content()).isEmpty();
        assertThatThrownBy(() -> unconfirmed.check(other, connection, id)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> unconfirmed.check(workspace, connection + 1, id))
                .isInstanceOf(EntityNotFoundException.class);

        // The connection has no token, so its provider gives no answer.
        assertThat(unconfirmed.check(workspace, connection, id))
                .isEqualTo(UnconfirmedActionController.UnconfirmedActionResult.UNKNOWN);
        assertThat(state(id)).containsEntry("state", "UNCERTAIN").containsEntry("kept", true);
    }

    @Test
    void shouldPageFromTheOldestAction() {
        UUID first = uncertain("first", null);
        UUID second = uncertain("second", null);

        var page = unconfirmed.list(workspace, connection, null, 1);
        assertThat(page.content())
                .singleElement()
                .satisfies(action -> assertThat(action.id()).isEqualTo(first));
        var next =
                unconfirmed.list(workspace, connection, UUID.fromString(Objects.requireNonNull(page.nextCursor())), 1);
        assertThat(next.content())
                .singleElement()
                .satisfies(action -> assertThat(action.id()).isEqualTo(second));
        assertThat(next.nextCursor()).isNull();
    }

    @Test
    void shouldRecordOnceWhatTheProviderProved() {
        UUID found = uncertain("found", null);
        UUID absent = uncertain("absent", null);

        assertThat(prove(found, new CheckResult.Found("{\"parts\":[]}"))).isTrue();
        assertThat(prove(found, new CheckResult.Absent())).isFalse();
        assertThat(prove(absent, new CheckResult.Absent())).isTrue();

        assertThat(state(found))
                .containsEntry("state", "DONE")
                .containsEntry("seen", "PRESENT")
                .containsEntry("readback_ref", "{\"parts\":[]}")
                .containsEntry("kept", false);
        assertThat(state(absent))
                .containsEntry("state", "FAILED")
                .containsEntry("stop_reason", "ABSENT")
                .containsEntry("seen", "NOTHING")
                .containsEntry("kept", false);
        assertThat(ended).extracting(ActionEnded::state).containsExactly(ActionState.DONE, ActionState.FAILED);
        assertThat(unconfirmed.list(workspace, connection, null, 10).content()).isEmpty();
    }

    @Test
    void shouldKeepNoMessageToOnePersonAndClearTheOthersAfterTheRetention() {
        UUID personal = uncertain("personal", accountId(persistUser("unconfirmed-member-" + UUID.randomUUID())));
        UUID old = uncertain("old", null);
        assertThat(state(personal)).containsEntry("state", "UNCERTAIN").containsEntry("kept", false);

        OrganizationJobs.workspace(workspace)
                .run(() -> transactions.executeWithoutResult(status -> {
                    // An ended action is immutable, so only the clock of the test moves it back.
                    rows.execute("SET LOCAL session_replication_role = replica");
                    rows.update("UPDATE agent_action SET ended_at = now() - interval '31 days' WHERE id = ?", old);
                }));
        store.deleteEnded(Duration.ofDays(30));

        assertThat(state(old)).containsEntry("state", "UNCERTAIN").containsEntry("kept", false);
        assertThat(unconfirmed.list(workspace, connection, null, 10).content()).isEmpty();
    }

    private boolean prove(UUID id, CheckResult.Decision proof) {
        return store.prove(new ActionRef(id, workspace, outbox.kind(), "key"), proof, ended::add)
                .isPresent();
    }

    private Map<String, @Nullable Object> state(UUID id) {
        return rows.queryForMap(
                "SELECT state, stop_reason, seen, readback_ref, payload IS NOT NULL AS kept FROM agent_action WHERE id = ?",
                id);
    }

    private UUID uncertain(String key, @Nullable Long person) {
        var owner = new Principal(workspace, connection, 1, "slack", "team", "bot");
        var cause = new Cause(new Receiver(workspace, connection), Optional.empty(), key, Instant.now());
        var source = person == null
                ? new Source(
                        owner,
                        cause,
                        "session",
                        key,
                        "7",
                        Optional.empty(),
                        new State(new ProviderVersion("v1"), "team", "latest", "open"),
                        "slack.comment",
                        key,
                        false,
                        List.of(Set.<Finding>of()))
                : new Source(
                        owner,
                        cause,
                        "personal",
                        key,
                        null,
                        Optional.empty(),
                        null,
                        "slack.direct",
                        key,
                        false,
                        List.of(Set.<Finding>of()),
                        person);
        var payload = mapper.valueToTree(new IntegrationOutbox.Payload(source, mapper.createObjectNode(), false, 0L));
        UUID admitted = store.enqueue(ActionRequest.keyedByIdempotency(
                outbox.kind(),
                workspace,
                source.id(false),
                source.id(false),
                payload,
                new ActionRequest.Options(person, 3, null, null, new RestoreScope.SourceTime(Instant.now()))));
        var claim = store.claim(admitted, LEASE).orElseThrow();
        assertThat(store.beginWrite(claim, Duration.ofSeconds(1), () -> true, () -> true))
                .isTrue();
        store.settle(claim, new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED), ignored -> {});
        return claim.id();
    }
}
