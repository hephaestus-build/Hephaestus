package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class SlackRetentionErasureIntegrationTest extends BaseIntegrationTest {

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
    private ItemIndexService items;

    @Autowired
    private SlackRetentionSweeper slackRetentionSweeper;

    @Autowired
    private SlackThreadRepository slackThreadRepository;

    @Autowired
    private ResultRepository practiceResultRepository;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @Autowired
    private FeedbackBasisRepository feedbackEvidenceRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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
    private Practice practice;
    private long recipientAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-retain-erase"));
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
        new SlackThreadTestSupport(jdbcTemplate).seedChannel(ws, "T1", "C1", "ACTIVE");
        Instant cutoff = Instant.ofEpochSecond(1_700_000_001);
        Instant before = cutoff.minusSeconds(1);
        Instant reply = cutoff.plusSeconds(1);
        String root = tsOf(before);
        long thread = insertThread("C1", root, root);
        insertMessage(root, root, before);
        UUID result = seedBoundConversation(thread);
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
        assertThat(practiceResultRepository.findById(result)).isPresent();
        assertThat(feedbackRepository.findById(lastFeedbackId)).isPresent();
    }

    @Test
    @DisplayName("retention erases the aged thread's derived CONVERSATION rows + drops the aggregate; fresh thread + PR"
            + " survive")
    void retentionErasesAgedThreadDerivedDataAndDropsAggregate() {
        Instant now = Instant.now();
        // No Slack Connection → falls back to the default retention window. The aged thread is well past
        // it; the fresh thread is current.
        long agedThreadId = insertThread("C1", "aged-root", tsOf(now.minus(Duration.ofDays(60))));
        long freshThreadId = insertThread("C1", "fresh-root", tsOf(now));

        UUID agedObs = seedBoundConversation(agedThreadId);
        UUID agedFb = lastFeedbackId;
        UUID freshObs = seedBoundConversation(freshThreadId);
        UUID freshFb = lastFeedbackId;

        // An unrelated PR result for the same workspace — a different artifact type, MUST survive.
        UUID prObs = seedResult(ScmItemEvents.PULL_REQUEST, 7777L);

        // At least one message so the workspace is enumerated by the sweep; also proves message-grain pruning.
        insertMessage("agedmsg.1", "aged-root", now.minus(Duration.ofDays(60)));
        insertMessage("freshmsg.1", "fresh-root", now);

        slackRetentionSweeper.sweepNow();

        assertThat(slackThreadRepository.findById(agedThreadId)).isEmpty();
        assertThat(itemEnded(agedThreadId)).isTrue();
        assertThat(itemEnded(freshThreadId)).isFalse();
        assertThat(practiceResultRepository.findById(agedObs)).isEmpty();
        assertThat(feedbackRepository.findById(agedFb)).isEmpty();

        assertThat(slackThreadRepository.findById(freshThreadId)).isPresent();
        assertThat(practiceResultRepository.findById(freshObs)).isPresent();
        assertThat(feedbackRepository.findById(freshFb)).isPresent();

        assertThat(practiceResultRepository.findById(prObs)).isPresent();

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE slack_ts = 'agedmsg.1'", Long.class))
                .isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE slack_ts = 'freshmsg.1'", Long.class))
                .isEqualTo(1L);
    }

    /** An answer can outlive the thread that it repeats. A deletion in Slack still finds the item by its place. */
    @Test
    void shouldFindTheItemOfAThreadThatTheRetentionRemoved() {
        String root = tsOf(Instant.now().minus(Duration.ofDays(60)));
        long aged = insertThread("C1", root, root);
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
        return items.upsert(new ItemRegistration(workspace.getId(), ThreadEvents.THREAD, thread, null))
                .itemId();
    }

    private List<Long> agedItems(String team, String channel, String root) {
        return Objects.requireNonNull(
                transactions.execute(status -> threadRemoval.agedItemsOf(workspace.getId(), team, channel, root)));
    }

    /** Slack no longer finds the channel. The pause keeps its threads, and nothing but the retention ends them. */
    @Test
    void shouldEraseTheAgedThreadOfAPausedChannelThatSlackDoesNotFind() {
        long ws = workspace.getId();
        new SlackThreadTestSupport(jdbcTemplate).seedChannel(ws, "T1", "C1", "PAUSED");
        jdbcTemplate.update("UPDATE slack.channel SET pause_reason='NOT_FOUND' WHERE workspace_id=?", ws);
        Instant written = Instant.now().minus(Duration.ofDays(60));
        String root = tsOf(written);
        long thread = insertThread("C1", root, root);
        insertMessage(root, root, written);

        slackRetentionSweeper.sweepNow();

        assertThat(slackThreadRepository.findById(thread)).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE workspace_id=?", Long.class, ws))
                .isZero();
    }

    @Test
    void shouldKeepTheWorkspacesRetentionWhileTheDataOfARemovedAppWaits() {
        var removed = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig("T1", null, 10));
        ConnectionFixtures.removeAndKeepData(removed, Instant.now().plus(Duration.ofDays(7)));
        connections.saveAndFlush(removed);
        assertThat(slackRetentionSweeper.retentionByWorkspace()).containsEntry(workspace.getId(), Duration.ofDays(10));
        // Older than the workspace's limit, and younger than the default of 30 days.
        Instant aged = Instant.now().minus(Duration.ofDays(20));
        insertThread("C1", "aged-root", tsOf(aged));
        insertMessage("agedmsg.1", "aged-root", aged);
        insertThread("C1", "fresh-root", tsOf(Instant.now()));
        insertMessage("freshmsg.1", "fresh-root", Instant.now());

        slackRetentionSweeper.sweepNow();

        assertThat(jdbcTemplate.queryForList(
                        "SELECT slack_ts FROM slack.message WHERE workspace_id = ?", String.class, workspace.getId()))
                .containsExactly("freshmsg.1");
    }

    @Test
    @DisplayName("pruneParticipant array_removes only the target member, only in the target workspace")
    void pruneParticipantIsScoped() {
        Workspace other = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-prune-other"));
        long threadA = insertThreadWithParticipants(workspace.getId(), "CA", "root-a", 100L, 200L);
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

    private UUID lastFeedbackId = UUID.randomUUID();

    private boolean itemEnded(long threadId) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT removed_at IS NOT NULL FROM item WHERE workspace_id=? AND kind='chat.thread' AND source_id=?",
                Boolean.class,
                workspace.getId(),
                threadId));
    }

    private static String tsOf(Instant instant) {
        return String.format("%010d.000000", instant.getEpochSecond());
    }

    private long insertThread(String channelId, String threadTs, String lastTs) {
        SlackThread thread = new SlackThread();
        thread.setSlackTeamId("T1");
        thread.setWorkspaceId(workspace.getId());
        thread.setSlackChannelId(channelId);
        thread.setSlackThreadTs(threadTs);
        thread.setFirstTs(lastTs);
        thread.setLastTs(lastTs);
        thread.setMessageCount(1);
        return slackThreadRepository.save(thread).getId();
    }

    private long insertThreadWithParticipants(long workspaceId, String channelId, String threadTs, long... members) {
        // participant_account_ids is unmapped on the entity, so seed the row natively.
        StringBuilder arr = new StringBuilder("{");
        for (int i = 0; i < members.length; i++) {
            if (i > 0) {
                arr.append(',');
            }
            arr.append(members[i]);
        }
        arr.append('}');
        jdbcTemplate.update(
                "INSERT INTO slack.thread (workspace_id, slack_team_id, slack_channel_id, slack_thread_ts, first_ts,"
                        + " last_ts, message_count, participant_account_ids, created_at) VALUES (?, ?, ?, ?, ?, ?, 1,"
                        + " ?::bigint[], now())",
                workspaceId,
                "T1",
                channelId,
                threadTs,
                "1700000000.000000",
                "1700000000.000000",
                arr.toString());
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM slack.thread WHERE workspace_id = ? AND slack_channel_id = ? AND slack_thread_ts = ?",
                Long.class,
                workspaceId,
                channelId,
                threadTs);
        assertNotNull(id);
        return id;
    }

    private List<Long> participantIds(long threadId) {
        Long[] ids = jdbcTemplate.queryForObject(
                "SELECT participant_account_ids FROM slack.thread WHERE id = ?",
                (rs, n) -> (Long[]) rs.getArray(1).getArray(),
                threadId);
        return List.of(ids);
    }

    private void insertMessage(String slackTs, String slackThreadTs, Instant ingestedAt) {
        jdbcTemplate.update(
                "INSERT INTO slack.message (workspace_id, slack_team_id, slack_channel_id, slack_ts, slack_thread_ts,"
                        + " ingested_at) VALUES (?, ?, ?, ?, ?, ?)",
                workspace.getId(),
                "T1",
                "C1",
                slackTs,
                slackThreadTs,
                Timestamp.from(ingestedAt));
    }

    private UUID seedBoundConversation(long threadId) {
        var bound = SlackThreadTestSupport.seedBoundConversation(
                reviews,
                assignments,
                reviewItems,
                items,
                practiceResultRepository,
                feedbackRepository,
                feedbackEvidenceRepository,
                workspace.getId(),
                practice,
                threadId,
                recipientAccountId);
        lastFeedbackId = bound.feedbackId();
        return bound.resultId();
    }

    private UUID seedResult(ItemKind kind, long sourceId) {
        return SlackThreadTestSupport.seedResult(
                reviews,
                assignments,
                reviewItems,
                jdbcTemplate,
                practiceResultRepository,
                workspace.getId(),
                practice,
                kind,
                sourceId,
                recipientAccountId);
    }

    private Practice savePractice(Workspace ws) {
        return SlackThreadTestSupport.newPractice(practiceVersions, ws, "retain-practice");
    }
}
