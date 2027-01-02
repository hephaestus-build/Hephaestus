package de.tum.cit.aet.hephaestus.context.integrations.slack.commands;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.StoredChecks;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckEvidence;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.DutyBasis;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ProblemCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.admission.AdmittedResultFixtures;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.runs.model.ReviewPractice;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewPracticeStatus;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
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
        identity.setServerId(Objects.requireNonNull(provider.getId()));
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
        var connection = ConnectionFixtures.slack(workspaceId, new SlackConfig(team, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long id = Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        return new MessageTeam(
                workspaceId, team, null, new ConnectionFencingToken(id, IntegrationKind.SLACK, 0, 0), null);
    }

    /** Seed one monitored channel with an explicit consent state. */
    public void seedChannel(long workspaceId, String teamId, String channelId, String consentState) {
        jdbc.update(
                """
            INSERT INTO slack.channel (workspace_id,connection_id,server_id,slack_team_id,slack_channel_id,channel_name,consent_state,created_at)
            VALUES (?, ?, ?, ?, ?, 'engineering', ?, now())
            """, workspaceId, connectionId, WorkFixtures.slackServer(workspaceId), teamId, channelId, consentState);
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

    public record ThreadCheck(UUID checkId, UUID responseId) {}

    public static Practice newPractice(PracticeVersionService versions, Workspace workspace, String slugPrefix) {
        PracticeDefinition definition = OM.treeToValue(OM.readTree("""
            {"name":"Test practice","reviewOn":{"events":["settled"],"state":{}},
             "appliesWhen":null,"about":"AUTHOR","reads":{"sources":[{"source":"slack.conversation.thread","need":"REQUIRED"}]},
             "reviewedBy":{"by":"HEPHAESTUS","humanReason":null,"limits":[]},"criteria":"Give a clear answer.",
             "script":null,"commentAtPlace":false,"guidance":{"whyItMatters":null,"whatGoodLooksLike":null,"goingWell":null,"visual":null,"guide":null}}
            """), PracticeDefinition.class);
        return versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                slugPrefix + "-" + UUID.randomUUID(),
                PracticeKind.of(ThreadEvents.THREAD),
                definition,
                null,
                0,
                null));
    }

    public static ReviewCheck seedCheck(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            ItemRef item,
            StoredChecks stored,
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
        String explanation = "The question does not say which build failed.";
        var problem = new ProblemCandidate(
                0,
                null,
                Severity.MINOR,
                explanation,
                explanation,
                List.of(AdmittedResultFixtures.citation("slack.thread.messages")),
                new DutyBasis("Name the build", 0, explanation),
                null);
        var check = stored.store(
                workspaceId,
                review.getId(),
                item.kind().value(),
                new CheckCandidate(
                        practice.getId(),
                        Objects.requireNonNull(practice.getCurrentVersion().getId()),
                        item.itemId(),
                        "test-version",
                        About.account(developerId, AboutRole.AUTHOR.name()),
                        CheckOutcome.NOT_MET,
                        explanation,
                        explanation,
                        new CheckEvidence(List.of(), null, null, List.of()),
                        null,
                        WorkflowFacts.empty(),
                        List.of(problem)),
                null,
                at);
        assignment.judge();
        reviewItems.saveAndFlush(assignment);
        return check;
    }

    public static ThreadCheck seedThreadCheck(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            JdbcTemplate jdbc,
            StoredChecks stored,
            long workspaceId,
            Practice practice,
            long threadId,
            long developerId) {
        var item = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT item_id, connection_id FROM slack.thread WHERE workspace_id=? AND id=?",
                (row, index) -> new ItemRef(workspaceId, row.getLong(1), ThreadEvents.THREAD, row.getLong(2)),
                workspaceId,
                threadId));
        return seedThreadCheck(
                reviews, assignments, reviewItems, jdbc, item, stored, workspaceId, practice, developerId);
    }

    public static ThreadCheck seedThreadCheck(
            ReviewRepository reviews,
            ReviewPracticeRepository assignments,
            ReviewItemRepository reviewItems,
            JdbcTemplate jdbc,
            ItemRef item,
            StoredChecks stored,
            long workspaceId,
            Practice practice,
            long developerId) {
        var check = seedCheck(reviews, assignments, reviewItems, item, stored, workspaceId, practice, developerId);
        return new ThreadCheck(
                check.getId(), PracticeModelTestFixtures.response(jdbc, check, "The build is in the link."));
    }
}
