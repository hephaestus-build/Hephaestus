package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.AccountExportService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackDirectChanges;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackDirectChanges.Change;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/** A download that a person already has ends with the words in it, also while the runtime is away. */
class ExportsOfAWorkspaceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEAM = "T-exports";

    @Autowired
    private AccountExportService exports;

    @Autowired
    private SlackDirectChanges slack;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private SlackConnectionStrategy strategy;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private RuntimeClient runtime;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private Workspace affected;
    private Download first;
    private Download second;
    private Download withoutMentor;
    private Download elsewhere;

    private record Download(long account, long export) {}

    @BeforeEach
    void offerTheDownloads() {
        affected = createWorkspace(
                "affected-space", "Affected", "affected-org", AccountType.ORG, persistUser("affected-owner"));
        var other = createWorkspace("other-space", "Other", "other-org", AccountType.ORG, persistUser("other-owner"));
        first = download(affected, "First");
        second = download(affected, "Second");
        withoutMentor = ready(member(affected, "Without a personal session"));
        elsewhere = download(other, "Elsewhere");
        SlackThreadTestSupport.connect(connections, affected.getId(), TEAM);
        assertThat(isOffered(first)).isTrue();
        assertThat(isOffered(second)).isTrue();
        assertThat(isOffered(withoutMentor)).isTrue();
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .when(runtime)
                .post(anyString(), eq(affected.getId()), anyString(), anyString(), anyString(), any());
    }

    /** The message has no known sender, so it can be in the export of each person with a personal session there. */
    @Test
    void shouldEndTheDownloadsOfTheWorkspaceWhenAMessageWithoutAKnownSenderIsDeleted() {
        slack.changed(affected.getId(), TEAM, "D7", "1767225600.000001", Change.DELETE);
        assertOnlyTheMentorsOfTheWorkspaceLoseTheirDownload();
        assertEachMentorOfTheWorkspaceIsTold("unsaid");
    }

    @Test
    void shouldEndTheDownloadsOfTheWorkspaceWhenSlackIsDisconnected() {
        ConnectionFixtures.disconnect(
                connectionLifecycle,
                erasures,
                connections.findActive(affected.getId(), IntegrationKind.SLACK).orElseThrow(),
                Cause.byAccount(
                        "DISCONNECT",
                        "ADMIN",
                        first.account(),
                        UUID.randomUUID().toString(),
                        null),
                strategy);
        assertOnlyTheMentorsOfTheWorkspaceLoseTheirDownload();
        assertEachMentorOfTheWorkspaceIsTold("forget");
    }

    @Test
    void shouldEndTheDownloadsOfTheMembersWhenTheWorkspaceIsDeleted() {
        purgeIdle(lifecycle, affected.getWorkspaceSlug());
        // The file has records of the workspace also about a member who never talked to Hephaestus there.
        assertThat(List.of(first, second, withoutMentor)).noneMatch(this::isOffered);
        assertThat(isOffered(elsewhere)).isTrue();
    }

    /** The command reaches each session of the workspace, also when the runtime refuses the first one, and no other. */
    private void assertEachMentorOfTheWorkspaceIsTold(String kind) {
        for (var download : List.of(first, second))
            verify(runtime, timeout(10_000).atLeastOnce())
                    .post(
                            eq("event"),
                            eq(affected.getId()),
                            eq("session:" + Sessions.personal(affected.getId(), download.account())),
                            eq("system"),
                            anyString(),
                            argThat((JsonNode input) ->
                                    input.at("/body/kind").asString("").equals(kind)));
        verify(runtime, never())
                .post(anyString(), anyLong(), contains("/" + elsewhere.account()), anyString(), anyString(), any());
    }

    private void assertOnlyTheMentorsOfTheWorkspaceLoseTheirDownload() {
        assertThat(isOffered(first)).isFalse();
        assertThat(isOffered(second)).isFalse();
        assertThat(isOffered(withoutMentor)).isTrue();
        assertThat(isOffered(elsewhere)).isTrue();
    }

    private boolean isOffered(Download download) {
        return exports.downloadPayload(download.export(), PersonActFixture.self(download.account()))
                .isPresent();
    }

    private Download download(Workspace workspace, String name) {
        long account = member(workspace, name);
        owner.update(
                "INSERT INTO session(address,workspace_id,account_id) VALUES (?,?,?)",
                Sessions.personal(workspace.getId(), account),
                workspace.getId(),
                account);
        return ready(account);
    }

    private long member(Workspace workspace, String name) {
        var person = persistUser(name.toLowerCase(Locale.ROOT).replace(' ', '-'));
        return Objects.requireNonNull(ensureMembership(workspace, person, Membership.WorkspaceRole.MEMBER)
                .getAccountId());
    }

    private Download ready(long account) {
        long export = Objects.requireNonNull(owner.queryForObject(
                ReadyExportFence.CTE + """
                        INSERT INTO account_export(account_id, status, expires_at, payload)
                        SELECT ?, 'READY', ?, ? FROM fence RETURNING id
                        """,
                Long.class,
                account,
                account,
                Timestamp.from(Instant.now().plus(Duration.ofHours(1))),
                "{}".getBytes(UTF_8)));
        return new Download(account, export);
    }
}
