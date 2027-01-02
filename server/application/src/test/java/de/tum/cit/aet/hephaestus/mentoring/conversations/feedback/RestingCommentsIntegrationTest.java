package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataSweeper;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionErasures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.PauseReason;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.News;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.FeedbackDeliveryPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentoring.privacy.conversations.feedback.ErasureRemovals;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStillRemoving;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.test.util.AopTestUtils;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * A comment on a pull request tells its author, and it can rest on the work of a colleague.
 */
class RestingCommentsIntegrationTest extends AbstractToolCommentIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private FeedbackDeliveryPersonDataCatalog catalog;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private OutlineDocumentRepository outlineDocuments;

    @Autowired
    private ErasureRemovals removals;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private SlackPersonErasureService optOuts;

    @Autowired
    private SlackIngestService slackMessages;

    @Autowired
    private SlackChannelConsentService channels;

    @Autowired
    private ConnectionLifecycle lifecycle;

    @Autowired
    private ConnectionErasures erasures;

    @Autowired
    private ConnectionDataSweeper sweeper;

    @Autowired
    private ConnectionProblemRecorder problems;

    @Autowired
    private List<ConnectionStrategy> strategies;

    /** What the comment tells. */
    private EntryKey told;

    @BeforeEach
    void commentOnAPullRequest() {
        // The setup is the caller of its services, also where a nested class binds no organization.
        told = fixtureSql.first().bind().call(() -> commentOn(new ItemKind(ItemKind.GITHUB_PULL_REQUEST)));
    }

    /** The comment tells the author, and it can show what a colleague wrote. Nothing on the work says whose erasure it is. */
    @Test
    void shouldTakeBackACommentThatRestsOnAnErasedColleagueAndKeepWhatTheAuthorWasTold() {
        var colleague = restsOnAColleague("resting-colleague");
        long before = plans.picture(ws, item).n();

        prepareErasure(colleague);
        prepareErasure(colleague);
        assertThatThrownBy(() -> eraseResting(colleague))
                .as("the tool still shows the comment")
                .isInstanceOf(PersonDataStillRemoving.class);
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        prepareErasure(colleague);
        assertThat(toolRemoves(new ActionResult.Done(null)))
                .as("each pass asks for the same removal")
                .isFalse();

        assertThat(entry(told)).extracting(Entry::state, Entry::tookBack).containsExactly(Entry.State.SAID, true);
        assertThat(plans.since(ws, item, Sessions.shared(item), before))
                .extracting(News::what)
                .as("the session hears that the removal starts and that it ended, and no person is named")
                .containsExactly("Hephaestus removes one of its comments", "removed: the comment that must go");
        assertThat(restingPlaces(colleague)).isEmpty();
        assertThat(eraseResting(colleague)).isEqualTo(1);
        assertThat(restingRows(colleague).rows()).isEmpty();
        assertThat(sends.hold(ws, item, "w1").orElseThrow().state()).isEqualTo(Intent.State.CONFIRMED);
        assertThat(placesAboutTheAuthor())
                .as("a later erasure of the author lists no comment that is gone")
                .isEmpty();

        decide("w2", found("review-2", "A"));
        assertThat(sends.attempt(ws, item, "w2").go())
                .as("the erasure of a colleague does not silence the author's work")
                .isTrue();
    }

    /** The erasure deletes the message in a later step, so the comment must name the person before that. */
    @Test
    void shouldTakeBackACommentOnlyWhenItsSenderHadReadWorkOfThePerson() {
        var user = persistUser("resting-read");
        ensureMembership(workspace(), user, Membership.WorkspaceRole.MEMBER);
        long account = accountId(user);
        var colleague = new PersonScope(account, List.of(), List.of());
        long channel = WorkFixtures.active(ws, ThreadEvents.THREAD);
        var slack = new SlackThreadTestSupport(jdbc, channel);
        slack.seedChannel(ws, "T1", "C1", "ACTIVE");
        long others = slack.seedThread(ws, "C1", "1795680000.000000", "1795680000.000000", 1, "{}")
                .itemId();
        long theirs = slack.seedThread(ws, "C1", "1795680900.000001", "1795680900.000001", 1, "{" + account + "}")
                .itemId();
        jdbc.update("""
                INSERT INTO slack.message
                    (workspace_id,connection_id,slack_team_id,slack_channel_id,slack_ts,author_account_id,text)
                VALUES (?,?,'T1','C1','1795680900.000001',?,'Own message')
                """, ws, channel, account);

        senderHadLookedAt(others);
        prepareErasure(colleague);
        assertThat(restingRows(colleague).rows()).isEmpty();
        assertThat(toolRemoves(new ActionResult.Done(null))).isFalse();

        senderHadLookedAt(theirs);
        prepareErasure(colleague);
        jdbc.update("DELETE FROM slack.message WHERE author_account_id=?", account);
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(eraseResting(colleague)).isEqualTo(1);
    }

    /** The preparation has no transaction of its own, and the rows of a document open only inside their workspace. */
    @Test
    void shouldTakeBackACommentWhoseSenderHadReadADocumentOfThePerson() {
        var document = OutlineTestFixtures.document(
                outlineDocuments, OutlineTestFixtures.connection(connections, workspace()));
        var colleague = new PersonScope(
                accountId(persistUser("resting-document")),
                List.of(),
                List.of(),
                List.of(),
                List.of(Objects.requireNonNull(document.getId())),
                List.of());
        senderHadLookedAt(Objects.requireNonNull(document.getItemId()));

        prepareErasure(colleague);

        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(eraseResting(colleague)).isEqualTo(1);
    }

    /** Nobody can say what the sender read, so it counts as the work of each person of the workspace. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldTakeBackACommentWhoseSenderHadReadWhatNobodyCanSay(boolean partlyNamed) {
        var document = OutlineTestFixtures.document(
                outlineDocuments, OutlineTestFixtures.connection(connections, workspace()));
        var colleague = new PersonScope(
                accountId(persistUser("resting-unknown")),
                List.of(),
                List.of(),
                List.of(),
                List.of(Objects.requireNonNull(document.getId())),
                List.of());
        senderHadLookedAt(900);
        prepareErasure(colleague);
        assertThat(restingRows(colleague).rows())
                .as("a named read of other work")
                .isEmpty();

        senderHadLookedAt(partlyNamed ? List.of(Looked.item(900), Looked.unknown(ws)) : List.of(Looked.unknown(ws)));
        prepareErasure(colleague);

        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(eraseResting(colleague)).isEqualTo(1);
    }

    /** As the sessions, a comment loses what a deleted Slack message said. What was there before the message stays. */
    @Test
    @UnboundEntryPoint
    void shouldTakeBackACommentWhoseSenderHadReadAMessageThatIsDeleted() {
        var caller = fixtureSql.first().bind();
        senderHadLookedAt(900);
        var before = Instant.now().minusSeconds(60);
        var after = Instant.now().plusSeconds(60);

        deliverFromItsPublisher(new WorkForgotten(UUID.randomUUID(), ws, Map.of(900L, after), after.plusSeconds(60)));
        deliverFromItsPublisher(new WorkForgotten(UUID.randomUUID(), ws, Map.of(901L, before), after));
        assertThat(caller.call(() -> toolRemoves(new ActionResult.Done(null)))).isFalse();

        caller.run(() -> decide("w2", found("review-2", "B")));
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE send_intent SET looked=ARRAY['900'] WHERE item_id=? AND intent_key='w2'", item);
        var deleted = new WorkForgotten(UUID.randomUUID(), ws, Map.of(900L, before), after);
        // The proxy runs the listener as an event does, and logs what it throws.
        ErasureRemovals listener = AopTestUtils.getUltimateTargetObject(removals);
        assertThatThrownBy(() -> caller.run(() -> listener.remove(deleted)))
                .as("the second comment is on its way")
                .isInstanceOf(ConcurrencyFailureException.class);
        assertThat(caller.call(() -> toolRemoves(new ActionResult.Done(null))))
                .as("the first one does not wait for it")
                .isTrue();
        assertThat(caller.call(() -> entry(told)).tookBack()).isTrue();

        caller.run(() -> sends.receipt(ws, item, "w2", "78", List.of()));
        deliverFromItsPublisher(deleted);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM send_intent WHERE item_id=? AND 'comment:78'=ANY(depends_on)",
                                Integer.class,
                                item))
                .isEqualTo(1);
    }

    /** Slack says that a message is gone, or its author stops the reading of their messages. Nobody else acts. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldTakeBackACommentWhenSlackOrTheAuthorTakesAwayTheMessageThatItsSenderHadRead(boolean optOut) {
        var slack = slackWithChannels("C1");
        long slackConnection = slack.connection();
        String unread = "1795680000.000000";
        String read = "1795680900.000001";
        slack.threads().seedThread(ws, "C1", unread, unread, 1, "{}");
        slack.threads().seedMessage(ws, "T1", "C1", unread, null, "Words that the sender had not read");
        jdbc.update("UPDATE slack.message SET author_slack_user_id='U2' WHERE workspace_id=?", ws);
        senderHadRead(slack, "C1", read);

        takeAway(optOut, slackConnection, "U2", unread);
        assertThat(toolRemoves(new ActionResult.Done(null)))
                .as("the sender had not read this message")
                .isFalse();

        takeAway(optOut, slackConnection, "U1", read);
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(entry(told).tookBack()).isTrue();
    }

    private void takeAway(boolean optOut, long slackConnection, String slackUser, String ts) {
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(ws);
            if (optOut) optOuts.erasePerson(ws, "T1", null, slackUser);
            else
                slackMessages.tombstoneMessage(
                        new Receiver(ws, slackConnection),
                        "T1",
                        "C1",
                        new SlackIngestService.Deletion(ts, null),
                        EventSteps.untracked());
        });
    }

    /** As at the end of Outline: the messages are gone, so the comment that can repeat them goes too. */
    @Test
    void shouldTakeBackACommentWhenAnAdminDisconnectsTheSlackThatItsSenderHadRead() {
        var slack = slackWithChannels("C1");
        senderHadRead(slack, "C1", "1795680900.000001");

        ConnectionFixtures.disconnect(
                lifecycle,
                erasures,
                connections.findById(slack.connection()).orElseThrow(),
                ConnectionLifecycle.Cause.byAccount(
                        "DISCONNECT", "ADMIN", author, UUID.randomUUID().toString(), null),
                strategies.stream()
                        .filter(strategy -> IntegrationKind.SLACK.equals(strategy.kind()))
                        .findFirst()
                        .orElseThrow());

        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(entry(told).tookBack()).isTrue();
    }

    @Test
    void shouldTakeBackACommentWhenAnAdminRemovesTheChannelThatItsSenderHadReadAndNoOther() {
        var slack = slackWithChannels("C1", "C2");
        senderHadRead(slack, "C1", "1795680900.000001");
        slack.threads().seedThread(ws, "C2", "1795680900.000002", "1795680900.000002", 1, "{}");

        setChannel("C2", ConsentState.REVOKED);
        assertThat(toolRemoves(new ActionResult.Done(null)))
                .as("the comment used the other channel")
                .isFalse();
        assertThat(entry(told).tookBack()).isFalse();

        setChannel("C1", ConsentState.REVOKED);
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(entry(told).tookBack()).isTrue();
    }

    /** Nobody decided to take the messages away, so they stay, and so does what rests on them. */
    @Test
    void shouldKeepACommentWhenSlackIsOnlyPausedOrRefusesItsToken() {
        var slack = slackWithChannels("C1", "C2");
        long thread = senderHadRead(slack, "C1", "1795680900.000001");

        setChannel("C1", ConsentState.PAUSED);
        OrganizationJobs.workspace(ws)
                .run(() -> channels.pauseForPlatformEvent(
                        ws, "C2", null, PauseReason.ARCHIVED, "channel_archive", EventSteps.untracked()));
        var token = connections.findById(slack.connection()).orElseThrow().fencingToken();
        OrganizationJobs.workspace(ws).run(() -> problems.observeCredential(ws, token, Instant.now(), true));
        assertThat(connections
                        .findById(slack.connection())
                        .orElseThrow()
                        .hasReported(ConnectionProblemType.CREDENTIAL_REFUSED))
                .isTrue();
        sweeper.sweepNow();

        assertThat(toolRemoves(new ActionResult.Done(null))).isFalse();
        assertThat(entry(told)).extracting(Entry::state, Entry::tookBack).containsExactly(Entry.State.SAID, false);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM slack.thread WHERE workspace_id=? AND item_id=?", Long.class, ws, thread))
                .isOne();
    }

    private record Slack(long connection, SlackThreadTestSupport threads) {}

    /** Slack with channels that Hephaestus has read since November. */
    private Slack slackWithChannels(String... channels) {
        long connection =
                SlackThreadTestSupport.connect(connections, ws, "T1").ref().connectionId();
        var threads = new SlackThreadTestSupport(jdbc, connection);
        for (String channel : channels) {
            threads.seedChannel(ws, "T1", channel, "ACTIVE");
            jdbc.update("""
                    INSERT INTO slack.channel_consent_event(workspace_id,slack_channel_id,to_state,created_at)
                    VALUES (?,?,'ACTIVE','2026-11-01T00:00:00Z')
                    """, ws, channel);
        }
        jdbc.update("UPDATE slack.channel SET consent_announced_at='2026-11-01T00:00:00Z' WHERE workspace_id=?", ws);
        // A comment goes only after each session has ended its own words.
        doReturn(JsonNodeFactory.instance
                        .objectNode()
                        .put("ok", true)
                        .set("value", JsonNodeFactory.instance.objectNode().put("position", 1)))
                .when(context.getBean(RuntimeClient.class))
                .post(eq("event"), eq(ws), anyString(), anyString(), anyString(), any());
        return new Slack(connection, threads);
    }

    /** @return the item of the thread */
    private long senderHadRead(Slack slack, String channel, String ts) {
        long thread = slack.threads().seedThread(ws, channel, ts, ts, 1, "{}").itemId();
        slack.threads().seedMessage(ws, "T1", channel, ts, null, "Words that the sender had read");
        senderHadLookedAt(thread);
        return thread;
    }

    private void setChannel(String channel, ConsentState state) {
        OrganizationJobs.workspace(ws).run(() -> channels.transition(ws, channel, state, null));
    }

    /** An event brings the organization of its publisher, and the listener refuses one without it. */
    private void deliverFromItsPublisher(WorkForgotten event) {
        fixtureSql.first().bind().run(() -> removals.remove(event));
    }

    /** A second delivery of the same loss, or one that comes late, takes no comment back twice. */
    @Nested
    @UnboundEntryPoint
    class SomethingForgotten implements IdempotentListenerIntegrationTest<ErasureRemovals, WorkForgotten> {
        private int subject = 9000;

        @Override
        public Events<WorkForgotten> newEvents() {
            return fixtureSql
                    .first()
                    .bind()
                    .call(() -> new Events<>(forgottenUnderAComment(), forgottenUnderAComment()));
        }

        private WorkForgotten forgottenUnderAComment() {
            long read = ++subject;
            String key = "w" + read;
            decide(key, found("review-" + read, "A"));
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE send_intent SET looked=ARRAY[?] WHERE item_id=? AND intent_key=?",
                            Looked.item(read),
                            item,
                            key);
            sends.receipt(ws, item, key, Long.toString(read), List.of());
            return new WorkForgotten(
                    UUID.randomUUID(),
                    ws,
                    Map.of(read, Instant.now().minusSeconds(60)),
                    Instant.now().plusSeconds(60));
        }

        @Override
        public void deliver(WorkForgotten event) {
            deliverFromItsPublisher(event);
        }

        @Override
        public Object stateAfter(Events<WorkForgotten> events) {
            return Stream.of(events.first(), events.second())
                    .map(event -> event.items().keySet().iterator().next())
                    .map(comment -> PostgreSQLTestContainer.ownerJdbc()
                            .queryForObject(
                                    "SELECT state FROM send_intent WHERE item_id=? AND kind='TAKE_BACK'"
                                            + " AND ?=ANY(depends_on)",
                                    String.class,
                                    item,
                                    "comment:" + comment))
                    .toList();
        }
    }

    /** The tool refuses, or nobody knows what it did. Neither is a removal. */
    private static Stream<ActionResult> notTakenBack() {
        return Stream.of(
                new ActionResult.Failed(ActionStopReason.REJECTED),
                new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED));
    }

    /** An administrator gets the place, and no words and no reason. */
    @ParameterizedTest
    @MethodSource("notTakenBack")
    void shouldGiveThePlaceOfARestingCommentThatCouldNotBeTakenBack(ActionResult answer) {
        var colleague = restsOnAColleague("resting-stuck");

        prepareErasure(colleague);
        assertThat(toolRemoves(answer)).isTrue();

        assertThat(restingPlaces(colleague))
                .as("the kind of the work names the tool")
                .containsExactly(new ExternalDelivery(ws, ItemKind.GITHUB_PULL_REQUEST + " " + COMMENT));
        assertThat(eraseResting(colleague))
                .as("the administrator has seen this selection")
                .isEqualTo(1);
    }

    /** A pass that began before the removal failed did not show the place to anybody. */
    @ParameterizedTest
    @MethodSource("notTakenBack")
    void shouldLeaveACommentForALaterPassWhenItsRemovalFailedAfterTheSelection(ActionResult answer) {
        var colleague = restsOnAColleague("resting-late");
        var before = restingRows(colleague);
        prepareErasure(colleague);
        assertThat(toolRemoves(answer)).isTrue();

        assertThatThrownBy(() -> resting(colleague, (store, _) -> store.erase(before, colleague)))
                .isInstanceOf(PersonDataStillRemoving.class);
    }

    /** The tool can no longer find either receipt. A retry must leave one final decision per comment. */
    @Nested
    @UnboundEntryPoint
    class MissingReceipts implements IdempotentListenerIntegrationTest<ErasureRemovals, RestingComment> {
        private int next = 7100;

        @Override
        public Events<RestingComment> newEvents() {
            var kind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
            long work = WorkFixtures.supply(ws, connection, kind, Integer.toString(++next), null)
                    .itemId();
            return new Events<>(
                    new RestingComment(UUID.randomUUID(), ws, work, "81"),
                    new RestingComment(UUID.randomUUID(), ws, work, "82"));
        }

        @Override
        public void deliver(RestingComment event) {
            fixtureSql.first().bind().run(() -> removals.remove(event));
        }

        @Override
        public Object stateAfter(Events<RestingComment> events) {
            for (var event : List.of(events.first(), events.second())) {
                var decision = fixtureSql
                        .asCaller(sends)
                        .hold(ws, event.itemId(), "erasure:" + event.id())
                        .orElseThrow();
                assertThat(decision.state()).isEqualTo(Intent.State.NOT_ATTEMPTED);
                assertThat(decision.dependsOn()).containsExactly("comment:" + event.receipt());
            }
            return fixtureSql
                    .asCaller(plans)
                    .picture(ws, events.first().itemId())
                    .n();
        }
    }

    private Workspace workspace() {
        return workspaces.findById(ws).orElseThrow();
    }

    /** As the evidence of its Finding says, the comment can show words of the returned person. */
    private PersonScope restsOnAColleague(String login) {
        long colleague = accountId(persistUser(login));
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE send_intent SET writer_account_ids=ARRAY[?]::bigint[] WHERE item_id=? AND intent_key='w1'",
                        colleague,
                        item);
        return new PersonScope(colleague, List.of(), List.of());
    }

    private void senderHadLookedAt(long read) {
        senderHadLookedAt(List.of(Looked.item(read)));
    }

    private void senderHadLookedAt(List<String> looked) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE send_intent SET looked=? WHERE item_id=? AND intent_key='w1'",
                        new SqlArrayValue("text", looked.toArray()),
                        item);
    }

    /** Each pass of an erasure prepares outside a transaction, before its steps. */
    private void prepareErasure(PersonScope person) {
        store("resting_comment").prepareErasure(restingRows(person), person);
    }

    private long eraseResting(PersonScope person) {
        return resting(person, (store, selected) -> store.erase(selected, person));
    }

    private PersonDataSelection restingRows(PersonScope person) {
        return resting(person, (_, selected) -> selected);
    }

    private List<ExternalDelivery> restingPlaces(PersonScope person) {
        return resting(person, (store, selected) -> store.externalDeliveries(selected));
    }

    private <T> T resting(PersonScope person, BiFunction<PersonDataContributor, PersonDataSelection, T> read) {
        return in("resting_comment", person, read);
    }

    private List<ExternalDelivery> placesAboutTheAuthor() {
        return in(
                "send_intent",
                new PersonScope(author, List.of(), List.of()),
                (store, selected) -> store.externalDeliveries(selected));
    }

    private <T> T in(String name, PersonScope person, BiFunction<PersonDataContributor, PersonDataSelection, T> read) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(Objects.requireNonNull(person.accountId()));
            var store = store(name);
            return read.apply(store, store.select(person));
        }));
    }

    private PersonDataContributor store(String name) {
        return catalog.contributors().stream()
                .filter(one -> one.store().equals(name))
                .findFirst()
                .orElseThrow();
    }
}
