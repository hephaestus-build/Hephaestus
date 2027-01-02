package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.slack.api.model.view.View;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client.LocalSlack;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential.SlackGrants;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.LocalSlackMessages;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.EphemeralMessage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.HomeView;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.Outgoing;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService.Reader;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The workspace, its connection and the Slack gateway are real; Slack is a stand-in that names each call. */
class SlackInactiveWorkspaceIntegrationTest extends BaseIntegrationTest {
    private static final Outgoing ANSWER = new Outgoing("C1", null, List.of(), "answer", null);

    private final String team =
            "T" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT);
    private final CopyOnWriteArrayList<String> called = new CopyOnWriteArrayList<>();

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private SlackGrants grants;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private long workspace;
    private MockWebServer slackApi;
    private LocalSlackMessages messages;

    @BeforeEach
    void connect() throws IOException {
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("inactive-" + UUID.randomUUID()))
                .getId());
        var connection = ConnectionFixtures.slack(workspace, new SlackConfig(team, "UBOT", null, "Slack", null));
        connection.setCredentials(new BearerToken("xoxb-" + team, null), converter);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        slackApi = new MockWebServer();
        slackApi.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                called.add(request.getUrl().encodedPath().substring("/api/".length()));
                return new MockResponse.Builder()
                        .addHeader("Content-Type", "application/json")
                        .body(
                                "{\"ok\":true,\"channel\":\"C1\",\"ts\":\"101.000001\",\"messages\":[],\"has_more\":false}")
                        .build();
            }
        });
        slackApi.start();
        messages = new LocalSlackMessages(grants, LocalSlack.calls(slackApi, grants));
    }

    @AfterEach
    void close() {
        messages.close();
        slackApi.close();
    }

    @ParameterizedTest
    @EnumSource(value = WorkspaceStatus.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void shouldReachSlackForNothingButWhatAPersonIsOwedAndTheReadbackAfterARestore(WorkspaceStatus status) {
        become(status);

        assertRefused(() -> messages.postAdmitted(workspace, ANSWER, () -> true));
        assertRefused(() -> messages.joinPublicChannel(workspace, "C1"));
        assertRefused(() -> messages.publishHomeView(
                workspace, team, "U1", new HomeView(View.builder().build(), null), ConnectionPurpose.WORK, () -> true));
        assertThat(messages.isConnected(workspace)).isFalse();
        assertThat(messages.connection(workspace)).isEmpty();
        assertThat(called).isEmpty();

        messages.deleteOwnMessage(workspace, team, "C1", "101.000001", ConnectionPurpose.PERSON_ERASURE, () -> true);
        messages.sendEphemeralForTeam(
                workspace,
                team,
                new Reader("C1", "U1"),
                new EphemeralMessage(List.of(), "Your choice is stored."),
                ConnectionPurpose.CONSENT_WITHDRAWAL,
                () -> true);
        messages.readOwnMessages(
                new SlackMessageService.History(workspace, team, "C1", null, "100.0"),
                ConnectionPurpose.RESTORE_READBACK,
                _ -> true);
        assertThat(called).containsExactly("chat.delete", "chat.postEphemeral", "conversations.history");
    }

    @Test
    void shouldPostAnAnswerAndReadAChannelWhileGitHubSuspendsTheApp() {
        var github = new Connection(workspace, IntegrationKind.GITHUB, new GitHubAppConfig(System.nanoTime(), null));
        ConnectionFixtures.reachState(github, ConnectionState.ACTIVE);
        long githubId = Objects.requireNonNull(connections.saveAndFlush(github).getId());
        problems.report(githubId, workspace, ConnectionProblemType.PROVIDER_SUSPENDED, false);

        assertThat(messages.postAdmitted(workspace, ANSWER, () -> true).ts()).isEqualTo("101.000001");
        messages.fetchHistoryPage(messages.connection(workspace).orElseThrow(), "C1", "100.0", "102.0", null, 10);

        assertThat(called).containsExactly("chat.postMessage", "conversations.history");
    }

    @Test
    void shouldSendNothingWhenTheSuspensionCommitsAfterTheConnectionWasFound() {
        var found = messages.connection(workspace).orElseThrow();
        become(WorkspaceStatus.SUSPENDED);

        assertRefused(() -> messages.fetchMemberPage(found, "C1", null, 10));
        assertThat(called).isEmpty();

        become(WorkspaceStatus.ACTIVE);
        assertThat(messages.postAdmitted(workspace, ANSWER, () -> true).ts()).isEqualTo("101.000001");
    }

    private void become(WorkspaceStatus status) {
        jdbc.update("UPDATE workspace SET status = ? WHERE id = ?", status.name(), workspace);
    }

    private static void assertRefused(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        SlackSendException.class,
                        refused -> assertThat(refused.isNotConnected()).isTrue());
    }
}
