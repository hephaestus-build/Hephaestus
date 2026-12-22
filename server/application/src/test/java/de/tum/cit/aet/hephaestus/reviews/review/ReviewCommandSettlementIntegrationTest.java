package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.scm.gitlab.feedback.ScriptedGitLabNotes;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedCommentThreads;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewCommandSettlementIntegrationTest extends AbstractResultAdmissionIntegrationTest {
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
    private JdbcTemplate jdbc;

    @Autowired
    private ActionExecutor executor;

    @BeforeEach
    void allowReplies() {
        jdbc.update("""
            INSERT INTO instance_settings(id,silent_mode_engaged,version) VALUES(1,false,0)
            ON CONFLICT(id) DO UPDATE SET silent_mode_engaged=false
            """);
    }

    @AfterEach
    void restoreSilentMode() {
        jdbc.update("UPDATE instance_settings SET silent_mode_engaged=true WHERE id=1");
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReplyAndCompleteThePublicationWhenTheRequestIsInvalid(IntegrationKind kind) {
        var target = command(kind);
        var event = target.event();
        var item = productItems.require(event.workspaceId(), event.itemId());
        doThrow(new InvalidInputException("private test detail"))
                .when(productItems)
                .pin(eq(item), isNull());

        assertRefused(target, "it could not be started.");
    }

    @ParameterizedTest
    @EnumSource(
            value = IntegrationKind.class,
            names = {"GITHUB", "GITLAB"})
    void shouldReplyAndCompleteThePublicationWhenTheModelIsUnavailable(IntegrationKind kind) {
        var target = command(kind);
        var event = target.event();
        var item = productItems.require(event.workspaceId(), event.itemId());
        var author = new PersonIdentity(event.providerId(), Long.toString(event.authorNativeId()), null);
        var pinned = ItemFixtures.snapshot(item, Map.of("state", "OPEN", "draft", "false"))
                .integration(new IntegrationRef(kind, event.workspaceId(), null))
                .roles(List.of(new RoleHolder(AboutRole.AUTHOR, author, true, false)))
                .build();
        doReturn(pinned).when(productItems).pin(eq(item), nullable(ItemVersion.class));
        when(budget.canRequest(event.workspaceId(), ReviewKind.ITEM, null)).thenReturn(true);
        when(models.models(eq(event.workspaceId()), anyList()))
                .thenReturn(List.of(new BoundModelSlot("review", ModelKind.CHAT, null)));

        assertRefused(
                target,
                "an AI review is not available for this "
                        + (kind == IntegrationKind.GITHUB ? "pull request" : "merge request")
                        + " now.");
    }

    private enum Change {
        REPOSITORY_NOT_MONITORED,
        CONNECTION_REPLACED
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void shouldNotPostAQueuedReplyWhenTheWorkspaceNoLongerReadsTheWork(Change change) {
        var target = command(IntegrationKind.GITHUB);
        var event = target.event();
        long workspace = event.workspaceId();
        var item = productItems.require(workspace, event.itemId());
        doThrow(new InvalidInputException("private test detail"))
                .when(productItems)
                .pin(eq(item), isNull());
        publish(event);

        switch (change) {
            case REPOSITORY_NOT_MONITORED ->
                assertThat(jdbc.update("DELETE FROM repository_to_monitor WHERE workspace_id = ?", workspace))
                        .isOne();
            case CONNECTION_REPLACED -> {
                transactions.executeWithoutResult(status -> connections
                        .findByWorkspaceId(workspace)
                        .forEach(
                                connection -> ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED)));
                connect(
                        target.workspace(),
                        IntegrationKind.GITHUB,
                        new ConnectionConfig.GitHubPatConfig("another-organization", null, Set.of()));
            }
        }
        ActionTestSupport.drain(executor, jdbc);

        assertThat(target.replies().on(target.thread()))
                .extracting(ScriptedCommentThreads.Comment::id)
                .containsExactly(target.command());
        assertThat(jdbc.queryForMap("""
                        SELECT state, stop_reason, write_started_at IS NOT NULL AS started FROM agent_action
                        WHERE workspace_id = ? AND kind = 'REVIEW_COMMAND_REPLY'
                        """, workspace))
                .containsEntry("state", "CANCELLED")
                .containsEntry("stop_reason", "WITHDRAWN")
                .containsEntry("started", false);
    }

    private void connect(Workspace workspace, IntegrationKind kind, ConnectionConfig config) {
        var connection = new Connection(workspace, kind, null, config);
        connection.setCredentials(new BearerToken("test-review-command", null), credentials);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        connections.saveAndFlush(connection);
    }

    private void assertRefused(ReplyTarget target, String reason) {
        var publication = publish(target.event());
        // The listener queues the reply; the outbox posts it.
        ActionTestSupport.drain(executor, jdbc);

        assertThat(target.replies().on(target.thread()))
                .filteredOn(comment -> !comment.id().equals(target.command()))
                .singleElement()
                .satisfies(reply -> {
                    assertThat(reply.body())
                            .startsWith("Hephaestus did not start a review: " + reason)
                            .doesNotContain("private test detail");
                    assertThat(jdbc.queryForMap("""
                            SELECT state, attempts, readback_ref FROM agent_action
                            WHERE workspace_id = ? AND kind = 'REVIEW_COMMAND_REPLY'
                            """, target.event().workspaceId()))
                            .containsEntry("state", "DONE")
                            .containsEntry("attempts", 1)
                            .containsEntry("readback_ref", reply.id());
                });
        assertThat(publicationStatus(publication)).isEmpty();
        assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(
                        target.event().workspaceId(), target.event().itemId()))
                .isEmpty();
    }

    private ReplyTarget command(IntegrationKind kind) {
        var seed = data.scenario();
        var workspace = seed.workspace();
        boolean isGitHub = kind == IntegrationKind.GITHUB;
        var providerType = isGitHub ? IdentityProviderType.GITHUB : IdentityProviderType.GITLAB;
        String origin = isGitHub ? "https://github.com" : ScriptedGitLabNotes.SERVER;
        var provider = providers
                .findByTypeAndServerUrl(providerType, origin)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(providerType, origin)));
        var identity = new Identity();
        identity.setAccount(seed.account());
        long providerId = Objects.requireNonNull(provider.getId());
        identity.setProviderId(providerId);
        long author = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        identity.setProviderUserKey(Long.toString(author));
        identities.saveAndFlush(identity);

        ConnectionConfig config = isGitHub
                ? new ConnectionConfig.GitHubPatConfig(workspace.getAccountLogin(), null, Set.of())
                : new ConnectionConfig.GitLabConfig(origin, author, null, Set.of(), null);
        connect(workspace, kind, config);

        long item = work.pullRequest(seed, provider, null).item().getId();
        String repository = workspace.getAccountLogin() + "/work";
        String discussion = "gid://gitlab/Discussion/" + Long.toHexString(item);
        String address = isGitHub ? repository + "#1" : "gid://gitlab/MergeRequest/" + item + " " + discussion;
        var event = new BotCommandReceivedEvent(kind, workspace.getId(), item, providerId, author, item, address);
        // The reply first reads the thread: a command that is gone gets no answer.
        if (isGitHub) {
            github.personComment(repository, 1, item, "@hephaestus review");
            return new ReplyTarget(
                    workspace, event, github.threads(), ScriptedGitHub.pullRequest(repository, 1), "IC_person_" + item);
        }
        gitlab.personNote("gid://gitlab/MergeRequest/" + item, discussion, item, "@hephaestus review");
        return new ReplyTarget(workspace, event, gitlab.threads(), discussion, "gid://gitlab/DiscussionNote/" + item);
    }

    private UUID publish(BotCommandReceivedEvent event) {
        return Objects.requireNonNull(transactions.execute(transaction -> {
            events.publishEvent(event);
            return Objects.requireNonNull(jdbc.queryForObject(
                    """
                    SELECT id FROM event_publication
                    WHERE event_type=? AND serialized_event::jsonb->>'commentId'=?
                    """, UUID.class, BotCommandReceivedEvent.class.getName(), Long.toString(event.commentId())));
        }));
    }

    private List<@Nullable String> publicationStatus(UUID id) {
        return jdbc.queryForList("SELECT status FROM event_publication WHERE id=?", String.class, id);
    }

    private record ReplyTarget(
            Workspace workspace,
            BotCommandReceivedEvent event,
            ScriptedCommentThreads replies,
            String thread,
            String command) {}
}
