package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.ai.models.spi.ModelKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback.ScriptedGitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.RoleHolder;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.triggers.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedCommentThreads;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewCommandSettlementIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData work;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private ScriptedGitHub github;

    @Autowired
    private ScriptedGitLabNotes gitlab;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private ReviewTermination termination;

    @BeforeEach
    void allowReplies() {
        SilentModeRows.turnOff(fixtureSql);
    }

    @AfterEach
    void restoreSilentMode() {
        SilentModeRows.turnOn(fixtureSql);
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldTellTheWorkSessionAndCompleteThePublicationWhenTheRequestIsInvalid(IntegrationKind kind) {
        var target = command(kind);
        var event = target.event();
        var item = productItems.require(event.workspaceId(), event.itemId());
        doThrow(new InvalidInputException("private test detail"))
                .when(productItems)
                .pin(eq(item), isNull());

        assertRefused(target, "it could not be started.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldTellTheWorkSessionAndCompleteThePublicationWhenTheModelIsUnavailable(IntegrationKind kind) {
        var target = command(kind);
        var event = target.event();
        var item = productItems.require(event.workspaceId(), event.itemId());
        var author = new PersonIdentity(event.serverId(), Long.toString(event.authorNativeId()), null);
        var version = (ProductItemQuery.CurrentWorkVersion.Known) OrganizationJobs.workspace(event.workspaceId())
                .call(() -> productItems.currentWorkVersion(event.workspaceId(), event.itemId()));
        var pinned = ItemFixtures.snapshot(item, Map.of("state", "OPEN", "draft", "false"))
                .version(new ItemVersion(version.value(), null))
                .integration(new WorkspaceConnectionRef(
                        kind, event.workspaceId(), null, Objects.requireNonNull(item.connectionId())))
                .roles(List.of(new RoleHolder(AboutRole.AUTHOR, author, true, false)))
                .build();
        doReturn(pinned).when(productItems).pin(eq(item), nullable(ItemVersion.class));
        data.turnOnAWorkflow(event.workspaceId());
        when(budget.canRequest(event.workspaceId())).thenReturn(true);
        when(models.models(eq(event.workspaceId()), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));

        assertRefused(
                target,
                "an AI review is not available for this "
                        + (IntegrationKind.GITHUB.equals(kind) ? "pull request" : "merge request")
                        + " now.");
    }

    private long connect(long workspace, IntegrationKind kind, ConnectionConfig config) {
        // The scenario already has the GitHub connection, and a workspace has one.
        var connection = connections.findByWorkspaceId(workspace).stream()
                .filter(stored -> stored.getKind().equals(kind))
                .findFirst()
                .orElseGet(() -> new Connection(workspace, kind, config));
        connection.setCredentials(new BearerToken("test-review-command-" + workspace, null), credentials);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connections.saveAndFlush(connection).getId();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldTellTheWorkSessionThatACommentWaitsWhenAReviewFoundNothingToSay(IntegrationKind kind) {
        var target = command(kind);

        end(commandedReview(target, CheckOutcome.MET));
        ActionTestSupport.drain(executor, jdbc);

        assertAsked(target, "the review that a person asked for in a comment ended, and the comment has no answer");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldTellTheWorkSessionThatACommentWaitsWhenWorkCopiesAreOff(IntegrationKind kind) {
        var target = command(kind);
        var check = commandedReview(target, CheckOutcome.NOT_MET);
        PracticeSettingsFixtures.workCopyOff(check.getWorkspaceId());
        var now = Instant.now();

        transactions.executeWithoutResult(transaction -> termination.complete(
                check.getWorkspaceId(),
                check.getReviewId(),
                new ReviewCompletion(ReviewStatus.PARTIAL, ReviewStopReason.COMPOSITION_UNCONFIRMED, now, now)));
        ActionTestSupport.drain(executor, jdbc);

        assertAsked(target, "the review that a person asked for in a comment ended, and the comment has no answer");
    }

    @ParameterizedTest
    @ValueSource(strings = {"GITHUB", "GITLAB"})
    void shouldTellTheWorkSessionThatACommentWaitsWhenTheReviewWasCancelled(IntegrationKind kind) {
        var target = command(kind);
        var check = commandedReview(target, CheckOutcome.NOT_MET);
        transactions.executeWithoutResult(
                transaction -> termination.cancel(check.getWorkspaceId(), check.getReviewId()));
        ActionTestSupport.drain(executor, jdbc);
        assertAsked(
                target,
                "the review that a person asked for in a comment ended without a check, and the comment has no answer");
    }

    /** The server writes no answer of its own: the shared session learns that one is due, and decides. */
    private void assertAsked(ReplyTarget target, String news) {
        assertThat(answers(target)).isEmpty();
        assertThat(asked(target)).containsExactly(news);
    }

    /** The news of an item opens only to its workspace, so the owner of the tables reads it here. */
    private static List<String> asked(ReplyTarget target) {
        var event = target.event();
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForList(
                        "SELECT what FROM item_news WHERE workspace_id = ? AND item_id = ? AND news_id = ?",
                        String.class,
                        event.workspaceId(),
                        event.itemId(),
                        "asked:" + event.kind().name() + ":" + event.commentId())
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private static List<ScriptedCommentThreads.Comment> answers(ReplyTarget target) {
        return target.replies().on(target.thread()).stream()
                .filter(comment -> !comment.id().equals(target.command()))
                .toList();
    }

    /** A running review that the command requested, with one recorded check. */
    private ReviewCheck commandedReview(ReplyTarget target, CheckOutcome outcome) {
        var check = data.check(target.scenario(), outcome, Instant.now(), ReviewStatus.RUNNING);
        data.answered(check);
        var event = target.event();
        fixtureRows.update(
                "UPDATE review SET checks = checks || jsonb_build_object('commentAnswer', jsonb_build_object("
                        + "'kind', ?::text, 'commentId', ?::bigint, 'address', ?::text)) WHERE workspace_id = ? AND id = ?",
                event.kind().name(),
                event.commentId(),
                event.thread(),
                event.workspaceId(),
                check.getReviewId());
        return check;
    }

    private void end(ReviewCheck check) {
        var now = Instant.now();
        transactions.executeWithoutResult(transaction -> termination.complete(
                check.getWorkspaceId(),
                check.getReviewId(),
                new ReviewCompletion(ReviewStatus.COMPLETE, null, now, now)));
    }

    /** The refusal is news too: the shared session decides whether the comment gets the reason as its answer. */
    private void assertRefused(ReplyTarget target, String reason) {
        var publication = publish(target.event());
        ActionTestSupport.drain(executor, jdbc);

        assertThat(answers(target)).isEmpty();
        assertThat(asked(target))
                .singleElement()
                .asString()
                .startsWith("a person asked for a review in a comment, and none started at ")
                .endsWith(": " + reason);
        assertThat(publicationStatus(publication)).isEmpty();
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        target.event().workspaceId(), target.event().itemId()))
                .isEmpty();
    }

    private long linkIdentity(Account account, long serverId) {
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(serverId);
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        identity.setProviderUserKey(Long.toString(nativeId));
        identities.saveAndFlush(identity);
        return nativeId;
    }

    private ReplyTarget command(IntegrationKind kind) {
        var seed = data.scenario();
        var workspace = seed.workspace();
        boolean isGitHub = IntegrationKind.GITHUB.equals(kind);
        var providerType = isGitHub ? IdentityProviderType.GITHUB : IdentityProviderType.GITLAB;
        String origin = isGitHub ? "https://github.com" : ScriptedGitLabNotes.SERVER;
        var provider = providers
                .findByTypeAndServerUrl(providerType, origin)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(providerType, origin)));
        long serverId = Objects.requireNonNull(provider.getId());
        long author = linkIdentity(seed.account(), serverId);

        ConnectionConfig config = isGitHub ? new GitHubPatConfig(null) : new GitLabConfig(origin, author, null);
        long connectionId = connect(workspace.getId(), kind, config);

        var scenario = work.pullRequest(seed, provider, null, connectionId);
        String connected = isGitHub ? "github.connected_repository" : "gitlab.connected_project";
        fixtureRows.update(
                "UPDATE " + connected + " SET repository_visibility_confirmed_at=now(), public_observation_at=now(), "
                        + WorkspaceTestFixtures.withCurrentAccess(connected)
                        + " WHERE workspace_id=? AND connection_id=?",
                workspace.getId(),
                connectionId);
        long item = scenario.item().getId();
        String repository = workspace.getAccountLogin() + "/work";
        String discussion = "gid://gitlab/Discussion/" + Long.toHexString(item);
        String address = isGitHub ? repository + "#1" : "gid://gitlab/MergeRequest/" + item + " " + discussion;
        var event = new BotCommandReceivedEvent(kind, workspace.getId(), item, serverId, author, item, address);
        // The reply first reads the thread: a command that is gone gets no answer.
        if (isGitHub) {
            github.personComment(repository, 1, item, "@hephaestus review");
            return new ReplyTarget(
                    scenario, event, github.threads(), ScriptedGitHub.pullRequest(repository, 1), "IC_person_" + item);
        }
        gitlab.personNote("gid://gitlab/MergeRequest/" + item, discussion, item, "@hephaestus review");
        return new ReplyTarget(scenario, event, gitlab.threads(), discussion, "gid://gitlab/DiscussionNote/" + item);
    }

    private UUID publish(BotCommandReceivedEvent event) {
        return Objects.requireNonNull(transactions.execute(transaction -> {
            events.publishEvent(event);
            return Objects.requireNonNull(fixtureRows.queryForObject(
                    """
                    SELECT id FROM event_publication
                    WHERE event_type=? AND serialized_event::jsonb->>'commentId'=?
                    """, UUID.class, BotCommandReceivedEvent.class.getName(), Long.toString(event.commentId())));
        }));
    }

    private List<@Nullable String> publicationStatus(UUID id) {
        return fixtureRows.queryForList("SELECT status FROM event_publication WHERE id=?", String.class, id);
    }

    private record ReplyTarget(
            ReviewIntegrationData.Scenario scenario,
            BotCommandReceivedEvent event,
            ScriptedCommentThreads replies,
            String thread,
            String command) {}
}
