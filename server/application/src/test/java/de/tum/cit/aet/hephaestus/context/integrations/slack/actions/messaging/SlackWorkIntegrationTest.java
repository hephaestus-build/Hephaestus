package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackActivityReader;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.ThreadItemSource;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.ThreadReferences;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.runtime.time.TimeRange;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

class SlackWorkIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String ITEMS = "/workspaces/launch/work/items";
    private static final String COUNTS = "/workspaces/launch/work/counts";
    private static final String THREADS = "/workspaces/launch/work/slack/threads";
    private static final String CHANNELS = "/workspaces/launch/work/slack/channels";
    private static final String INSIGHTS = "/workspaces/launch/work/slack/insights";
    private static final String MEMBERSHIPS = "/workspaces/launch/work/slack/memberships";
    private static final String QUESTION = "Can we retry a failed export without sending a second notification?";
    private static final String ANSWER = "Yes. Store the notification ID with the export and reuse it on retry.";

    @Autowired
    private OpenWork openWork;

    @Autowired
    private WebTestClient http;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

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

    @Autowired
    private SourceOperations evidence;

    @Autowired
    private ThreadItemSource sourceItems;

    @Autowired
    private ThreadDiscussion discussion;

    @Autowired
    private SlackActivityReader activity;

    @Autowired
    private ThreadReferences references;

    @Test
    void shouldShowWorkAndEvidenceOnlyToTheParticipantStillInThePrivateChannel() {
        var owner = persistUser("testuser");
        var workspace = createWorkspace("launch", "Launch", "launch", AccountType.ORG, owner);
        workspace.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(workspace);
        var peer = persistUserWithAccount("personal");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        long reader = accountId(owner);
        long former = accountId(peer);
        long ws = workspace.getId();
        String team = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        long connection = connect(ws, team);
        link(reader, team, "U1");
        link(former, team, "U2");
        var grant = requests.findWithBot(ws, connection, team, ConnectionPurpose.WORK)
                .orElseThrow();
        when(slack.channelAccess(grant, "C1")).thenReturn(SlackMessageService.ChannelAccess.PRIVATE);
        when(slack.standing(grant, "U1")).thenReturn(SlackMessageService.Standing.MEMBER);
        when(slack.standing(grant, "U2")).thenReturn(SlackMessageService.Standing.MEMBER);
        when(slack.memberPageOnce(grant, "C1", null, 200))
                .thenReturn(new SlackMessageService.MemberPage(List.of("U1"), null));

        String root = "1798549200.000001";
        String reply = "1798549380.000002";
        messages.insertIfAbsent(ws, team, "C1", root, null, "U2", former, QUESTION);
        OrganizationJobs.workspace(ws).run(() -> threads.upsertOnMessage(ws, team, "C1", root, root, former));
        messages.insertIfAbsent(ws, team, "C1", reply, root, "U1", reader, ANSWER);
        OrganizationJobs.workspace(ws).run(() -> threads.upsertOnMessage(ws, team, "C1", root, reply, reader));
        var thread = threads.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(ws, team, "C1", root)
                .orElseThrow();
        var item = new ItemRef(ws, thread.getItemId(), ThreadEvents.THREAD, connection);
        String id = Long.toString(item.itemId());

        get(reader, ITEMS + "?tool=SLACK")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(id)
                .jsonPath("$.content[0].reference.origin.provider")
                .isEqualTo("SLACK")
                .jsonPath("$.content[0].reference.place.title")
                .isEqualTo("engineering")
                .jsonPath("$.content[0].lastEventKind")
                .isEqualTo("REPLY");
        get(reader, ITEMS + "/" + id)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(id)
                .jsonPath("$.discussion.messages.length()")
                .isEqualTo(2)
                .jsonPath("$.discussion.messages[0].text")
                .isEqualTo(QUESTION)
                .jsonPath("$.discussion.messages[0].reply")
                .isEqualTo(false)
                .jsonPath("$.discussion.messages[1].text")
                .isEqualTo(ANSWER)
                .jsonPath("$.discussion.messages[1].reply")
                .isEqualTo(true);
        get(former, ITEMS + "?tool=SLACK")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty()
                .jsonPath("$.nextCursor")
                .doesNotExist();
        get(former, ITEMS + "/" + id)
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This work is unavailable.");
        get(reader, INSIGHTS)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.threads.count")
                .isEqualTo(1)
                .jsonPath("$.channels.length()")
                .isEqualTo(1);
        get(former, INSIGHTS)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.threads.count")
                .isEqualTo(0)
                .jsonPath("$.channels")
                .isEmpty();
        verify(slack, atLeastOnce()).standing(grant, "U2");

        String happened = "?of=activity&from=2026-12-29&to=2026-12-30";
        get(reader, COUNTS + happened + "&by=person,type")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.incomplete")
                .isEmpty()
                .jsonPath("$.groups[*].by.person")
                .isEqualTo(List.of("member." + reader, "member." + former))
                .jsonPath("$.groups[*].count")
                .isEqualTo(List.of(1, 1))
                .jsonPath("$.groups[0].latest[0].event")
                .isEqualTo("REPLIED");
        // The list behind a number of threads takes the same filters.
        get(reader, ITEMS + happened + "&type=slack.thread&person=member." + former)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].id")
                .isEqualTo(List.of(id))
                .jsonPath("$.content[0].lastEventKind")
                .isEqualTo("CREATED");
        // Nothing shows what a hidden member did.
        setHidden(ws, former, true);
        get(reader, COUNTS + happened + "&by=person")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.groups[*].by.person")
                .isEqualTo(List.of("member." + reader));
        setHidden(ws, former, false);
        get(former, COUNTS + happened + "&by=type")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.groups")
                .isEmpty()
                .jsonPath("$.incomplete")
                .isEmpty();
        // Without an answer from Slack a zero would be wrong, so the number says that it is incomplete.
        when(slack.memberPageOnce(grant, "C1", null, 200)).thenThrow(new SlackSendException(ws, "C1", "timeout"));
        get(reader, COUNTS + happened + "&by=type")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.groups")
                .isEmpty()
                .jsonPath("$.incomplete")
                .isEqualTo(List.of(Map.of("tool", "SLACK")));
        doReturn(new SlackMessageService.MemberPage(List.of("U1"), null))
                .when(slack)
                .memberPageOnce(grant, "C1", null, 200);

        var access = new SourceOperations.Access(ws, reader, "review", "1", 1, "PERSONAL");
        OrganizationJobs.workspace(ws).run(() -> {
            var snapshot = evidence.capture(access, id, null).orElseThrow();
            assertThat(snapshot.sections()).isEmpty();
            var pinned = sourceItems.pin(item, null);
            assertThat(pinned.version().value()).isEqualTo(snapshot.revision());
            assertThat(discussion.read(access, pinned)).singleElement().satisfies(section -> {
                assertThat(section.scope()).isEqualTo("discussion");
                assertThat(section.entries())
                        .extracting(SourceOperations.Entry::text)
                        .containsExactly(QUESTION, ANSWER);
            });
            assertThat(evidence.permits(access, id, snapshot.revision(), snapshot.dependencies()))
                    .isTrue();
            var denied = new SourceOperations.Access(ws, former, "review", "1", 1, "PERSONAL");
            assertThat(evidence.capture(denied, id, null)).isEmpty();
            assertThat(discussion.read(denied, pinned)).isEmpty();
            assertThat(evidence.permits(denied, id, snapshot.revision(), snapshot.dependencies()))
                    .isFalse();
        });
    }

    @Test
    void shouldOpenAThreadToAnotherChannelMemberOnlyAfterTheChannelWasTold() {
        var owner = persistUser("testuser");
        var workspace = createWorkspace("launch", "Launch", "launch", AccountType.ORG, owner);
        var peer = persistUserWithAccount("personal");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        long silent = accountId(owner);
        long author = accountId(peer);
        long ws = workspace.getId();
        String team = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        long connection = connect(ws, team);
        link(silent, team, "U1");
        link(author, team, "U2");
        var grant = requests.findWithBot(ws, connection, team, ConnectionPurpose.WORK)
                .orElseThrow();
        when(slack.standing(grant, "U1")).thenReturn(SlackMessageService.Standing.MEMBER);
        when(slack.channelAccess(grant, "C1")).thenReturn(SlackMessageService.ChannelAccess.PRIVATE);
        when(slack.memberPageOnce(grant, "C1", null, 200))
                .thenReturn(new SlackMessageService.MemberPage(List.of("U1", "U2"), null));
        String root = "1798549200.000001";
        messages.insertIfAbsent(ws, team, "C1", root, null, "U2", author, QUESTION);
        OrganizationJobs.workspace(ws).run(() -> threads.upsertOnMessage(ws, team, "C1", root, root, author));
        var thread = threads.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(ws, team, "C1", root)
                .orElseThrow();
        var item = new ItemRef(ws, thread.getItemId(), ThreadEvents.THREAD, connection);
        var query = new SourceActivityReader.Query(
                ws, silent, new TimeRange(Instant.EPOCH, Instant.now()), false, null, null, 20);

        get(silent, ITEMS + "?tool=SLACK").expectBody().jsonPath("$.content").isEmpty();
        assertThat(activity.activity(query)).isEmpty();
        assertThat(openWork.opens(ws, PersonActFixture.self(silent), item.itemId()))
                .isFalse();

        var channel = channels.findByWorkspaceIdAndSlackChannelId(ws, "C1").orElseThrow();
        channel.setReadersNoticeAt(Instant.now());
        channels.saveAndFlush(channel);
        get(silent, ITEMS + "?tool=SLACK")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1);
        get(silent, ITEMS + "/" + item.itemId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.discussion.messages[0].text")
                .isEqualTo(QUESTION);
        assertThat(activity.activity(query))
                .extracting(SourceActivityReader.Entry::item)
                .containsExactly(item);
        assertThat(openWork.opens(ws, PersonActFixture.self(silent), item.itemId()))
                .isTrue();
        // Without an answer from Slack, only a person who wrote in the thread gets its label.
        assertThat(references.references(ws, silent, List.of(item))).isEmpty();

        when(slack.memberPageOnce(grant, "C1", null, 200))
                .thenReturn(new SlackMessageService.MemberPage(List.of("U2"), null));
        assertThat(activity.activity(query)).isEmpty();
        assertThat(openWork.opens(ws, PersonActFixture.self(silent), item.itemId()))
                .isFalse();
        get(silent, ITEMS + "/" + item.itemId()).expectStatus().isNotFound();
    }

    @Test
    void shouldListTheThreadsThatAChannelMemberMayOpenAndReadALongOneInParts() {
        var owner = persistUser("testuser");
        var workspace = createWorkspace("launch", "Launch", "launch", AccountType.ORG, owner);
        var peer = persistUserWithAccount("personal");
        ensureMembership(workspace, peer, Membership.WorkspaceRole.MEMBER);
        long silent = accountId(owner);
        long author = accountId(peer);
        long ws = workspace.getId();
        String team = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        long connection = connect(ws, team);
        link(silent, team, "U1");
        link(author, team, "U2");
        var grant = requests.findWithBot(ws, connection, team, ConnectionPurpose.WORK)
                .orElseThrow();
        when(slack.standing(grant, "U1")).thenReturn(SlackMessageService.Standing.MEMBER);
        when(slack.standing(grant, "U2")).thenReturn(SlackMessageService.Standing.MEMBER);
        when(slack.channelAccess(grant, "C1")).thenReturn(SlackMessageService.ChannelAccess.PUBLIC);
        String quiet = thread(ws, team, author, "1798376400.000001", 0);
        String unsure = thread(ws, team, author, "1798462800.000001", 0);
        threads.markUnstoredReply(ws, team, "C1", "1798462800.000001");
        String longOne = thread(ws, team, author, "1798549200.000001", 119);
        var channel = channels.findByWorkspaceIdAndSlackChannelId(ws, "C1").orElseThrow();
        String channelId = channel.getId().toString();

        // Nobody told the channel yet, and this reader wrote nothing there.
        get(silent, THREADS)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        get(silent, THREADS + "?channel=" + channelId).expectStatus().isNotFound();
        get(silent, CHANNELS).expectStatus().isOk().expectBody().jsonPath("$").isEmpty();
        get(silent, CHANNELS + "/" + channelId + "/members").expectStatus().isNotFound();
        get(author, CHANNELS).expectBody().jsonPath("$[0].id").isEqualTo(channelId);
        get(silent, THREADS + "/" + quiet).expectStatus().isNotFound();
        channel.setReadersNoticeAt(Instant.now());
        channels.saveAndFlush(channel);

        get(silent, CHANNELS)
                .expectBody()
                .jsonPath("$[0].name")
                .isEqualTo("engineering")
                .jsonPath("$[0].private")
                .isEqualTo(false)
                .jsonPath("$[0].complete")
                .isEqualTo(false);
        String members = CHANNELS + "/" + channelId + "/members";
        get(silent, members)
                .expectBody()
                .jsonPath("$.content")
                .isEmpty()
                .jsonPath("$.readAt")
                .doesNotExist();
        // U3 linked no account, so the list neither names nor counts them.
        for (String user : List.of("U1", "U2", "U3")) member(ws, connection, team, user);
        channel.setMembersReadAt(Instant.now());
        channels.saveAndFlush(channel);
        assertThat(keys(silent, members)).containsExactlyInAnyOrder("member." + silent, "member." + author);
        String both = MEMBERSHIPS + "?person=me&person=member." + author + "&person=member.999999&person=x";
        assertThat(memberships(silent, both))
                .containsExactlyInAnyOrder("member." + silent + " " + channelId, "member." + author + " " + channelId);
        // A row is the person as the list of people gives them, with the account that is in the channel.
        get(silent, members + "?q=PERS")
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].person.key")
                .isEqualTo("member." + author)
                .jsonPath("$.content[0].person.membership")
                .doesNotExist()
                .jsonPath("$.content[0].person.links")
                .doesNotExist()
                .jsonPath("$.content[0].memberships.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].memberships[0].accountKey")
                .value(key -> assertThat(accountKeys(silent, both)).contains((String) key));
        assertThat(keys(silent, members + "?q=nobody")).isEmpty();
        get(silent, MEMBERSHIPS).expectStatus().isBadRequest();
        setHidden(ws, author, true);
        assertThat(keys(silent, members)).containsExactly("member." + silent);
        assertThat(memberships(silent, both)).containsExactly("member." + silent + " " + channelId);
        get(silent, THREADS)
                .expectBody()
                .jsonPath("$.content[0].author")
                .doesNotExist()
                .jsonPath("$.content[0].participants")
                .isEmpty();
        setHidden(ws, author, false);

        assertThat(ids(silent, THREADS)).containsExactly(longOne, unsure, quiet);
        assertThat(ids(silent, THREADS + "?channel=" + channelId + "&answered=true"))
                .containsExactly(longOne);
        assertThat(ids(silent, THREADS + "?answered=false")).containsExactly(quiet);
        assertThat(ids(silent, THREADS + "?q=REPLY 119&person=member." + author))
                .containsExactly(longOne);
        assertThat(ids(silent, THREADS + "?person=me")).isEmpty();
        assertThat(ids(silent, THREADS + "?from=2026-12-28&to=2026-12-29")).containsExactly(unsure);
        get(silent, THREADS + "?place=x").expectStatus().isBadRequest();
        // One thread is known to have no reply. Of another one this is not known, so no number counts it.
        get(silent, INSIGHTS)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.threads.count")
                .isEqualTo(3)
                .jsonPath("$.threads.query")
                .isEqualTo("")
                .jsonPath("$.threads.before")
                .doesNotExist()
                .jsonPath("$.unanswered.count")
                .isEqualTo(1)
                .jsonPath("$.unanswered.query")
                .value(query -> assertThat(ids(silent, THREADS + "?" + query)).containsExactly(quiet))
                .jsonPath("$.messages")
                .isEqualTo(122)
                .jsonPath("$.complete")
                .isEqualTo(true)
                .jsonPath("$.channels.length()")
                .isEqualTo(1)
                .jsonPath("$.channels[0].channelId")
                .isEqualTo(channelId)
                .jsonPath("$.channels[0].threads.count")
                .isEqualTo(3)
                .jsonPath("$.channels[0].threads.query")
                .isEqualTo("channel=" + channelId)
                .jsonPath("$.channels[0].messages")
                .isEqualTo(122)
                .jsonPath("$.channels[0].lastMessageAt")
                .isEqualTo("2026-12-29T13:00:00.000120Z");
        get(silent, INSIGHTS + "?to=2026-12-29&from=2026-12-28")
                .expectBody()
                .jsonPath("$.threads.count")
                .isEqualTo(1)
                .jsonPath("$.threads.query")
                .isEqualTo("from=2026-12-28&to=2026-12-29")
                .jsonPath("$.threads.before.count")
                .isEqualTo(1)
                .jsonPath("$.threads.before.query")
                .value(query -> assertThat(ids(silent, THREADS + "?" + query)).containsExactly(quiet))
                .jsonPath("$.unanswered.count")
                .isEqualTo(0)
                .jsonPath("$.unanswered.before.count")
                .isEqualTo(1)
                .jsonPath("$.channels[0].threads.before.query")
                .isEqualTo("channel=" + channelId + "&from=2026-12-27&to=2026-12-28");
        get(silent, INSIGHTS + "?answered=true")
                .expectBody()
                .jsonPath("$.threads.count")
                .isEqualTo(1)
                .jsonPath("$.unanswered")
                .doesNotExist();
        get(silent, INSIGHTS + "?person=me")
                .expectBody()
                .jsonPath("$.threads.count")
                .isEqualTo(0)
                .jsonPath("$.channels")
                .isEmpty();
        get(silent, INSIGHTS + "?channel=0").expectStatus().isNotFound();
        get(silent, INSIGHTS + "?size=1").expectStatus().isBadRequest();
        get(silent, THREADS + "?channel=0").expectStatus().isNotFound();
        // The reader has three threads, so a page of three is the last one.
        get(silent, THREADS + "?size=3")
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(3)
                .jsonPath("$.nextCursor")
                .doesNotExist();
        get(silent, THREADS + "?size=1")
                .expectBody()
                .jsonPath("$.content[0].channelId")
                .isEqualTo(channelId)
                .jsonPath("$.content[0].replies")
                .isEqualTo(119)
                .jsonPath("$.content[0].participants.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].reference.title")
                .isEqualTo(QUESTION)
                .jsonPath("$.nextCursor")
                .value(cursor -> assertThat(ids(silent, THREADS + "?size=1&cursor=" + cursor))
                        .containsExactly(unsure));
        get(silent, THREADS + "?size=3")
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(3)
                .jsonPath("$.nextCursor")
                .doesNotExist();
        get(silent, THREADS + "/" + longOne)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.work.item.id")
                .isEqualTo(longOne)
                .jsonPath("$.thread.incomplete")
                .isEqualTo(false)
                .jsonPath("$.thread.messages.length()")
                .isEqualTo(51)
                .jsonPath("$.thread.messages[0].text")
                .isEqualTo(QUESTION)
                .jsonPath("$.thread.messages[50].text")
                .isEqualTo("Reply 119")
                .jsonPath("$.thread.earlier")
                .value(cursor -> get(silent, THREADS + "/" + longOne + "/messages?cursor=" + cursor)
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content[0].text")
                        .isEqualTo("Reply 69"));
        get(silent, THREADS + "/" + unsure)
                .expectBody()
                .jsonPath("$.thread.incomplete")
                .isEqualTo(true);

        when(slack.channelAccess(grant, "C1")).thenReturn(SlackMessageService.ChannelAccess.UNAVAILABLE);
        assertThat(ids(silent, THREADS)).isEmpty();
        get(silent, INSIGHTS)
                .expectBody()
                .jsonPath("$.threads.count")
                .isEqualTo(0)
                .jsonPath("$.complete")
                .isEqualTo(false);
        assertThat(memberships(silent, both))
                .containsExactlyInAnyOrder("member." + silent + " ", "member." + author + " ");
        get(silent, CHANNELS).expectBody().jsonPath("$").isEmpty();
        get(silent, members).expectStatus().isNotFound();
        get(silent, THREADS + "/" + longOne).expectStatus().isNotFound();
    }

    private String thread(long ws, String team, long author, String root, int replies) {
        messages.insertIfAbsent(ws, team, "C1", root, null, "U2", author, QUESTION);
        OrganizationJobs.workspace(ws).run(() -> threads.upsertOnMessage(ws, team, "C1", root, root, author));
        for (int reply = 1; reply <= replies; reply++) {
            String stamp = String.format(Locale.ROOT, "%s.%06d", root.substring(0, 10), reply + 1);
            messages.insertIfAbsent(ws, team, "C1", stamp, root, "U2", author, "Reply " + reply);
            OrganizationJobs.workspace(ws).run(() -> threads.upsertOnMessage(ws, team, "C1", root, stamp, author));
        }
        var stored = threads.findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(ws, team, "C1", root)
                .orElseThrow();
        return Long.toString(stored.getItemId());
    }

    private static void member(long ws, long connection, String team, String user) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO slack.channel_member"
                                + " (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_user_id)"
                                + " VALUES (?, ?, ?, 'C1', ?)",
                        ws,
                        connection,
                        team,
                        user);
    }

    private void setHidden(long ws, long account, boolean hidden) {
        var membership = workspaceMembershipRepository.findByWorkspace_Id(ws).stream()
                .filter(member -> Objects.equals(member.getAccountId(), account))
                .findFirst()
                .orElseThrow();
        membership.setHidden(hidden);
        workspaceMembershipRepository.saveAndFlush(membership);
    }

    private List<String> keys(long account, String path) {
        var body = get(account, path)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(body)
                .path("content")
                .valueStream()
                .map(row -> row.path("person").path("key").asString())
                .toList();
    }

    /** Each entry as its person and its channels. */
    private List<String> memberships(long account, String path) {
        var body = get(account, path)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(body)
                .valueStream()
                .map(row -> row.path("personKey").asString() + " "
                        + String.join(
                                ",",
                                row.path("channelIds")
                                        .valueStream()
                                        .map(JsonNode::asString)
                                        .toList()))
                .toList();
    }

    private List<String> accountKeys(long account, String path) {
        var body = get(account, path).expectBody(JsonNode.class).returnResult().getResponseBody();
        return Objects.requireNonNull(body)
                .valueStream()
                .map(row -> row.path("accountKey").asString())
                .filter(key -> key.startsWith("slack.account."))
                .toList();
    }

    private List<String> ids(long account, String path) {
        var body = get(account, path)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(body)
                .path("content")
                .valueStream()
                .map(row -> row.path("id").asString())
                .toList();
    }

    private WebTestClient.ResponseSpec get(long account, String path) {
        return http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    private long connect(long ws, String team) {
        var connection = ConnectionFixtures.slack(ws, new SlackConfig(team, "UBOT", null, "Slack", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long source =
                Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        ConnectionFixtures.storeToken(tokens, connections, ws, IntegrationKind.SLACK, "fixture");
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
        return source;
    }

    private void link(long account, String team, String subject) {
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> gitProviderRepository.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.getReferenceById(account));
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
    }
}
