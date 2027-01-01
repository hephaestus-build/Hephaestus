package de.tum.cit.aet.hephaestus.mentoring.integrations.slack;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.TextSource;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

public final class SlackThreadTestSupport {

    public static long accountWithIdentity(
            AccountRepository accounts,
            IdentityRepository identities,
            IdentityProvider provider,
            long nativeId,
            String login) {
        var account = accounts.saveAndFlush(new Account(login));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(Long.toString(nativeId));
        identity.setLinkedVia(Identity.LinkedVia.SIGN_IN);
        identities.saveAndFlush(identity);
        return Objects.requireNonNull(account.getId());
    }

    private final JdbcTemplate jdbc;
    private final @Nullable Long connectionId;

    public SlackThreadTestSupport(JdbcTemplate jdbc) {
        this(jdbc, null);
    }

    public SlackThreadTestSupport(JdbcTemplate jdbc, @Nullable Long connectionId) {
        this.jdbc = jdbc;
        this.connectionId = connectionId;
    }

    /** A real connection for fixtures that use the channel foreign key. */
    public static MessageTeam connect(ConnectionRepository connections, long workspaceId, String team) {
        var connection = new Connection(workspaceId, IntegrationKind.SLACK, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long id = Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        return new MessageTeam(
                workspaceId, team, null, new ConnectionFencingToken(id, IntegrationKind.SLACK, 0, 0), null);
    }

    /** Seed one monitored channel with an explicit consent state. */
    public void seedChannel(long workspaceId, String teamId, String channelId, String consentState) {
        jdbc.update("""
            INSERT INTO slack.channel (workspace_id,connection_id,slack_team_id,slack_channel_id,channel_name,consent_state,created_at)
            VALUES (?, ?, ?, ?, 'engineering', ?, now())
            """, workspaceId, connectionId, teamId, channelId, consentState);
    }

    /**
     * Seed a thread aggregate with an explicit participant member-id set (text array literal → {@code bigint[]}).
     *
     * @param participantArrayLiteral e.g. {@code "{100,101}"}
     */
    public ItemRef seedThread(
            long workspaceId,
            String channelId,
            String threadTs,
            String lastTs,
            int messageCount,
            String participantArrayLiteral) {
        record Channel(long connection, String team) {}
        var channel = Objects.requireNonNull(jdbc.queryForObject(
                """
                SELECT connection_id, slack_team_id FROM slack.channel
                WHERE workspace_id=? AND slack_channel_id=?
                """, (row, index) -> new Channel(row.getLong(1), row.getString(2)), workspaceId, channelId));
        WorkspaceTestFixtures.providerOf(workspaceId, channel.connection());
        var item = WorkFixtures.supply(
                workspaceId,
                channel.connection(),
                ThreadEvents.THREAD,
                SlackThreadRemoval.place(channel.team(), channelId, threadTs),
                null);
        jdbc.update(
                """
                INSERT INTO slack.thread (workspace_id, connection_id, item_id, slack_team_id, slack_channel_id,
                    slack_thread_ts, first_ts, last_ts, message_count, participant_account_ids, created_at)
                SELECT workspace_id, connection_id, ?, slack_team_id, slack_channel_id, ?, ?, ?, ?, CAST(? AS bigint[]), now()
                FROM slack.channel WHERE workspace_id=? AND connection_id=? AND slack_channel_id=?
                """,
                item.itemId(),
                threadTs,
                threadTs,
                lastTs,
                messageCount,
                participantArrayLiteral,
                workspaceId,
                item.connectionId(),
                channelId);
        return item;
    }

    /** Seed one non-tombstoned message (author {@code U1}). */
    public void seedMessage(
            long workspaceId, String teamId, String channelId, String ts, @Nullable String threadTs, String text) {
        jdbc.update(
                "INSERT INTO slack.message (workspace_id,connection_id, slack_team_id, slack_channel_id, slack_ts,"
                        + " slack_thread_ts, author_slack_user_id, text, ingested_at) VALUES (?, (SELECT connection_id"
                        + " FROM slack.channel WHERE workspace_id=? AND slack_channel_id=? AND slack_team_id=?),"
                        + " ?, ?, ?, ?, 'U1', ?, now())",
                workspaceId,
                workspaceId,
                channelId,
                teamId,
                teamId,
                channelId,
                ts,
                threadTs,
                text);
    }

    private static final ObjectMapper OM = new ObjectMapper();

    public record BoundConversation(UUID checkId, UUID feedbackId) {}

    public static Practice newPractice(PracticeVersionService versions, Workspace workspace, String slugPrefix) {
        PracticeDefinition definition = OM.treeToValue(OM.readTree("""
            {"name":"Test practice","reviewOn":{"events":["chat.thread.settled"],"state":{}},
             "appliesWhen":null,"about":"AUTHOR","reads":{"sources":[{"source":"slack.conversation.thread","need":"REQUIRED"}]},
             "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"criteria":"Give a clear answer.",
             "script":null,"lineNotes":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}
            """), PracticeDefinition.class);
        return versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                slugPrefix + "-" + UUID.randomUUID(),
                ThreadEvents.THREAD,
                definition,
                null,
                0,
                null));
    }

    public static UUID seedCheck(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            ItemRef item,
            CheckRepository checks,
            long workspaceId,
            Practice practice,
            long developerId) {
        Instant at = Instant.now();
        var review = reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .itemId(item.itemId())
                .itemKind(item.kind().value())
                .kind(ReviewKind.ITEM)
                .itemVersion("test-version")
                .origin(ReviewOrigin.EVENT)
                .versionKind(ReviewVersionKind.ITEM_REVISION)
                .audience(ReviewAudience.PERSONAL)
                .status(ReviewStatus.COMPLETE)
                .orderedAt(at)
                .createdAt(at)
                .admittedAt(at)
                .completedAt(at)
                .build());
        assignments.saveAndFlush(ReviewPractice.builder()
                .workspaceId(workspaceId)
                .reviewId(review.getId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .status(ReviewPracticeStatus.DONE)
                .build());
        var assignment = reviewItems.saveAndFlush(ReviewItem.builder()
                .workspaceId(workspaceId)
                .reviewId(review.getId())
                .practiceId(practice.getId())
                .itemId(item.itemId())
                .itemKind(item.kind().value())
                .itemVersion("test-version")
                .state(ReviewItemState.LISTED)
                .build());
        var check = checks.saveAndFlush(ReviewCheck.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .reviewId(review.getId())
                .practiceId(practice.getId())
                .practiceVersionId(practice.getCurrentVersion().getId())
                .itemId(item.itemId())
                .itemKind(item.kind().value())
                .revision("test-version")
                .aboutAccountId(developerId)
                .aboutRole("AUTHOR")
                .outcome(CheckOutcome.MET)
                .facts(OM.valueToTree(WorkflowFacts.empty()))
                .recordedAt(at)
                .build());
        assignment.judge();
        reviewItems.saveAndFlush(assignment);
        return check.getId();
    }

    public static BoundConversation seedBoundConversation(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            JdbcTemplate jdbc,
            CheckRepository checks,
            FeedbackRepository feedbacks,
            FeedbackBasisRepository bases,
            long workspaceId,
            Practice practice,
            long threadId,
            long developerId) {
        var item = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT item_id, connection_id FROM slack.thread WHERE workspace_id=? AND id=?",
                (row, index) -> new ItemRef(workspaceId, row.getLong(1), ThreadEvents.THREAD, row.getLong(2)),
                workspaceId,
                threadId));
        return seedBoundConversation(
                reviews, assignments, reviewItems, item, checks, feedbacks, bases, workspaceId, practice, developerId);
    }

    public static BoundConversation seedBoundConversation(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            ItemRef item,
            CheckRepository checks,
            FeedbackRepository feedbacks,
            FeedbackBasisRepository bases,
            long workspaceId,
            Practice practice,
            long developerId) {
        UUID checkId = seedCheck(reviews, assignments, reviewItems, item, checks, workspaceId, practice, developerId);
        var check = checks.findById(checkId).orElseThrow();
        var feedback = feedbacks.save(Feedback.builder()
                .id(UUID.randomUUID())
                .reviewId(check.getReviewId())
                .workspaceId(workspaceId)
                .itemKind(item.kind().value())
                .itemId(check.getItemId())
                .developerId(developerId)
                .destination(FeedbackDestination.CONVERSATION)
                .state(FeedbackState.READY)
                .createdAt(Instant.now())
                .build());
        bases.save(TextSource.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .feedbackId(feedback.getId())
                .checkId(checkId)
                .developerId(developerId)
                .ordinal(0)
                .build());
        return new BoundConversation(checkId, feedback.getId());
    }
}
