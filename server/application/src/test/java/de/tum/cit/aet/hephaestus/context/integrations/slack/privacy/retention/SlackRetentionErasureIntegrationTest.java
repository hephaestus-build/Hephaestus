package de.tum.cit.aet.hephaestus.context.integrations.slack.privacy.retention;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThread;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace.SelectedByTest;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class SlackRetentionErasureIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {

    @Autowired
    private ReviewPracticeRepository assignments;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private SlackRetentionSweeper slackRetentionSweeper;

    @Autowired
    private SlackThreadRepository slackThreadRepository;

    @Autowired
    private CheckRepository practiceCheckRepository;

    @Autowired
    private FeedbackResponseRepository responses;

    @Autowired
    private StoredChecks stored;

    @Autowired
    private ProviderUserRepository userRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private SlackRetentionPurger purger;

    @Autowired
    private SlackThreadRemoval threadRemoval;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private TransactionTemplate transactions;

    private Workspace workspace;
    private SlackThreadTestSupport slack;
    private long connectionId;
    private Practice practice;
    private IdentityProvider github;
    private long recipientAccountId;

    @Override
    public long serviceWorkspaceId() {
        return workspace.getId();
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-retain-erase"));
        connectionId = SlackThreadTestSupport.connect(connections, workspace.getId(), "T1")
                .ref()
                .connectionId();
        slack = new SlackThreadTestSupport(fixtureRows, connectionId);
        slack.seedChannel(workspace.getId(), "T1", "C1", "ACTIVE");
        github = provider;
        practice = savePractice(workspace);
        recipientAccountId = memberships.accountIdForUser(userRepository
                .save(TestUserFactory.createUser(100L, "retain-recipient", provider))
                .getId());
        memberships.createMembership(workspace, recipientAccountId, Membership.WorkspaceRole.MEMBER);
    }

    // A reply can still arrive after the unlocked check and after the workspace lock, before the channel lock.
    @ParameterizedTest
    @ValueSource(strings = {"from slack.thread ", "ORDER BY id FOR SHARE"})
    void shouldKeepAThreadThatGetsAReplyBetweenTheTwoRetentionReads(String pauseAfter) {
        long ws = workspace.getId();
        Instant cutoff = Instant.ofEpochSecond(1_700_000_001);
        Instant before = cutoff.minusSeconds(1);
        Instant reply = cutoff.plusSeconds(1);
        String root = tsOf(before);
        long thread = insertThread("C1", root, root);
        insertMessage(root, root, before);
        UUID check = seedThreadCheck(thread);
        String other = tsOf(before.minusSeconds(1));
        long inactive = insertThread("C1", other, other);
        insertMessage(other, other, before);

        var outcome =
                meetings.meet(Tx.stopping(() -> purger.purgeWorkspaceBefore(ws, cutoff), pauseAfter), Tx.running(() -> {
                    transactions.executeWithoutResult(status -> {
                        assertThat(channels.holdForWrite(ws, "C1")).isPresent();
                        insertMessage(tsOf(reply), root, reply);
                        slackThreadRepository.upsertOnMessage(ws, "T1", "C1", root, tsOf(reply), null);
                    });
                    return true;
                }));

        assertThat(outcome.secondWaited()).isFalse();
        assertThat(outcome.first()).isEqualTo(1L);
        assertThat(slackThreadRepository.findById(inactive)).isEmpty();
        assertThat(slackThreadRepository.findById(thread))
                .get()
                .extracting(SlackThread::getLastTs)
                .isEqualTo(tsOf(reply));
        assertThat(practiceCheckRepository.findById(check)).isPresent();
        assertThat(responses.findById(lastResponseId)).isPresent();
    }

    @Test
    @DisplayName("retention erases the aged thread's derived CONVERSATION rows + drops the aggregate; fresh thread + PR"
            + " survive")
    void retentionErasesAgedThreadDerivedDataAndDropsAggregate() {
        Instant now = Instant.now();
        long agedThreadId = insertThread("C1", "aged-root", tsOf(now.minus(Duration.ofDays(800))));
        long freshThreadId = insertThread("C1", "fresh-root", tsOf(now));

        long agedItem = itemOf(agedThreadId);
        long freshItem = itemOf(freshThreadId);
        UUID agedObs = seedThreadCheck(agedThreadId);
        UUID agedResponse = lastResponseId;
        UUID freshObs = seedThreadCheck(freshThreadId);
        UUID freshResponse = lastResponseId;

        // An unrelated PR check for the same workspace — a different artifact type, MUST survive.
        UUID prObs = pullRequestCheck(recipientAccountId);

        // At least one message so the workspace is enumerated by the sweep; also proves message-grain pruning.
        insertMessage("agedmsg.1", "aged-root", now.minus(Duration.ofDays(800)));
        insertMessage("freshmsg.1", "fresh-root", now);

        slackRetentionSweeper.sweepNow();

        assertThat(slackThreadRepository.findById(agedThreadId)).isEmpty();
        assertThat(itemEnded(agedItem)).isTrue();
        assertThat(itemEnded(freshItem)).isFalse();
        assertThat(practiceCheckRepository.findById(agedObs)).isEmpty();
        assertThat(responses.findById(agedResponse)).isEmpty();

        assertThat(slackThreadRepository.findById(freshThreadId)).isPresent();
        assertThat(practiceCheckRepository.findById(freshObs)).isPresent();
        assertThat(responses.findById(freshResponse)).isPresent();

        assertThat(practiceCheckRepository.findById(prObs)).isPresent();

        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE slack_ts = 'agedmsg.1'", Long.class))
                .isZero();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE slack_ts = 'freshmsg.1'", Long.class))
                .isEqualTo(1L);
    }

    @Nested
    class SeveralWorkspaces implements SelectedByTest {
        /** The row policy of an event opens it only inside its workspace, and one run serves every workspace. */
        @Test
        void shouldDeleteOldMessagesWithStoredEventsInEachWorkspace() {
            long first = workspace.getId();
            long second = workspaceRepository
                    .save(WorkspaceTestFixtures.activeWorkspace("slack-retain-second"))
                    .getId();
            long other = SlackThreadTestSupport.connect(connections, second, "T2")
                    .ref()
                    .connectionId();
            new SlackThreadTestSupport(fixtureRows, other).seedChannel(second, "T2", "C2", "ACTIVE");
            Instant now = Instant.now();
            String aged = tsOf(now.minus(Duration.ofDays(800)));
            String fresh = tsOf(now);
            var events =
                    List.of(storedEvent(first, slack, "T1", "C1", aged), storedEvent(second, slack, "T2", "C2", aged));
            slack.seedThread(second, "C2", fresh, fresh, 1, "{}");
            slack.seedMessage(second, "T2", "C2", fresh, fresh, "New");

            assertThat(slackRetentionSweeper.sweepNow()).isEqualTo(2);

            assertThat(fixtureRows.queryForList("SELECT slack_ts FROM slack.message", String.class))
                    .containsExactly(fresh);
            for (var event : events)
                assertThat(fixtureRows.queryForObject(
                                "SELECT evidence->>'text' IS NULL AND evidence->>'unretained' IS NOT NULL FROM item_event WHERE id=?",
                                Boolean.class,
                                event))
                        .isTrue();
        }
    }

    private UUID storedEvent(long ws, SlackThreadTestSupport rows, String team, String channel, String ts) {
        var item = rows.seedThread(ws, channel, ts, ts, 1, "{}");
        rows.seedMessage(ws, team, channel, ts, ts, "Old");
        var event = UUID.randomUUID();
        fixtureRows.update("""
                INSERT INTO item_event(id, workspace_id, item_id, name, item_version, occurred_at, found_by, evidence)
                VALUES (?, ?, ?, 'slack.thread.settled', 'v1', now(), 'SYNC', '{"text":"Old"}')
                """, event, ws, item.itemId());
        return event;
    }

    /** An answer can outlive the thread that it repeats. A deletion in Slack still finds the item by its place. */
    @Test
    void shouldFindTheItemOfAThreadThatTheRetentionRemoved() {
        String root = tsOf(Instant.now().minus(Duration.ofDays(60)));
        long aged = insertThread("C1", root, root);
        slack.seedChannel(workspace.getId(), "T1", "C2", "ACTIVE");
        long other = insertThread("C2", root, root);
        long item = itemOf(aged);
        long otherItem = itemOf(other);

        purger.purgeWorkspaceBefore(workspace.getId(), Instant.now().minus(Duration.ofDays(30)));

        assertThat(slackThreadRepository.findById(aged)).isEmpty();
        assertThat(agedItems("T1", "C1", root)).containsExactly(item);
        assertThat(agedItems("T1", "C2", root)).containsExactly(otherItem);
        assertThat(agedItems("T2", "C1", root)).isEmpty();
        assertThat(agedItems("T1", "C1", tsOf(Instant.now()))).isEmpty();
    }

    private long itemOf(long thread) {
        return slackThreadRepository.itemId(workspace.getId(), thread).orElseThrow();
    }

    private List<Long> agedItems(String team, String channel, String root) {
        return Objects.requireNonNull(
                transactions.execute(status -> threadRemoval.agedItemsOf(workspace.getId(), team, channel, root)));
    }

    /** Slack no longer finds the channel. The pause keeps its threads, and nothing but the retention ends them. */
    @Test
    void shouldEraseTheAgedThreadOfAPausedChannelThatSlackDoesNotFind() {
        long ws = workspace.getId();
        fixtureRows.update(
                "UPDATE slack.channel SET consent_state='PAUSED', pause_reason='NOT_FOUND' WHERE workspace_id=?", ws);
        Instant written = Instant.now().minus(Duration.ofDays(800));
        String root = tsOf(written);
        long thread = insertThread("C1", root, root);
        insertMessage(root, root, written);

        slackRetentionSweeper.sweepNow();

        assertThat(slackThreadRepository.findById(thread)).isEmpty();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE workspace_id=?", Long.class, ws))
                .isZero();
    }

    @Test
    void shouldKeepTheWorkspacesRetentionWhileTheDataOfARemovedAppWaits() {
        Instant aged = Instant.now().minus(Duration.ofDays(20));
        insertThread("C1", "aged-root", tsOf(aged));
        insertMessage("agedmsg.1", "aged-root", aged);
        insertThread("C1", "fresh-root", tsOf(Instant.now()));
        insertMessage("freshmsg.1", "fresh-root", Instant.now());
        var removed = connections.findById(connectionId).orElseThrow();
        removed.setConfig(new SlackConfig("T1", null, 10));
        ConnectionFixtures.removeAndKeepData(removed, Instant.now().plus(Duration.ofDays(7)));
        connections.saveAndFlush(removed);

        slackRetentionSweeper.sweepNow();

        assertThat(fixtureRows.queryForList(
                        "SELECT slack_ts FROM slack.message WHERE workspace_id = ?", String.class, workspace.getId()))
                .containsExactly("freshmsg.1");
    }

    @Test
    @DisplayName("pruneParticipant array_removes only the target member, only in the target workspace")
    void pruneParticipantIsScoped() {
        Workspace other = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-prune-other"));
        long threadA = insertThreadWithParticipants(workspace.getId(), "CA", "root-a", 100L, 200L);
        // A second workspace can install the same team after the first connection ends.
        var first = connections.findById(connectionId).orElseThrow();
        ConnectionFixtures.removeAndKeepData(first, Instant.now().plus(Duration.ofDays(7)));
        connections.saveAndFlush(first);
        long threadB = insertThreadWithParticipants(other.getId(), "CB", "root-b", 100L, 300L);

        int pruned = slackThreadRepository.pruneParticipant(workspace.getId(), "T1", 100L);

        assertThat(pruned).isEqualTo(1);
        assertThat(participantIds(threadA)).containsExactly(200L);
        // The other tenant's identical member id is untouched.
        assertThat(participantIds(threadB)).containsExactlyInAnyOrder(100L, 300L);
        // Idempotent: removing a member no thread references is a no-op.
        assertThat(slackThreadRepository.pruneParticipant(workspace.getId(), "T1", 999L))
                .isZero();
    }

    /** What Hephaestus wrote is no row of its own. It changes and ends with the thread, and with the people in it. */
    @Test
    void shouldKeepCorrectAndForgetWhatHephaestusWroteInAThread() {
        long ws = workspace.getId();
        String root = tsOf(Instant.now());
        var ref = slack.seedThread(ws, "C1", root, root, 1, "{100}");
        long thread = Objects.requireNonNull(slackThreadRepository.threadId(ref));
        long item = ref.itemId();
        insertMessage(root, root, Instant.now());

        assertThat(keep(item, "1.1", root, "First")).isOne();
        assertThat(keep(item, "1.1", root, "Again"))
                .as("found again after a stop")
                .isZero();
        keep(item, "1.2", "1.2", "Second");
        assertThat(slackThreadRepository.correctOwn(ws, "T1", "C1", "1.1", "Corrected"))
                .isOne();
        assertThat(own(thread)).containsExactly("1.1 Corrected", "1.2 Second");
        assertThat(slackThreadRepository.forgetOwn(ws, "T1", "C1", "1.2")).isOne();
        assertThat(own(thread)).containsExactly("1.1 Corrected");
        assertThat(slackThreadRepository.forgetOwn(ws, "T1", "C1", "1.1")).isOne();
        assertThat(own(thread)).isEmpty();

        fixtureRows.update(
                "INSERT INTO slack.message(workspace_id,connection_id,slack_team_id,slack_channel_id,slack_ts,deleted_at)"
                        + " VALUES (?,?,'T1','C1','1.3',now())",
                ws,
                connectionId);
        assertThat(keep(item, "1.3", root, "Deleted before it was stored")).isZero();

        keep(item, "1.4", root, "You said that it fails.");
        slackThreadRepository.pruneParticipant(ws, "T1", 100L);
        assertThat(own(thread)).as("the words of a person who left").isEmpty();

        fixtureRows.update("UPDATE slack.channel SET consent_state='PAUSED' WHERE workspace_id=?", ws);
        assertThat(keep(item, "1.5", root, "Too late")).isZero();
    }

    private int keep(long item, String ts, String root, String text) {
        return slackThreadRepository.keepOwn(workspace.getId(), connectionId, item, ts, root, false, text);
    }

    private List<@Nullable String> own(long thread) {
        return fixtureRows.queryForList(
                "SELECT (o.said->>'ts')||' '||(o.said->>'text') FROM slack.thread t,"
                        + " jsonb_array_elements(t.own_messages) WITH ORDINALITY AS o(said,place)"
                        + " WHERE t.id=? ORDER BY o.place",
                String.class,
                thread);
    }

    private UUID lastResponseId = UUID.randomUUID();

    private boolean itemEnded(long itemId) {
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
                "SELECT removed_at IS NOT NULL FROM item WHERE workspace_id=? AND kind='slack.thread' AND id=?",
                Boolean.class,
                workspace.getId(),
                itemId));
    }

    private static String tsOf(Instant instant) {
        return String.format("%010d.000000", instant.getEpochSecond());
    }

    private long insertThread(String channelId, String threadTs, String lastTs) {
        var item = slack.seedThread(workspace.getId(), channelId, threadTs, lastTs, 1, "{}");
        return Objects.requireNonNull(slackThreadRepository.threadId(item));
    }

    private long insertThreadWithParticipants(long workspaceId, String channelId, String threadTs, long... members) {
        long connection = workspaceId == workspace.getId()
                ? connectionId
                : SlackThreadTestSupport.connect(connections, workspaceId, "T1")
                        .ref()
                        .connectionId();
        var rows = new SlackThreadTestSupport(fixtureRows, connection);
        rows.seedChannel(workspaceId, "T1", channelId, "ACTIVE");
        var item = rows.seedThread(
                workspaceId,
                channelId,
                threadTs,
                "1700000000.000000",
                1,
                Arrays.toString(members).replace('[', '{').replace(']', '}'));
        return Objects.requireNonNull(slackThreadRepository.threadId(item));
    }

    private List<Long> participantIds(long threadId) {
        Long[] ids = fixtureRows.queryForObject(
                "SELECT participant_account_ids FROM slack.thread WHERE id = ?",
                (rs, n) -> (Long[]) rs.getArray(1).getArray(),
                threadId);
        return List.of(ids);
    }

    private void insertMessage(String slackTs, String slackThreadTs, Instant ingestedAt) {
        fixtureRows.update(
                "INSERT INTO slack.message (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts, slack_thread_ts,"
                        + " ingested_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                workspace.getId(),
                connectionId,
                "T1",
                "C1",
                slackTs,
                slackThreadTs,
                Timestamp.from(ingestedAt));
    }

    private UUID seedThreadCheck(long threadId) {
        var bound = SlackThreadTestSupport.seedThreadCheck(
                reviews,
                assignments,
                reviewItems,
                fixtureRows,
                stored,
                workspace.getId(),
                practice,
                threadId,
                recipientAccountId);
        lastResponseId = bound.responseId();
        return bound.checkId();
    }

    private UUID pullRequestCheck(long account) {
        var space = workspaceRepository.findById(workspace.getId()).orElseThrow();
        WorkspaceTestFixtures.connectGitHubApp(connections, space, 7777L);
        long connection = WorkspaceTestFixtures.connectionOf(space);
        var place = StoredWorkFixtures.place(jdbcTemplate, github, "team/project", 7777L, "PRIVATE");
        StoredWorkFixtures.connect(jdbcTemplate, space.getId(), connection, place);
        var item = StoredWorkFixtures.work(jdbcTemplate, place, true, 1, "Other work", null)
                .select(space.getId(), connection);
        return SlackThreadTestSupport.seedCheck(
                        reviews, assignments, reviewItems, item, stored, space.getId(), practice, account)
                .getId();
    }

    private Practice savePractice(Workspace ws) {
        return SlackThreadTestSupport.newPractice(practiceVersions, ws, "retain-practice");
    }
}
