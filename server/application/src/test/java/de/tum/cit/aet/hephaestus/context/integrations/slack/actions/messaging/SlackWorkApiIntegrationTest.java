package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.slack.api.model.File;
import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.evidence.pin.InMemoryEvidenceObjects;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@Import(InMemoryEvidenceObjects.class)
class SlackWorkApiIntegrationTest extends ToolWorkContract {
    private static final String TEAM = "TCONTRACT";
    private static final String CHANNEL = "CCONTRACT";

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private MessageRequests requests;

    @Autowired
    private IdentityRepository identities;

    private SlackMonitoredChannelRepository channels;

    private SlackThreadRepository threads;

    private SlackMessageRepository messages;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures,
            SlackMonitoredChannelRepository channels,
            SlackThreadRepository threads,
            SlackMessageRepository messages) {
        this.channels = fixtures.asWorkspaceCaller(channels);
        this.threads = fixtures.asWorkspaceCaller(threads);
        this.messages = fixtures.asWorkspaceCaller(messages);
    }

    @Autowired
    private SlackMessageService slack;

    @Override
    protected IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    protected List<Type> types() {
        return List.of(new Type("slack.thread", "/work/slack/threads", false));
    }

    @Override
    protected Noun noun() {
        return new Noun("/work/slack/channels", "channel", "channelId");
    }

    @Override
    protected Set<String> missing() {
        return Set.of();
    }

    /** Both members have an account in the Slack workspace, and only the reader is in the private channel. */
    @Override
    protected Work prepare() {
        var user = persistUser("testuser");
        var other = persistUser("mentor");
        var workspace = createWorkspace("slack-contract", "Contract", "slack-contract", AccountType.ORG, user);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        long ws = workspace.getId();
        long reader = accountId(user);
        long stranger = accountId(other);
        var connection = ConnectionFixtures.slack(ws, new SlackConfig(TEAM, "UBOT", null, "Slack", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long source =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        ConnectionFixtures.storeToken(tokens, connections, ws, IntegrationKind.SLACK, "fixture");
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(ws);
        channel.setServerId(WorkFixtures.slackServer(ws));
        channel.setConnectionId(source);
        channel.setSlackTeamId(TEAM);
        channel.setSlackChannelId(CHANNEL);
        channel.setChannelName("engineering");
        channel.setConsentState(SlackMonitoredChannel.ConsentState.ACTIVE);
        channel.setConsentAnnouncementId(UUID.randomUUID());
        channel.setConsentAnnouncedAt(Instant.EPOCH);
        channel.setIngestAfter(Instant.EPOCH);
        channels.saveAndFlush(channel);
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> gitProviderRepository.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        link(reader, provider, TEAM, "U1");
        link(stranger, provider, TEAM, "U2");
        var grant =
                requests.findWithBot(ws, source, TEAM, ConnectionPurpose.WORK).orElseThrow();
        when(slack.channelAccess(grant, CHANNEL)).thenReturn(SlackMessageService.ChannelAccess.PRIVATE);
        when(slack.standing(grant, "U1")).thenReturn(SlackMessageService.Standing.MEMBER);
        when(slack.standing(grant, "U2")).thenReturn(SlackMessageService.Standing.MEMBER);
        when(slack.memberPageOnce(grant, CHANNEL, null, 200))
                .thenReturn(new SlackMessageService.MemberPage(List.of("U1"), null));

        for (var member : List.of("U1", "U2"))
            WorkspaceTestFixtures.inWorkspace(
                    fixtureRows,
                    ws,
                    bound -> bound.update(
                            "INSERT INTO slack.team_member(workspace_id,connection_id,slack_team_id,slack_user_id,guest) VALUES (?,?,?,?,false)",
                            ws,
                            source,
                            TEAM,
                            member));
        WorkspaceTestFixtures.inWorkspace(
                fixtureRows,
                ws,
                bound -> bound.update(
                        "INSERT INTO slack.channel_member(workspace_id,connection_id,slack_team_id,slack_channel_id,slack_user_id) VALUES (?,?,?,?,'U1')",
                        ws,
                        source,
                        TEAM,
                        CHANNEL));
        fixtureRows.update(
                "UPDATE slack.channel SET team_members_complete=true,members_complete=true,readers_notice_at=now() WHERE workspace_id=? AND connection_id=?",
                ws,
                source);

        String root = Instant.now().minusSeconds(86_400).getEpochSecond() + ".000001";
        OrganizationJobs.workspace(ws).run(() -> {
            messages.insertIfAbsent(ws, TEAM, CHANNEL, root, null, "U1", reader, "Can we retry a failed export?");
            threads.upsertOnMessage(ws, TEAM, CHANNEL, root, root, reader);
        });
        var thread = threads.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(ws, TEAM, CHANNEL, root)
                .orElseThrow();
        var item = new ItemRef(ws, thread.getItemId(), ThreadEvents.THREAD, source);
        return new Work("slack-contract", reader, stranger, Map.of("slack.thread", Long.toString(item.itemId())));
    }

    @Override
    protected boolean showsPeopleWhoChoseNoAi() {
        return false;
    }

    @Override
    protected Said said() {
        var work = prepare();
        var item = Objects.requireNonNull(work.items().get("slack.thread"));
        long workspace = workspaceId(work);
        var connection = connections.findByWorkspaceId(workspace).getFirst();
        var thread = threads.findAll().getFirst();
        String words = "The export needs a new token.";
        var root = thread.getSlackThreadTs();
        var reply = Instant.now().minusSeconds(80_000).getEpochSecond() + ".000002";
        OrganizationJobs.workspace(workspace).run(() -> {
            messages.insertIfAbsent(workspace, TEAM, CHANNEL, reply, root, "U2", work.stranger(), words);
            threads.upsertOnMessage(workspace, TEAM, CHANNEL, root, reply, work.stranger());
        });
        return new Said(
                work,
                Objects.requireNonNull(connection.getId()),
                Address.item("slack.thread", item).parts(PartType.COMMENT),
                words);
    }

    /** Slack keeps a file with its message, so the copy of the thread does not have it. */
    @Override
    protected Whole whole() {
        var said = said();
        var stored = OrganizationJobs.workspace(workspaceId(said.work())).call(messages::findAll).stream()
                .sorted(Comparator.comparing(SlackMessage::getSlackTs))
                .map(row -> {
                    var message = new Message();
                    message.setTs(row.getSlackTs());
                    message.setThreadTs(row.getSlackThreadTs());
                    message.setUser(row.getAuthorSlackUserId());
                    message.setText(row.getText());
                    return message;
                })
                .toList();
        var file = new File();
        file.setId("F1");
        file.setUser(stored.getFirst().getUser());
        file.setUserTeam(TEAM);
        file.setGroups(List.of(CHANNEL));
        file.setFileAccess("visible");
        file.setMode("hosted");
        file.setName("export log");
        file.setFiletype("text");
        file.setSize(195);
        stored.getFirst().setFiles(List.of(file));
        when(slack.currentPage(any(), eq(CHANNEL), any(), any(), any()))
                .thenReturn(Optional.of(new SlackMessageService.HistoryPage(
                        stored, null, new SlackMessageDetails.Scopes(false, true))));
        return new Whole(
                said.work(),
                said.connection(),
                List.of(Address.item(said.part().kind(), said.part().item())));
    }

    private void link(long account, IdentityProvider provider, String team, String subject) {
        var identity = new Identity();
        identity.setAccount(accountRepository.getReferenceById(account));
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }
}
