package de.tum.cit.aet.hephaestus.mentor.integrations.slack.messaging;

import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;

class SlackWorkApiIntegrationTest extends ToolWorkContract {
    private static final String TEAM = "TCONTRACT";
    private static final String CHANNEL = "CCONTRACT";

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private MessageRequests requests;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private SlackThreadRepository threads;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    private SlackMessageService slack;

    @Autowired
    private ItemIndexService index;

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
        return Set.of(TYPES, COUNTS, "/work/slack/threads", "/work/slack/insights", "/work/slack/channels");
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
        var connection = new Connection(ws, IntegrationKind.SLACK, new SlackConfig(TEAM, "UBOT", null, "Slack", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long source =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        ConnectionFixtures.storeToken(tokens, connections, ws, IntegrationKind.SLACK, "fixture");
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(ws);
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

        String root = Instant.now().minusSeconds(86_400).getEpochSecond() + ".000001";
        messages.insertIfAbsent(ws, TEAM, CHANNEL, root, null, "U1", reader, "Can we retry a failed export?");
        threads.upsertOnMessage(ws, TEAM, CHANNEL, root, root, reader);
        var thread = threads.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(ws, TEAM, CHANNEL, root)
                .orElseThrow();
        var item = index.importRoot(new ItemRegistration(ws, ThreadEvents.THREAD, thread.getId(), null, null), source);
        return new Work("slack-contract", reader, stranger, Map.of("slack.thread", Long.toString(item.itemId())));
    }

    private void link(long account, IdentityProvider provider, String team, String subject) {
        var identity = new Identity();
        identity.setAccount(accountRepository.getReferenceById(account));
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }
}
