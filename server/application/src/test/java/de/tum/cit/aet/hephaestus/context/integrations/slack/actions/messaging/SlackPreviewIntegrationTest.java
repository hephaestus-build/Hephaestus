package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ReplaceToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessage;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackActivityReader;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.ThreadReferences;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

class SlackPreviewIntegrationTest extends BaseIntegrationTest {
    // The opening must be within the history window that Slack shows without a fresh read.
    private final long startSecond = Instant.now().getEpochSecond() - 3600;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ReplaceToken tokens;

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
    private MembershipRepository members;

    private SlackMonitoredChannelRepository channels;

    private SlackThreadRepository threads;

    private SlackMessageRepository messages;

    @Autowired
    private SlackMessageService slack;

    private ThreadReferences references;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private SqlStatementCounter counter;

    private SlackActivityReader activity;

    private SlackParticipantConsentRepository consent;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures,
            SlackMonitoredChannelRepository channels,
            SlackThreadRepository threads,
            SlackMessageRepository messages,
            SlackParticipantConsentRepository consent,
            MessageRequests requests,
            ThreadReferences references,
            SlackActivityReader activity,
            SlackParticipantConsentService optOuts) {
        this.channels = fixtures.asWorkspaceCaller(channels);
        this.threads = fixtures.asWorkspaceCaller(threads);
        this.messages = fixtures.asWorkspaceCaller(messages);
        this.consent = fixtures.asWorkspaceCaller(consent);
        this.requests = fixtures.asWorkspaceCaller(requests);
        this.references = fixtures.asWorkspaceCaller(references);
        this.activity = fixtures.asWorkspaceCaller(activity);
        this.optOuts = fixtures.asWorkspaceCaller(optOuts);
    }

    private SlackParticipantConsentService optOuts;

    @Autowired
    private QueryPlans plans;

    @Test
    void shouldUseTheSameStatementCountAndOnePrivateMembershipPageForOneOrOneHundredThreads() {
        var fixture = fixture(100);
        var page = fixture.page();
        var ws = fixture.workspace();
        var account = fixture.account();
        var grant = fixture.grant();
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
        verify(slack, times(4)).channelAccess(grant, "C1");
        verify(slack, times(4)).memberPageOnce(grant, "C1", null, 200);
    }

    @Test
    void shouldShareOneLiveCheckAndTheSameSqlForOneOrOneHundredDatedThreads() {
        var fixture = fixture(100);
        long ws = fixture.workspace();
        long account = fixture.account();
        var start = Instant.ofEpochSecond(startSecond);
        var single = new SourceActivityReader.Query(
                ws, account, new TimeRange(start, start.plusSeconds(1)), false, null, null, 1);
        var all = new SourceActivityReader.Query(
                ws, account, new TimeRange(start, start.plusSeconds(100)), false, null, null, 100);
        activity.activity(single);
        var one = counter.measure(() -> activity.activity(single));
        var many = counter.measure(() -> activity.activity(all));
        assertThat(one.value()).hasSize(1);
        assertThat(many.value())
                .extracting(SourceActivityReader.Entry::item)
                .containsExactlyElementsOf(fixture.page().reversed());
        assertThat(many.statements()).isPositive().isEqualTo(one.statements());
        assertThat(plans.fullScans(many.sql())).isEmpty();
        verify(slack, times(3)).memberPageOnce(fixture.grant(), "C1", null, 200);
    }

    @Test
    void shouldUseOnlyReadableSendTimesAndTheOpeningAuthorWhenFilteringAndPagingReplies() {
        var fixture = fixture(2);
        var item = fixture.page().getFirst();
        long ws = fixture.workspace();
        long account = fixture.account();
        var team = fixture.grant().teamId();
        String source = Long.toString(fixture.grant().connectionId());
        String root = startSecond + ".000001";
        String reply = (startSecond + 2) + ".000001";
        Instant sent = Instant.ofEpochSecond(startSecond + 2, 1000);
        messages.insertIfAbsent(ws, team, "C1", reply, root, "U2", null, "Another turn");
        OrganizationJobs.workspace(ws).run(() -> threads.upsertOnMessage(ws, team, "C1", root, reply, null));
        messages.applyEdit(ws, team, "C1", root, "Clarified", sent.plusSeconds(1));
        var range = new TimeRange(Instant.EPOCH, sent.plusNanos(1));
        var query = new SourceActivityReader.Query(ws, account, range, false, source, null, 1);
        var entry = activity.activity(query).getFirst();
        assertThat(entry.item()).isEqualTo(item);
        assertThat(Objects.requireNonNull(entry.author()).id()).isEqualTo("U1");
        assertThat(Objects.requireNonNull(entry.author()).title())
                .isEqualTo(accounts.findById(account).orElseThrow().getDisplayName());
        assertThat(entry.counts()).isEqualTo(Map.of("CREATED", 1, "REPLIED", 1));
        assertThat(entry.occurrences()).extracting(SourceOccurrenceDTO::kind).containsExactly("REPLIED", "CREATED");
        var turn = entry.occurrences().getFirst();
        assertThat(turn.occurredAt()).isEqualTo(sent);
        assertThat(turn.actor()).isNull();
        assertThat(turn.text()).isNull();
        assertThat(activity.activity(new SourceActivityReader.Query(ws, account, range, true, source, null, 2)))
                .extracting(SourceActivityReader.Entry::counts)
                .containsExactly(Map.of("CREATED", 1), Map.of("CREATED", 1));
        assertThat(Objects.requireNonNull(entry.facts()).replyCount()).isEqualTo(1);
        assertThat(Objects.requireNonNull(entry.facts()).participants()).isNull();
        var teamOnly = new SourceActivityReader.Team(Set.of(account), Set.of());
        assertThat(activity.activity(
                        new SourceActivityReader.Query(ws, account, range, false, source, null, 2, true, teamOnly)))
                .extracting(SourceActivityReader.Entry::counts)
                .containsExactly(Map.of("CREATED", 1), Map.of("CREATED", 1));
        assertThat(activity.activity(new SourceActivityReader.Query(
                        ws,
                        account,
                        range,
                        false,
                        source,
                        null,
                        2,
                        false,
                        new SourceActivityReader.Team(Set.of(), Set.of()))))
                .isEmpty();
        var before = new SourceActivityReader.Position(sent, item.itemId());
        assertThat(activity.activity(new SourceActivityReader.Query(ws, account, range, false, null, before, 2)))
                .extracting(SourceActivityReader.Entry::item)
                .containsExactly(fixture.page().getLast());
        var replies = new TimeRange(sent, sent.plusSeconds(2));
        assertThat(activity.activity(new SourceActivityReader.Query(ws, account, replies, true, source, null, 2)))
                .isEmpty();
        assertThat(activity.activity(
                        new SourceActivityReader.Query(ws, account, replies, false, "0" + source, null, 2)))
                .isEmpty();
        assertThat(activity.activity(new SourceActivityReader.Query(ws, account, replies, false, source, null, 2)))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.author()).isEqualTo(entry.author());
                    assertThat(row.occurrences()).containsExactly(turn);
                });
        var preview = Objects.requireNonNull(
                references.preview(ws, account, List.of(item)).get(item.itemId()));
        var reference = (ProviderReference.Visible) preview.reference();
        assertThat(reference.title()).isEqualTo("Clarified");
        assertThat(activity.detail(item, account, reference, null).orElseThrow().history())
                .isEqualTo(entry.occurrences());
        assertThat(activity.detail(item, account, reference, "stale")).isEmpty();
        var member = members.findByWorkspace_IdAndId_AccountId(ws, account).orElseThrow();
        member.setHidden(true);
        members.saveAndFlush(member);
        assertThat(activity.activity(query)).singleElement().satisfies(row -> {
            assertThat(row.author()).isNull();
            assertThat(row.occurrences())
                    .hasSize(2)
                    .extracting(SourceOccurrenceDTO::actor)
                    .containsOnlyNulls();
        });
        messages.tombstone(ws, team, "C1", reply, Instant.now());
        assertThat(activity.activity(query).getFirst().item())
                .isEqualTo(fixture.page().getLast());
        when(slack.memberPageOnce(fixture.grant(), "C1", null, 200))
                .thenReturn(new SlackMessageService.MemberPage(List.of(), null));
        assertThat(activity.activity(query)).isEmpty();
        assertThat(references.preview(ws, account, List.of(item))).isEmpty();
        assertThat(activity.detail(item, account, reference, null)).isEmpty();
    }

    @Test
    void shouldLabelOnlyLivePreviewsAndNeverSubstituteAReplyForAWithdrawnOpening() {
        var fixture = fixture(1);
        long ws = fixture.workspace();
        long account = fixture.account();
        var team = fixture.grant().teamId();
        var item = fixture.page().getFirst();
        String root = startSecond + ".000001";
        String reply = (startSecond + 1) + ".000001";
        messages.insertIfAbsent(ws, team, "C1", reply, root, "U1", account, "A different reply");
        OrganizationJobs.workspace(ws).run(() -> threads.upsertOnMessage(ws, team, "C1", root, reply, account));
        var stored = (ProviderReference.Visible) Objects.requireNonNull(
                references.references(ws, account, fixture.page()).get(item.itemId()));
        assertThat(stored.title()).isNull();
        var preview = Objects.requireNonNull(
                references.preview(ws, account, fixture.page()).get(item.itemId()));
        assertThat(((ProviderReference.Visible) preview.reference()).title()).isEqualTo("A question");
        messages.tombstone(ws, team, "C1", root, Instant.now());
        var after = Objects.requireNonNull(
                references.preview(ws, account, fixture.page()).get(item.itemId()));
        assertThat(((ProviderReference.Visible) after.reference()).title()).isNull();
        assertThat(activity.activity(new SourceActivityReader.Query(
                        ws, account, new TimeRange(Instant.EPOCH, Instant.now()), false, null, null, 1)))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.author()).isNull();
                    assertThat(entry.counts()).isEqualTo(Map.of("REPLIED", 1));
                });
    }

    @Test
    void shouldRefuseThePreviousTeamsMonitorAfterConnectingAnotherTeam() {
        var fixture = fixture(1);
        var item = fixture.page().getFirst();
        long ws = fixture.workspace();
        long account = fixture.account();
        var reference = (ProviderReference.Visible) Objects.requireNonNull(
                references.references(ws, account, List.of(item)).get(item.itemId()));
        var previous = connections
                .findByIdAndWorkspaceId(fixture.grant().connectionId(), ws)
                .orElseThrow();
        ConnectionFixtures.reachState(previous, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(previous);
        var replacement = ConnectionFixtures.slack(ws, new SlackConfig("TOTHER", "UBOT", null, "Slack"));
        ConnectionFixtures.reachState(replacement, ConnectionState.ACTIVE);
        connections.saveAndFlush(replacement);
        var query = new SourceActivityReader.Query(
                ws, account, new TimeRange(Instant.EPOCH, Instant.now()), false, null, null, 1);
        assertThat(activity.activity(query)).isEmpty();
        assertThat(references.preview(ws, account, List.of(item))).isEmpty();
        assertThat(activity.detail(item, account, reference, null)).isEmpty();
        verify(slack, never()).channelAccess(fixture.grant(), "C1");
    }

    @Test
    void shouldDiscardThePageIfTheMonitorIsRevokedDuringTheMemberCheck() {
        var fixture = fixture(1);
        when(slack.memberPageOnce(fixture.grant(), "C1", null, 200)).thenAnswer(call -> {
            channels.revokeConsent(fixture.workspace(), "C1");
            return new SlackMessageService.MemberPage(List.of("U1"), null);
        });
        var query = new SourceActivityReader.Query(
                fixture.workspace(),
                fixture.account(),
                new TimeRange(Instant.EPOCH, Instant.now()),
                false,
                null,
                null,
                1);
        assertThat(activity.activity(query)).isEmpty();
        verify(slack).memberPageOnce(fixture.grant(), "C1", null, 200);
    }

    @Test
    void shouldCountOlderReadableRepliesAndKeepOnlyTheOtherPeoplesMessagesAfterAnOptOut() {
        var fixture = fixture(1);
        long ws = fixture.workspace();
        var team = fixture.grant().teamId();
        String root = startSecond + ".000001";
        OrganizationJobs.workspace(ws)
                .run(() -> transaction.executeWithoutResult(status -> {
                    for (int i = 1; i <= 21; i++) {
                        String stamp = (startSecond + i) + ".000001";
                        messages.insertIfAbsent(ws, team, "C1", stamp, root, "U2", null, "Reply");
                        threads.upsertOnMessage(ws, team, "C1", root, stamp, null);
                    }
                    String own = (startSecond + 22) + ".000001";
                    messages.insertIfAbsent(
                            ws, team, "C1", own, root, "U1", fixture.account(), "A reply of another person");
                    threads.upsertOnMessage(ws, team, "C1", root, own, fixture.account());
                }));
        var query = new SourceActivityReader.Query(
                ws, fixture.account(), new TimeRange(Instant.EPOCH, Instant.now()), false, null, null, 1);
        var entry = activity.activity(query).getFirst();
        assertThat(entry.occurrences()).hasSize(20);
        assertThat(entry.counts()).isEqualTo(Map.of("CREATED", 1, "REPLIED", 22));
        var daily = new SourceActivityReader.Query(ws, fixture.account(), query.range(), false, null, null, 1, true);
        assertThat(activity.activity(daily).getFirst().dailyCounts().values()).containsExactlyInAnyOrder(1, 22);
        // The author of the replies linked their account and is in the channel, so they read the thread too.
        long author = link(ws, team, "U2");
        when(slack.standing(fixture.grant(), "U2")).thenReturn(SlackMessageService.Standing.MEMBER);
        when(slack.memberPageOnce(fixture.grant(), "C1", null, 200))
                .thenReturn(new SlackMessageService.MemberPage(List.of("U1", "U2"), null));
        assertThat(references.preview(ws, author, fixture.page())).hasSize(1);
        consent.decide(ws, team, "U2", true, Instant.now());
        assertThat(references.preview(ws, author, fixture.page())).isEmpty();
        assertThat(activity.activity(daily)).isEmpty();
        assertThat(activity.activity(query)).isEmpty();
        assertThat(references.preview(ws, fixture.account(), fixture.page())).isEmpty();
        // A recorded decision withholds the thread until the opt-out has deleted the messages of the person.
        optOuts.recordChannelMessageOptOut(
                ws, team, List.of("U2"), null, Instant.now().plusSeconds(1));
        assertThat(activity.activity(query))
                .singleElement()
                .satisfies(row -> assertThat(row.counts()).isEqualTo(Map.of("CREATED", 1, "REPLIED", 1)));
        assertThat(messages.findAll())
                .filteredOn(row -> row.getWorkspaceId() == ws)
                .extracting(SlackMessage::getAuthorSlackUserId)
                .containsExactly("U1", "U1");
        assertThat(references.preview(ws, fixture.account(), fixture.page())).hasSize(1);
        // Who opted out reads no Slack thread in Hephaestus, also not one that the others still read.
        assertThat(references.preview(ws, author, fixture.page())).isEmpty();
    }

    /** A new member of the workspace who linked this Slack user. */
    private long link(long ws, String team, String user) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseThrow();
        var person = accounts.saveAndFlush(new Account("Slack reader " + UUID.randomUUID()));
        var identity = new Identity();
        identity.setAccount(person);
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(user);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
        long account = Objects.requireNonNull(person.getId());
        memberships.createMembership(workspaces.findById(ws).orElseThrow(), account, Membership.WorkspaceRole.MEMBER);
        return account;
    }

    private record Fixture(long workspace, long account, MessageGrant grant, List<ItemRef> page) {}

    private Fixture fixture(int count) {
        var team = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        var workspace =
                workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("slack-preview-" + UUID.randomUUID()));
        long ws = workspace.getId();
        var connection = ConnectionFixtures.slack(ws, new SlackConfig(team, "UBOT", null, "Slack"));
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
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("U1");
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
        memberships.createMembership(workspace, account, Membership.WorkspaceRole.MEMBER);
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(ws);
        channel.setServerId(WorkFixtures.slackServer(ws));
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
        OrganizationJobs.workspace(ws)
                .run(() -> transaction.executeWithoutResult(status -> {
                    for (int i = 0; i < count; i++) {
                        var ts = (startSecond + i) + ".000001";
                        messages.insertIfAbsent(ws, team, "C1", ts, null, "U1", account, "A question");
                        threads.upsertOnMessage(ws, team, "C1", ts, ts, account);
                        var thread = threads.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(
                                        ws, team, "C1", ts)
                                .orElseThrow();
                        page.add(new ItemRef(ws, thread.getItemId(), ThreadEvents.THREAD, source));
                    }
                }));
        when(slack.standing(grant, "U1")).thenReturn(SlackMessageService.Standing.MEMBER);
        when(slack.channelAccess(grant, "C1")).thenReturn(SlackMessageService.ChannelAccess.PRIVATE);
        when(slack.memberPageOnce(grant, "C1", null, 200))
                .thenReturn(new SlackMessageService.MemberPage(List.of("U1"), null));
        return new Fixture(ws, account, grant, page);
    }
}
