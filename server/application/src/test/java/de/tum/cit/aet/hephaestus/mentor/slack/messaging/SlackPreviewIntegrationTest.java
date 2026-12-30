package de.tum.cit.aet.hephaestus.mentor.slack.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.item.ThreadReferences;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class SlackPreviewIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ReplaceToken tokens;

    @Autowired
    private MessageRequests requests;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private SlackThreadRepository threads;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private SlackMessageService slack;

    @Autowired
    private ThreadReferences references;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private SqlStatementCounter counter;

    @Test
    void shouldUseTheSameStatementCountAndOnePrivateMembershipPageForOneOrOneHundredThreads() {
        var team = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("slack-preview-" + UUID.randomUUID()));
        long ws = workspace.getId();
        var connection = new Connection(ws, IntegrationKind.SLACK, new SlackConfig(team, "UBOT", null, "Slack", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long source =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        ConnectionFixtures.storeToken(tokens, connections, ws, IntegrationKind.SLACK, "preview-token");
        var grant =
                requests.findWithBot(ws, source, team, ConnectionPurpose.WORK).orElseThrow();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var reader = accounts.saveAndFlush(new Account("Slack reader " + UUID.randomUUID()));
        long account = Objects.requireNonNull(reader.getId());
        var identity = new Identity();
        identity.setAccount(reader);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("U1");
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
        memberships.createMembership(workspace, account, Membership.WorkspaceRole.MEMBER);
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(ws);
        channel.setConnectionId(source);
        channel.setSlackTeamId(team);
        channel.setSlackChannelId("C1");
        channel.setChannelName("engineering");
        channel.setConsentState(SlackMonitoredChannel.ConsentState.ACTIVE);
        channel.setConsentAnnouncementId(UUID.randomUUID());
        channel.setConsentAnnouncedAt(Instant.EPOCH);
        channel.setIngestAfter(Instant.EPOCH);
        channels.saveAndFlush(channel);

        var page = new ArrayList<ItemRef>();
        transaction.executeWithoutResult(status -> {
            for (int i = 0; i < 100; i++) {
                var ts = (1700000000 + i) + ".000001";
                messages.insertIfAbsent(ws, team, "C1", ts, null, "U1", account, "A question");
                threads.upsertOnMessage(ws, team, "C1", ts, ts, account);
                var thread = threads.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(
                                ws, team, "C1", ts)
                        .orElseThrow();
                page.add(items.importRoot(
                        new ItemRegistration(ws, ThreadEvents.THREAD, thread.getId(), null, null), source));
            }
        });
        when(slack.channelAccess(grant, "C1", "U1")).thenReturn(SlackMessageService.ChannelAccess.PRIVATE);
        when(slack.memberPageOnce(grant, "C1", null, 200))
                .thenReturn(new SlackMessageService.MemberPage(List.of("U1"), null));
        var first = List.of(page.getFirst());
        references.preview(ws, account, first);
        var one = counter.measure(() -> references.preview(ws, account, first));
        var many = counter.measure(() -> references.preview(ws, account, page));
        assertThat(one.value()).hasSize(1);
        assertThat(many.value()).hasSize(100);
        assertThat(many.statements()).isPositive().isEqualTo(one.statements());
        var proof = references.authorize(ws, account, page);
        assertThat(proof.recheck()).hasSize(100);
        channels.revokeConsent(ws, "C1");
        assertThat(proof.recheck()).isEmpty();
        verify(slack, times(4)).channelAccess(grant, "C1", "U1");
        verify(slack, times(4)).memberPageOnce(grant, "C1", null, 200);
    }
}
