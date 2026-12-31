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
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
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
            INSERT INTO slack_monitored_channel (workspace_id,connection_id,slack_team_id,slack_channel_id,channel_name,consent_state,created_at)
            VALUES (?, ?, ?, ?, 'engineering', ?, now())
            """, workspaceId, connectionId, teamId, channelId, consentState);
    }

    /**
     * Seed a thread aggregate with an explicit participant member-id set (text array literal → {@code bigint[]}).
     *
     * @param participantArrayLiteral e.g. {@code "{100,101}"}
     */
    public void seedThread(
            long workspaceId,
            String channelId,
            @Nullable String threadTs,
            String lastTs,
            int messageCount,
            String participantArrayLiteral) {
        jdbc.update(
                "INSERT INTO slack_thread (workspace_id, connection_id, slack_team_id, slack_channel_id,"
                        + " slack_thread_ts, first_ts, last_ts, message_count, participant_account_ids, created_at) VALUES"
                        + " (?, (SELECT connection_id FROM slack_monitored_channel WHERE workspace_id=? AND"
                        + " slack_channel_id=?), (SELECT slack_team_id FROM slack_monitored_channel WHERE workspace_id=?"
                        + " AND slack_channel_id=?), ?, ?, ?, ?, ?, CAST(? AS bigint[]), now())",
                workspaceId,
                workspaceId,
                channelId,
                workspaceId,
                channelId,
                channelId,
                threadTs,
                threadTs,
                lastTs,
                messageCount,
                participantArrayLiteral);
    }

    /** Seed one non-tombstoned message (author {@code U1}). */
    public void seedMessage(
            long workspaceId, String teamId, String channelId, String ts, @Nullable String threadTs, String text) {
        jdbc.update(
                "INSERT INTO slack_message (workspace_id,connection_id, slack_team_id, slack_channel_id, slack_ts,"
                        + " slack_thread_ts, author_slack_user_id, text, ingested_at) VALUES (?, (SELECT connection_id"
                        + " FROM slack_monitored_channel WHERE workspace_id=? AND slack_channel_id=? AND slack_team_id=?),"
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

    /** A result on a Slack thread with active consent and a complete record of the evidence the review copied. */
    public Result readableFeedbackSupport(
            PracticeModelTestFixtures practiceRows, Workspace workspace, String team, long account, String summary) {
        long workspaceId = workspace.getId();
        String channel = "CFEEDBACK";
        String threadTs = "100.000001";
        seedChannel(workspaceId, team, channel, "ACTIVE");
        seedThread(workspaceId, channel, threadTs, threadTs, 1, "{" + account + "}");
        seedMessage(workspaceId, team, channel, threadTs, null, "The review explains a tradeoff.");
        long threadId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM slack_thread WHERE workspace_id=? AND slack_channel_id=? AND slack_thread_ts=?",
                Long.class,
                workspaceId,
                channel,
                threadTs));
        var work = practiceRows.work(
                workspace,
                "slack-feedback-support",
                ThreadEvents.THREAD.value(),
                threadId,
                ReviewAudience.PERSONAL,
                Objects.requireNonNull(connectionId));
        var result = practiceRows.result(work, account, summary);
        jdbc.update("""
            UPDATE review_item SET detail='{"custody":{"complete":true,"refused":false,"repositoryIds":[],"sourceJobIds":[]}}'
            WHERE workspace_id=? AND review_id=? AND practice_id=? AND item_id=?
            """, workspaceId, result.getReviewId(), result.getPracticeId(), result.getItemId());
        return result;
    }

    private static final ObjectMapper OM = new ObjectMapper();

    public record BoundConversation(UUID resultId, UUID feedbackId) {}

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

    public static UUID seedResult(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            JdbcTemplate jdbc,
            ResultRepository results,
            long workspaceId,
            Practice practice,
            ItemKind kind,
            long sourceId,
            long developerId) {
        long itemId = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_tool, source_id) VALUES (?, ?, ?, ?) RETURNING id",
                Long.class,
                workspaceId,
                kind.value(),
                WorkspaceTestFixtures.toolOf(kind.value()),
                sourceId));
        var item = new ItemRef(workspaceId, itemId, kind, sourceId, null);
        return seedResult(reviews, assignments, reviewItems, item, results, workspaceId, practice, developerId);
    }

    private static UUID seedResult(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            ItemRef item,
            ResultRepository results,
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
        var result = results.saveAndFlush(Result.builder()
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
                .outcome(ResultOutcome.MET)
                .facts(OM.valueToTree(WorkflowFacts.empty()))
                .recordedAt(at)
                .build());
        assignment.judge();
        reviewItems.saveAndFlush(assignment);
        return result.getId();
    }

    public static BoundConversation seedBoundConversation(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            ItemIndexService items,
            ResultRepository results,
            FeedbackRepository feedbacks,
            FeedbackBasisRepository bases,
            long workspaceId,
            Practice practice,
            long threadId,
            long developerId) {
        var item = items.upsert(new ItemRegistration(workspaceId, ThreadEvents.THREAD, threadId, null));
        return seedBoundConversation(
                reviews, assignments, reviewItems, item, results, feedbacks, bases, workspaceId, practice, developerId);
    }

    public static BoundConversation seedBoundConversation(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            ItemRef item,
            ResultRepository results,
            FeedbackRepository feedbacks,
            FeedbackBasisRepository bases,
            long workspaceId,
            Practice practice,
            long developerId) {
        UUID resultId =
                seedResult(reviews, assignments, reviewItems, item, results, workspaceId, practice, developerId);
        var result = results.findById(resultId).orElseThrow();
        var feedback = feedbacks.save(Feedback.builder()
                .id(UUID.randomUUID())
                .reviewId(result.getReviewId())
                .workspaceId(workspaceId)
                .itemKind("slack.thread")
                .itemId(result.getItemId())
                .developerId(developerId)
                .destination(FeedbackDestination.CONVERSATION)
                .state(FeedbackState.READY)
                .createdAt(Instant.now())
                .build());
        bases.save(TextSource.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .feedbackId(feedback.getId())
                .resultId(resultId)
                .developerId(developerId)
                .ordinal(0)
                .build());
        return new BoundConversation(resultId, feedback.getId());
    }
}
