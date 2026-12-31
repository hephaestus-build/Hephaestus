package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.dto.GitLabNoteEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

class GitLabDiscussionSyncServiceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private GitLabProjectAdmission projectAdmission;

    @Autowired
    private GitLabReadProgress progress;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private PullRequestReviewCommentRepository reviewComments;

    @Autowired
    private PullRequestReviewThreadRepository reviewThreads;

    @Autowired
    private UserRepository users;

    @Autowired
    private ApplicationEventPublisher applicationEvents;

    @Autowired
    private EntityManager entityManager;

    private long providerId;
    private long repositoryId;
    private long authorId;
    private long workspaceId;
    private final Instant at = Instant.parse("2025-01-03T10:11:12.123456Z");

    private void fixture(IdentityProviderType type) {
        String unique = UUID.randomUUID().toString();
        String serverUrl = "https://" + unique + ".example.com";
        providerId = Objects.requireNonNull(
                providers.saveAndFlush(new IdentityProvider(type, serverUrl)).getId());
        repositoryId = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,html_url,pushed_at,visibility)
            VALUES (1,?,'repo',?,false,false,false,'https://example.com/repo',now(),'PUBLIC') RETURNING id
            """, Long.class, providerId, "repair/" + unique));
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace("repair").withSlug("discussion-" + unique),
                serverUrl);
        workspaceId = Objects.requireNonNull(workspace.getId());
        var monitor = WorkspaceTestFixtures.repositoryMonitor(workspace, "repair/" + unique, 1L);
        monitors.saveAndFlush(monitor);
        authorId = author(2, "author");
    }

    private long author(long nativeId, String login) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES" + " (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                providerId,
                login));
    }

    private long issue(String type, int number, @Nullable Long author) {
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO issue(issue_type,native_id,provider_id,repository_id,number,
                    author_id,created_at,state,comments_count,is_locked,is_merged,title,is_draft,additions,deletions,changed_files,commits)
                VALUES (?,?,?, ?,?,?,?,'OPEN',0,false,false,'Work',false,0,0,0,0) RETURNING id
                """, Long.class, type, number, providerId, repositoryId, number, author, Timestamp.from(at)));
    }

    @Test
    void shouldPublishLiveReviewForWebhookStarterButNotItsReply() {
        fixture(IdentityProviderType.GITLAB);
        long prId = issue("PULL_REQUEST", 1, null);
        var publisher = mock(ApplicationEventPublisher.class);
        var userService = mock(GitLabUserService.class);
        var processor = new GitLabDiffNoteWebhookProcessor(
                userService,
                users,
                mock(LabelRepository.class),
                pullRequests,
                new GitLabPullRequestReviewThreadProcessor(
                        reviewThreads, pullRequests, publisher, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)),
                new GitLabPullRequestReviewCommentProcessor(
                        reviewComments,
                        pullRequests,
                        reviews,
                        publisher,
                        userService,
                        entityManager,
                        Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)),
                reviewComments,
                new GitLabReviewReconciler(reviews, pullRequests, publisher, mock(Removals.class)),
                new SimpleMeterRegistry());
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            var pr = pullRequests.findById(prId).orElseThrow();
            var author = users.findById(authorId).orElseThrow();
            when(userService.findOrCreateReportedUser(2L, providerId)).thenReturn(author);
            var context = ProcessingContext.forWebhook(
                    workspaceId, Objects.requireNonNull(pr.getRepository()), "create", IdentityProviderType.GITLAB);
            assertThat(processor.processDiffNote(note(30, at), context)).isNotNull();
            assertThat(processor.processDiffNote(note(31, at.plusSeconds(1)), context))
                    .isNotNull();
        });
        var reviewEvent = ArgumentCaptor.forClass(ScmDomainEvent.ReviewSubmitted.class);
        verify(publisher).publishEvent(reviewEvent.capture());
        assertThat(reviewEvent.getValue().context().isWebhook()).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pull_request_review WHERE pull_request_id=?", Integer.class, prId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pull_request_review_comment WHERE"
                                + " pull_request_id=? AND in_reply_to_id IS NOT NULL",
                        Integer.class,
                        prId))
                .isEqualTo(1);
    }

    /**
     * Diff notes that an earlier release stored under their editor leave the editor's synthetic review when a sync names
     * their author. The review stays while it holds a note, then goes with its activity. An APPROVED review with no note
     * is not a synthetic one and stays (#6206).
     */
    @Test
    void shouldDeleteTheEditorsReviewAndItsActivityOnceItsLastNoteTakesItsAuthor() {
        fixture(IdentityProviderType.GITLAB);
        // The test stores facts under each ID with the other's type, so the note's ID must not equal the review's.
        jdbc.queryForObject(
                "SELECT setval(pg_get_serial_sequence('pull_request_review_comment', 'id'),"
                        + " greatest(nextval(pg_get_serial_sequence('pull_request_review_comment', 'id')),"
                        + " nextval(pg_get_serial_sequence('pull_request_review', 'id')) + 1))",
                Long.class);
        long prId = issue("PULL_REQUEST", 1, null);
        long editorId = author(3, "editor");
        long otherWorkspaceId = otherWorkspace();
        var publisher = correctionsReachTheApplication();
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var threads = new GitLabPullRequestReviewThreadProcessor(reviewThreads, pullRequests, publisher, clock);
        var comments = new GitLabPullRequestReviewCommentProcessor(
                reviewComments, pullRequests, reviews, publisher, mock(GitLabUserService.class), entityManager, clock);
        var reconciler = new GitLabReviewReconciler(reviews, pullRequests, publisher, mock(Removals.class));
        var discussion = "gid://gitlab/Discussion/abcdef1234567890";
        var thread = new GitLabPullRequestReviewThreadProcessor.ThreadData(
                discussion, null, null, "file.java", 1, null, null, null, null, null, at, null);
        var write = new TransactionTemplate(transactions);
        long reviewId = Objects.requireNonNull(write.execute(status -> {
            var pr = pullRequests.findById(prId).orElseThrow();
            var provider = pr.getProviderId();
            var editor = users.findById(editorId).orElseThrow();
            var review = Objects.requireNonNull(reconciler.findOrCreateCommentedReview(
                    pr, editor, new GitLabReviewReconciler.Discussion(discussion, at, null), provider, null));
            for (long note : List.of(40L, 41L))
                assertThat(comments.findOrCreateComment(
                                diffNote(note),
                                new GitLabPullRequestReviewCommentProcessor.CommentContext(
                                        Objects.requireNonNull(
                                                threads.findOrCreateThread(thread, pr, provider, workspaceId)),
                                        pr,
                                        editor,
                                        provider,
                                        null,
                                        review,
                                        workspaceId,
                                        false,
                                        3L),
                                CommentRead.UNCONFIRMED))
                        .isNotNull();
            return review.getId();
        }));
        long noteId = commentId(40L);
        // Every workspace that monitors the repository holds the review as an item and facts about it and the note.
        for (long workspace : List.of(workspaceId, otherWorkspaceId)) {
            jdbc.update(
                    "INSERT INTO item(workspace_id, kind, source_id, created_at)"
                            + " VALUES (?, 'scm.pull_request_review', ?, now())",
                    workspace,
                    reviewId);
            fact(workspace, "REVIEW_COMMENTED", editorId, "review", reviewId);
            fact(workspace, "REVIEW_COMMENT_CREATED", editorId, "review_comment", noteId);
        }
        // Another kind of target with the same ID is not the review, nor the note.
        fact(workspaceId, "REVIEW_COMMENT_CREATED", editorId, "review_comment", reviewId);
        fact(workspaceId, "REVIEW_APPROVED", editorId, "review", noteId);

        write.executeWithoutResult(status -> correct(comments, threads, thread, prId, 40L));

        assertThat(reviewRows(reviewId)).isOne();
        assertThat(reviewActivity(reviewId)).isEqualTo(2);
        assertThat(actors("REVIEW_COMMENT_CREATED", noteId)).containsExactly(authorId, authorId);
        assertThat(jdbc.queryForList(
                        "SELECT actor_id FROM activity_event WHERE event_type='REVIEW_APPROVED' AND"
                                + " target_type='review' AND target_id=?",
                        Long.class,
                        noteId))
                .as("the move takes only the note's facts")
                .containsExactly(editorId);

        write.executeWithoutResult(status -> correct(comments, threads, thread, prId, 41L));

        assertThat(jdbc.queryForList(
                        "SELECT author_id FROM pull_request_review_comment WHERE pull_request_id=? AND review_id IS"
                                + " NULL",
                        Long.class,
                        prId))
                .containsExactly(authorId, authorId);
        assertThat(reviewRows(reviewId)).isZero();
        assertThat(reviewActivity(reviewId)).isZero();
        assertThat(actors("REVIEW_COMMENT_CREATED", reviewId)).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item WHERE kind='scm.pull_request_review' AND source_id=?"
                                + " AND removed_at IS NOT NULL",
                        Integer.class,
                        reviewId))
                .isEqualTo(2);

        long approved = Objects.requireNonNull(write.execute(status -> {
            var pr = pullRequests.findById(prId).orElseThrow();
            var other = reconciler.findOrCreateCommentedReview(
                    pr,
                    users.findById(editorId).orElseThrow(),
                    new GitLabReviewReconciler.Discussion("gid://gitlab/Discussion/fedcba0987654321", at, null),
                    pr.getProviderId(),
                    null);
            return Objects.requireNonNull(other).getId();
        }));
        jdbc.update("UPDATE pull_request_review SET state='APPROVED' WHERE id=?", approved);
        Integer deleted = write.execute(status -> reviews.deleteEmptyCommented(approved));
        assertThat(deleted).isZero();
        assertThat(reviewRows(approved)).isOne();
    }

    /** A sync names note {@code note}'s real author, as GitLab knows them. */
    private void correct(
            GitLabPullRequestReviewCommentProcessor comments,
            GitLabPullRequestReviewThreadProcessor threads,
            GitLabPullRequestReviewThreadProcessor.ThreadData thread,
            long prId,
            long note) {
        var pr = pullRequests.findById(prId).orElseThrow();
        var provider = pr.getProviderId();
        assertThat(comments.findOrCreateComment(
                        diffNote(note),
                        new GitLabPullRequestReviewCommentProcessor.CommentContext(
                                Objects.requireNonNull(threads.findOrCreateThread(thread, pr, provider, workspaceId)),
                                pr,
                                users.findById(authorId).orElseThrow(),
                                provider,
                                null,
                                null,
                                workspaceId,
                                true,
                                2L),
                        CommentRead.UNCONFIRMED))
                .isNotNull();
    }

    private GitLabPullRequestReviewCommentProcessor.DiffNoteData diffNote(long id) {
        return new GitLabPullRequestReviewCommentProcessor.DiffNoteData(
                "gid://gitlab/DiffNote/" + id,
                "Review comment",
                "https://example.com/note",
                "file.java",
                1,
                null,
                "file.java",
                "file.java",
                null,
                null,
                null,
                at,
                at);
    }

    private int reviewRows(long reviewId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM pull_request_review WHERE id=?", Integer.class, reviewId));
    }

    /** The review's facts in every workspace. */
    private int reviewActivity(long reviewId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM activity_event WHERE target_type='review' AND target_id=?",
                Integer.class,
                reviewId));
    }

    /** The actors of a review comment's facts of one type in every workspace. */
    private List<@Nullable Long> actors(String type, long commentId) {
        return jdbc.queryForList(
                "SELECT actor_id FROM activity_event WHERE event_type=? AND target_type='review_comment'"
                        + " AND target_id=? ORDER BY workspace_id",
                Long.class,
                type,
                commentId);
    }

    private void fact(long workspace, String type, long actor, String targetType, long targetId) {
        jdbc.update(
                """
                INSERT INTO activity_event(id,event_key,event_type,occurred_at,actor_id,workspace_id,repository_id,target_type,target_id)
                VALUES (?,?,?,?,?,?,?,?,?)
                """,
                UUID.randomUUID(),
                type + ":" + targetType + ":" + targetId,
                type,
                Timestamp.from(at),
                actor,
                workspace,
                repositoryId,
                targetType,
                targetId);
    }

    private long otherWorkspace() {
        return Objects.requireNonNull(workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("other-" + UUID.randomUUID()))
                .getId());
    }

    private long commentId(long nativeId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM pull_request_review_comment WHERE native_id=? AND provider_id=?",
                Long.class,
                nativeId,
                providerId));
    }

    /** A publisher whose review deletions and author corrections reach the application's listeners. */
    private ApplicationEventPublisher correctionsReachTheApplication() {
        var publisher = mock(ApplicationEventPublisher.class);
        doAnswer(call -> {
                    applicationEvents.publishEvent(call.<Object>getArgument(0));
                    return null;
                })
                .when(publisher)
                .publishEvent(any(ScmDomainEvent.ReviewDeleted.class));
        doAnswer(call -> {
                    applicationEvents.publishEvent(call.<Object>getArgument(0));
                    return null;
                })
                .when(publisher)
                .publishEvent(any(ScmDomainEvent.ReviewCommentAuthorCorrected.class));
        return publisher;
    }

    private GitLabNoteEventDTO note(long id, Instant createdAt) {
        return new GitLabNoteEventDTO(
                "note",
                "note",
                null,
                null,
                new GitLabNoteEventDTO.NoteAttributes(
                        id,
                        "Review comment",
                        "MergeRequest",
                        false,
                        false,
                        Map.of("new_path", "file.java", "new_line", 1),
                        null,
                        "create",
                        "https://example.com/note",
                        createdAt.toString(),
                        createdAt.toString(),
                        "abcdef1234567890",
                        "DiffNote",
                        2L,
                        1L,
                        null),
                null,
                new GitLabNoteEventDTO.EmbeddedMergeRequest(
                        1L,
                        1,
                        "Work",
                        "",
                        "opened",
                        false,
                        "feature",
                        "main",
                        "https://example.com/mr",
                        at.toString(),
                        at.toString(),
                        null,
                        null,
                        null,
                        null));
    }

    @ParameterizedTest
    @CsvSource({",", "false,", "true, INTERNAL", "true, REFUSED"})
    void shouldReadAnUnprovedDiscussionEvenWhenTheMergeRequestHasNoUserNotes(
            @Nullable Boolean whole, @Nullable UnstoredNotes missing) {
        fixture(IdentityProviderType.GITLAB);
        long id = issue("PULL_REQUEST", 1, null);
        if (whole != null)
            assertThat(pullRequests.recordMergeRequestDiscussion(workspaceId, id, whole, missing, null))
                    .isOne();
        var pr = pullRequests.findByIdWithRepository(id).orElseThrow();
        var repository = Objects.requireNonNull(pr.getRepository());
        var clients = mock(GitLabGraphQlClientProvider.class);
        var client = mock(HttpGraphQlClient.class);
        when(clients.forScope(eq(workspaceId), any())).thenReturn(client);
        when(clients.forConnection(eq(workspaceId), any(), any())).thenReturn(client);
        when(clients.getRateLimitRemaining(workspaceId)).thenReturn(5000);
        Map<String, Object> node = Map.of(
                "id",
                "gid://gitlab/MergeRequest/1",
                "iid",
                "1",
                "state",
                "opened",
                "userNotesCount",
                0,
                "approvedBy",
                Map.of("nodes", List.of()),
                "title",
                "Work",
                "createdAt",
                at.toString(),
                "updatedAt",
                at.toString());
        var listing = GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/" + repository.getNativeId(),
                                "mergeRequests",
                                Map.of("nodes", List.of(node), "pageInfo", Map.of("hasNextPage", false)))),
                List.of());
        var discussion = GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "mergeRequest",
                                Map.of(
                                        "id",
                                        "gid://gitlab/MergeRequest/1",
                                        "discussions",
                                        Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false))))),
                List.of());
        for (var page : Map.of("GetProjectMergeRequests", listing, "GetMergeRequestDiscussions", discussion)
                .entrySet()) {
            var request = mock(RequestSpec.class);
            when(client.documentName(page.getKey())).thenReturn(request);
            when(request.variable(anyString(), any())).thenReturn(request);
            when(request.execute()).thenReturn(Mono.just(page.getValue()));
        }
        var properties = new GitLabSyncProperties(Duration.ofSeconds(3), Duration.ofSeconds(3), Duration.ZERO);
        var responses = new GitLabGraphQlResponseHandler(new SimpleMeterRegistry());
        var discussions = new GitLabDiscussionSyncService(
                clients, responses, mock(), mock(), mock(), mock(), properties, projectAdmission, pullRequests);
        var processor = mock(GitLabMergeRequestProcessor.class);
        when(processor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(pr));
        var sync = new GitLabMergeRequestSyncService(
                clients,
                responses,
                processor,
                discussions,
                mock(),
                properties,
                mock(),
                projectAdmission,
                progress,
                new GitLabListReader(clients, responses, properties));

        assertThat(sync.syncMergeRequests(workspaceId, repository, null).status())
                .isEqualTo(SyncResult.Status.COMPLETED);

        verify(client).documentName("GetMergeRequestDiscussions");
        assertThat(pullRequests.findById(id).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.NONE);
        assertThat(jdbc.queryForObject("SELECT discussion_read_whole FROM issue WHERE id = ?", Boolean.class, id))
                .isTrue();
    }

    @ParameterizedTest
    @EnumSource(
            value = UnstoredNotes.class,
            names = {"INTERNAL", "REFUSED"})
    void shouldClearTheGapWhenTheLastUnstoredIssueNoteIsDeleted(UnstoredNotes missing) {
        fixture(IdentityProviderType.GITLAB);
        long id = issue("ISSUE", 1, null);
        assertThat(issues.recordIssueDiscussion(workspaceId, id, 0, 0, missing, null))
                .isOne();
        var parent = issues.findDiscussionTarget(workspaceId, id).orElseThrow();
        var clients = mock(GitLabGraphQlClientProvider.class);
        var end = Map.of("hasNextPage", false);
        var node = Map.of(
                "id",
                "gid://gitlab/Issue/1",
                "iid",
                "1",
                "title",
                "Work",
                "state",
                "opened",
                "confidential",
                false,
                "userNotesCount",
                0);
        var listing = Map.of(
                "id",
                "gid://gitlab/Project/" + parent.requireRepository().getNativeId(),
                "issues",
                Map.of("nodes", List.of(node), "pageInfo", end, "count", 1));
        var empty = Map.of(
                "issue",
                Map.of("id", "gid://gitlab/Issue/1", "notes", Map.of("nodes", List.of(), "pageInfo", end, "count", 0)));
        when(clients.forScope(eq(workspaceId), any())).thenReturn(ScriptedGraphQlClient.of(request -> {
            var data = switch (request.document()) {
                case "GetProjectIssues" -> listing;
                case "GetIssueNotes" -> empty;
                default -> throw new AssertionError(request.document());
            };
            return Mono.just(GraphQlResponses.of(Map.of("project", data), List.of()));
        }));
        when(clients.getRateLimitRemaining(workspaceId)).thenReturn(5000);
        var properties = new GitLabSyncProperties(Duration.ofSeconds(3), Duration.ofSeconds(3), Duration.ZERO);
        var responses = new GitLabGraphQlResponseHandler(new SimpleMeterRegistry());
        var notes = new GitLabNoteSyncService(
                clients,
                responses,
                mock(),
                properties,
                new TransactionTemplate(transactions),
                projectAdmission,
                issues);
        var processor = mock(GitLabIssueProcessor.class);
        when(processor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(parent));
        var sync = new GitLabIssueSyncService(
                clients,
                responses,
                processor,
                notes,
                properties,
                projectAdmission,
                progress,
                new GitLabListReader(clients, responses, properties));

        assertThat(sync.syncIssues(workspaceId, parent.requireRepository(), null)
                        .status())
                .isEqualTo(SyncResult.Status.COMPLETED);

        var stored = issues.findById(id).orElseThrow();
        assertThat(stored.getDiscussionUnstoredNotes()).isEqualTo(UnstoredNotes.NONE);
        assertThat(stored.getCommentsCount()).isZero();
    }

    @Test
    void shouldStoreOnlyTheThreadStarterAsAReviewWhenGitLabDiscussionIsSynced() {
        fixture(IdentityProviderType.GITLAB);
        long prId = issue("PULL_REQUEST", 1, null);
        assertThat(pullRequests.recordMergeRequestDiscussion(workspaceId, prId, true, UnstoredNotes.REFUSED, null))
                .isOne();
        long replyAuthorId = author(3, "reply-author");
        var people = people(replyAuthorId, new AtomicBoolean());

        String body = "Already running.\n"
                + DeliveryKeys.replyMarker(DeliveryKeys.key(DeliveryKeys.Kind.REPLY, workspaceId, "diff sync fixture"));
        var answer = new HashMap<>(reply());
        answer.put("body", body);
        assertThat(syncDiscussion(prId, List.of(root(), answer), people, mock(GitLabUserService.class), mock()))
                .isEqualTo(2);

        assertThat(jdbc.queryForList(
                        "SELECT body FROM pull_request_review_comment WHERE pull_request_id=? AND native_id=31",
                        String.class,
                        prId))
                .containsExactly(body);
        assertThat(pullRequests.findById(prId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.NONE);
        assertThat(jdbc.queryForList(
                        "SELECT author_id FROM pull_request_review WHERE pull_request_id=?", Long.class, prId))
                .containsExactly(authorId);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pull_request_review_comment WHERE" + " pull_request_id=?",
                        Long.class,
                        prId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pull_request_review_comment WHERE"
                                + " pull_request_id=? AND in_reply_to_id IS NOT NULL",
                        Long.class,
                        prId))
                .isEqualTo(1);
    }

    /**
     * An erased person's note that was never stored stays unstored. Their discussion keeps one thread, which holds only
     * the reply, and the reply is the first note that the thread stores, so it starts the review, as on the webhook.
     */
    @Test
    void shouldStoreOnlyTheReplyOfADiscussionThatAnErasedPersonStarted() {
        fixture(IdentityProviderType.GITLAB);
        long prId = issue("PULL_REQUEST", 1, null);
        long replyAuthorId = author(3, "reply-author");
        var userService = mock(GitLabUserService.class);
        when(userService.erased(providerId, 2L)).thenReturn(true);

        syncDiscussion(
                prId, List.of(root(), reply()), people(replyAuthorId, new AtomicBoolean(true)), userService, mock());

        assertThat(threads(prId)).isOne();
        assertThat(jdbc.queryForList(
                        "SELECT native_id FROM pull_request_review_comment WHERE pull_request_id=? AND in_reply_to_id"
                                + " IS NULL",
                        Long.class,
                        prId))
                .containsExactly(31L);
        assertThat(jdbc.queryForList(
                        "SELECT author_id FROM pull_request_review WHERE pull_request_id=?", Long.class, prId))
                .containsExactly(replyAuthorId);
    }

    /**
     * The erasure of the discussion's starter commits after the sync checked the starter and before it inserts their
     * review. The database refuses the review and the whole discussion rolls back. The second attempt reads the erasure,
     * so the other person's reply is stored and the erased person's note is not (#6208).
     */
    @Test
    void shouldStoreTheOtherNotesWhenAnErasureCommitsDuringTheWriteOfTheReview() {
        fixture(IdentityProviderType.GITLAB);
        long prId = issue("PULL_REQUEST", 1, null);
        long replyAuthorId = author(3, "reply-author");
        var erased = new AtomicBoolean();
        var userService = mock(GitLabUserService.class);
        when(userService.erased(providerId, 2L)).thenAnswer(call -> erased.get());
        var removals = mock(Removals.class);
        when(removals.isRemoved(providerId, "2", null)).thenAnswer(call -> {
            // The check reads the state before the erasure, which commits on its own connection right after it.
            var erasure = new TransactionTemplate(transactions);
            erasure.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            erasure.executeWithoutResult(status -> databaseTestUtils.erase(providerId, "2", null));
            erased.set(true);
            return false;
        });
        var service = discussionService(
                List.of(root(), reply()), people(replyAuthorId, erased), userService, mock(), removals);
        var pr = (PullRequest) issues.findDiscussionTarget(workspaceId, prId).orElseThrow();

        assertThat(service.syncDiscussionsForMergeRequest(workspaceId, pr.requireRepository(), 1, pr))
                .isOne();

        verify(removals).isRemoved(providerId, "2", null);
        assertThat(jdbc.queryForList(
                        "SELECT native_id FROM pull_request_review_comment WHERE pull_request_id=?", Long.class, prId))
                .containsExactly(31L);
        assertThat(jdbc.queryForList(
                        "SELECT author_id FROM pull_request_review WHERE pull_request_id=?", Long.class, prId))
                .containsExactly(replyAuthorId);
        assertThat(pullRequests.findById(prId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.NONE);
    }

    /**
     * Erasure leaves the root of a discussion with no author and no words. The next sync keeps it as the root, so the
     * reply stays its reply and earns no review, as on the webhook, where the reply finds the stored root (#6206).
     */
    @Test
    void shouldKeepAWithheldRootThatTheReplyAnswers() {
        fixture(IdentityProviderType.GITLAB);
        long prId = issue("PULL_REQUEST", 1, null);
        long replyAuthorId = author(3, "reply-author");
        var erased = new AtomicBoolean();
        var people = people(replyAuthorId, erased);
        var userService = mock(GitLabUserService.class);
        when(userService.erased(providerId, 2L)).thenAnswer(call -> erased.get());
        syncDiscussion(prId, List.of(root(), reply()), people, userService, mock());
        // As the erasure catalog leaves the root author's rows: a GitLab review also loses its derived ID.
        jdbc.update(
                "UPDATE pull_request_review_comment SET author_id=NULL, body=NULL WHERE author_id=? AND provider_id=?",
                authorId,
                providerId);
        jdbc.update(
                "UPDATE pull_request_review SET author_id=NULL, body=NULL, native_id=-id WHERE author_id=?", authorId);
        erased.set(true);

        syncDiscussion(prId, List.of(root(), reply()), people, userService, mock());

        long rootId = commentId(30L);
        assertThat(threads(prId)).isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT in_reply_to_id FROM pull_request_review_comment WHERE native_id=31 AND provider_id=?",
                        Long.class,
                        providerId))
                .isEqualTo(rootId);
        assertThat(jdbc.queryForList("SELECT body FROM pull_request_review_comment WHERE id=?", String.class, rootId))
                .containsExactly((String) null);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pull_request_review WHERE pull_request_id=? AND author_id=?",
                        Integer.class,
                        prId,
                        replyAuthorId))
                .isZero();
    }

    /**
     * A note that an earlier release stored under its editor keeps its erased author's words until a sync reads it, as
     * the erasure finds a person's notes by their author. The sync withholds the note as the erasure would, and the
     * editor's emptied review goes with every workspace's facts about it and the note (#6206).
     */
    @Test
    void shouldWithholdANoteStoredUnderItsEditorOnceASyncNamesItsErasedAuthor() {
        fixture(IdentityProviderType.GITLAB);
        long prId = issue("PULL_REQUEST", 1, null);
        long editorId = author(3, "editor");
        long otherWorkspaceId = otherWorkspace();
        var publisher = correctionsReachTheApplication();
        var userService = mock(GitLabUserService.class);
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        var threads = new GitLabPullRequestReviewThreadProcessor(reviewThreads, pullRequests, publisher, clock);
        var comments = new GitLabPullRequestReviewCommentProcessor(
                reviewComments, pullRequests, reviews, publisher, userService, entityManager, clock);
        var reconciler = new GitLabReviewReconciler(reviews, pullRequests, publisher, mock(Removals.class));
        var discussion = "gid://gitlab/Discussion/abcdef1234567890";
        long reviewId = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            var pr = pullRequests.findById(prId).orElseThrow();
            var provider = pr.getProviderId();
            var editor = users.findById(editorId).orElseThrow();
            var review = Objects.requireNonNull(reconciler.findOrCreateCommentedReview(
                    pr, editor, new GitLabReviewReconciler.Discussion(discussion, at, null), provider, null));
            var thread = new GitLabPullRequestReviewThreadProcessor.ThreadData(
                    discussion, null, null, "file.java", 1, null, null, null, null, null, at, null);
            assertThat(comments.findOrCreateComment(
                            diffNote(30L),
                            new GitLabPullRequestReviewCommentProcessor.CommentContext(
                                    Objects.requireNonNull(
                                            threads.findOrCreateThread(thread, pr, provider, workspaceId)),
                                    pr,
                                    editor,
                                    provider,
                                    null,
                                    review,
                                    workspaceId,
                                    false,
                                    3L),
                            CommentRead.UNCONFIRMED))
                    .isNotNull();
            return review.getId();
        }));
        long noteId = commentId(30L);
        for (long workspace : List.of(workspaceId, otherWorkspaceId)) {
            fact(workspace, "REVIEW_COMMENTED", editorId, "review", reviewId);
            fact(workspace, "REVIEW_COMMENT_CREATED", editorId, "review_comment", noteId);
        }
        when(userService.erased(providerId, 2L)).thenReturn(true);

        syncDiscussion(prId, List.of(root()), people(editorId, new AtomicBoolean(true)), userService, publisher);

        assertThat(jdbc.queryForMap(
                        "SELECT author_id, body, review_id, thread_id FROM pull_request_review_comment WHERE id=?",
                        noteId))
                .containsEntry("author_id", null)
                .containsEntry("body", null)
                .containsEntry("review_id", null)
                .doesNotContainEntry("thread_id", null);
        assertThat(reviewRows(reviewId)).isZero();
        assertThat(reviewActivity(reviewId)).isZero();
        assertThat(actors("REVIEW_COMMENT_CREATED", noteId)).isEmpty();
        assertThat(pullRequests.findById(prId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.NONE);
    }

    private int threads(long prId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM pull_request_review_thread WHERE pull_request_id=?", Integer.class, prId));
    }

    /** The discussion's root note by user 2, who is erased in some tests. */
    private Map<String, Object> root() {
        return Map.of(
                "id",
                "gid://gitlab/DiffNote/30",
                "body",
                "Original comment",
                "createdAt",
                at.toString(),
                "author",
                Map.of("id", "gid://gitlab/User/2", "username", "author"),
                "position",
                Map.of("filePath", "file.java", "newPath", "file.java", "newLine", 1));
    }

    /** User 3's reply to the root note. */
    private Map<String, Object> reply() {
        return Map.of(
                "id",
                "gid://gitlab/DiffNote/31",
                "body",
                "Reply",
                "createdAt",
                at.plusSeconds(1).toString(),
                "author",
                Map.of("id", "gid://gitlab/User/3", "username", "reply-author"));
    }

    /**
     * GitLab's people: user 2 is {@link #authorId}, erased while {@code erased} holds, and user 3 is {@code otherId}.
     */
    private GitLabIssueCommentProcessor people(long otherId, AtomicBoolean erased) {
        var people = mock(GitLabIssueCommentProcessor.class);
        when(people.findOrCreateAuthor(any(GitLabUserLookup.class), eq(providerId)))
                .thenAnswer(call -> users.findById(
                                "author"
                                                .equals(call.<GitLabUserLookup>getArgument(0)
                                                        .username())
                                        ? authorId
                                        : otherId)
                        .orElseThrow());
        when(people.skipsNoteOfErasedAuthor(any(GitLabUserLookup.class), eq(providerId)))
                .thenAnswer(call -> erased.get()
                        && "author".equals(call.<GitLabUserLookup>getArgument(0).username()));
        when(people.isErased(any(GitLabUserLookup.class), eq(providerId)))
                .thenAnswer(call -> erased.get()
                        && "author".equals(call.<GitLabUserLookup>getArgument(0).username()));
        when(people.erased(providerId, 2L)).thenAnswer(call -> erased.get());
        return people;
    }

    /** Syncs merge request {@code prId}'s one diff discussion, which GitLab lists with {@code notes}. */
    private int syncDiscussion(
            long prId,
            List<Map<String, Object>> notes,
            GitLabIssueCommentProcessor people,
            GitLabUserService userService,
            ApplicationEventPublisher publisher) {
        var service = discussionService(notes, people, userService, publisher, mock(Removals.class));
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            var pr = pullRequests.findById(prId).orElseThrow();
            return service.syncDiscussionsForMergeRequest(
                    workspaceId, Objects.requireNonNull(pr.getRepository()), 1, pr);
        }));
    }

    /** The sync over one diff discussion, which GitLab lists with {@code notes}. */
    private GitLabDiscussionSyncService discussionService(
            List<Map<String, Object>> notes,
            GitLabIssueCommentProcessor people,
            GitLabUserService userService,
            ApplicationEventPublisher publisher,
            Removals removals) {
        var clients = mock(GitLabGraphQlClientProvider.class);
        var client = mock(HttpGraphQlClient.class);
        var request = mock(RequestSpec.class);
        var response = mock(ClientGraphQlResponse.class);
        var nodes = mock(ClientResponseField.class);
        var page = mock(ClientResponseField.class);
        var responses = mock(GitLabGraphQlResponseHandler.class);
        var properties = new GitLabSyncProperties(Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ZERO);
        Map<String, Object> discussion = Map.of(
                "id",
                "gid://gitlab/Discussion/abcdef1234567890",
                "resolved",
                false,
                "notes",
                Map.of("nodes", notes, "pageInfo", Map.of("hasNextPage", false)));
        when(clients.forScope(eq(workspaceId), any())).thenReturn(client);
        when(clients.forConnection(eq(workspaceId), any(), any())).thenReturn(client);
        when(client.documentName("GetMergeRequestDiscussions")).thenReturn(request);
        when(request.variable(anyString(), any())).thenReturn(request);
        when(request.execute()).thenReturn(Mono.just(response));
        when(response.isValid()).thenReturn(true);
        when(responses.isWholePage(response, "project.mergeRequest.discussions"))
                .thenReturn(true);
        var parentId = mock(ClientResponseField.class);
        when(response.field("project.mergeRequest.id")).thenReturn(parentId);
        when(response.field("project.mergeRequest.diffHeadSha")).thenReturn(mock(ClientResponseField.class));
        when(parentId.getValue()).thenReturn("gid://gitlab/MergeRequest/1");
        when(response.field("project.mergeRequest.discussions.nodes")).thenReturn(nodes);
        when(nodes.toEntityList(Map.class)).thenReturn(List.of(discussion));
        when(response.field("project.mergeRequest.discussions.pageInfo")).thenReturn(page);
        when(page.toEntity(GitLabPageInfo.class)).thenReturn(new GitLabPageInfo(false, null));
        var clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
        return new GitLabDiscussionSyncService(
                clients,
                responses,
                new GitLabPullRequestReviewThreadProcessor(reviewThreads, pullRequests, publisher, clock),
                new GitLabPullRequestReviewCommentProcessor(
                        reviewComments, pullRequests, reviews, publisher, userService, entityManager, clock),
                people,
                new GitLabReviewReconciler(reviews, pullRequests, publisher, removals),
                properties,
                projectAdmission,
                pullRequests);
    }
}
