package de.tum.cit.aet.hephaestus.work.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunWriteCheck;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

class ActivityLedgerReconcilerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private ActivityLedgerRepository ledgerRepository;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityProviderLookup identityProviders;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ActivityScmFacts users;

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private SyncRunWriteCheck writeCheck;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private SqlStatementCounter reads;

    private ActivityLedgerReconciler reconciler;
    private long workspaceId;
    private long providerId;
    private long repositoryId;
    private long authorId;
    private long monitorId;
    private final Instant at = Instant.parse("2025-01-03T10:11:12.123456Z");

    @BeforeEach
    void setUp() {
        fixture(IdentityProviderType.GITHUB);
    }

    private void fixture(IdentityProviderType type) {
        String unique = UUID.randomUUID().toString();
        var workspace = new Workspace();
        workspace.setWorkspaceSlug("repair-" + unique);
        workspace.setDisplayName("Repair test");
        workspace.setAccountLogin("repair");
        workspace.setAccountType(AccountType.ORG);
        workspaceId = workspaces.saveAndFlush(workspace).getId();
        providerId = Objects.requireNonNull(providers
                .saveAndFlush(new IdentityProvider(type, "https://" + unique + ".example.com"))
                .getId());
        repositoryId = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,html_url,pushed_at,visibility)
            VALUES (1,?,'repo',?,false,false,false,'https://example.com/repo',now(),'PUBLIC') RETURNING id
            """, Long.class, providerId, "repair/" + unique));
        monitorId = Objects.requireNonNull(jdbc.queryForObject(
                """
                WITH connected AS (
                    INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,server_url,origin,github_installation_id,gitlab_group_id,config)
                    SELECT ?,type,?::text,'ACTIVE',server_url,server_url,CASE WHEN type='GITHUB' THEN 9000000000000 + id END,
                           CASE WHEN type='GITLAB' THEN 1 END,
                           CASE WHEN type='GITHUB' THEN '{"mode":"GITHUB_APP"}'::jsonb ELSE '{"mode":"GITLAB"}'::jsonb END
                    FROM identity_provider_view WHERE id=? RETURNING workspace_id,id
                )
                INSERT INTO repository_to_monitor(workspace_id,connection_id,provider_id,name_with_owner,native_id,generated_paths)
                SELECT workspace_id,id,?,?,1,'[]' FROM connected RETURNING id
                """, Long.class, workspaceId, workspaceId, providerId, providerId, "repair/" + unique));
        authorId = author(2, "author");
        reconciler = new ActivityLedgerReconciler(
                ledgerRepository,
                new ActivityPersonWriteAdmission(users, removals),
                transactions,
                identityProviders,
                workspaceLocks,
                writeCheck);
    }

    private long author(long nativeId, String login) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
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

    private long review(long pr, String state) {
        return review(pr, state, pr);
    }

    private long review(long pr, String state, long nativeId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("""
                    INSERT INTO pull_request_review(native_id,provider_id,pull_request_id,
                        author_id,submitted_at,state,is_dismissed,body)
                    VALUES (?,?,?, ?,?,?,false,'') RETURNING id
                    """, Long.class, nativeId, providerId, pr, authorId, Timestamp.from(at), state));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRestoreExactKeysOnceForBothProviders(IdentityProviderType type) {
        if (type == IdentityProviderType.GITLAB) fixture(type);
        long pr = issue("PULL_REQUEST", 1, authorId);
        long issue = issue("ISSUE", 2, authorId);
        long review = review(pr, "CHANGES_REQUESTED");
        jdbc.update(
                "UPDATE issue SET is_merged=true,merged_at=?,state='MERGED' WHERE id=?",
                Timestamp.from(at.plusSeconds(5)),
                pr);
        assertThat(reconciler.reconcileRepository(workspaceId + 10000, repositoryId))
                .isZero();
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isEqualTo(4);
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isZero();
        assertThat(jdbc.queryForList("""
            SELECT e.event_key FROM activity_event e JOIN repository_to_monitor m
              ON m.workspace_id=e.workspace_id AND m.connection_id=e.connection_id
            WHERE e.workspace_id=? AND m.id=?
            """, String.class, workspaceId, monitorId))
                .containsExactlyInAnyOrder(
                        ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_OPENED, pr, at),
                        ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_MERGED, pr, at.plusSeconds(5)),
                        ActivityEvent.buildKey(ActivityEventType.ISSUE_CREATED, issue, at),
                        ActivityEvent.buildKey(ActivityEventType.REVIEW_CHANGES_REQUESTED, review, at));
    }

    private long secondGitLabImport() {
        return Objects.requireNonNull(jdbc.queryForObject("""
            WITH connected AS (
                INSERT INTO connection(workspace_id,kind,credentials_associated_data,state,server_url,origin,gitlab_group_id,config)
                SELECT workspace_id,kind,?::text,state,server_url,origin,2,config
                FROM connection WHERE workspace_id=? AND kind='GITLAB' RETURNING workspace_id,id
            )
            INSERT INTO repository_to_monitor(workspace_id,connection_id,provider_id,name_with_owner,native_id,generated_paths)
            SELECT c.workspace_id,c.id,m.provider_id,m.name_with_owner,m.native_id,'[]'
            FROM connected c JOIN repository_to_monitor m ON m.workspace_id=c.workspace_id
            WHERE m.id=? RETURNING connection_id
            """, Long.class, UUID.randomUUID(), workspaceId, monitorId));
    }

    private List<Long> connectionsFor(ActivityEventType type) {
        return jdbc.query("""
            SELECT connection_id FROM activity_event WHERE workspace_id=? AND repository_id=? AND event_type=?
            """, (row, index) -> row.getLong(1), workspaceId, repositoryId, type.name());
    }

    @Test
    void shouldRepairOnlyTheImportOfTheJobWhenTwoGroupsFollowTheSameProject() {
        fixture(IdentityProviderType.GITLAB);
        long first =
                ledgerRepository.owner(workspaceId, repositoryId).orElseThrow().connectionId();
        long second = secondGitLabImport();
        long pr = issue("PULL_REQUEST", 7, authorId);
        event(workspaceId, ActivityEventType.ISSUE_CREATED, "issue", pr);

        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isZero();
        assertThat(WorkReadTarget.withConnection(
                        workspaceId, second, () -> reconciler.reconcileRepository(workspaceId, repositoryId)))
                .isOne();
        assertThat(connectionsFor(ActivityEventType.PULL_REQUEST_OPENED)).containsExactly(second);
        assertThat(connectionsFor(ActivityEventType.ISSUE_CREATED)).containsExactly(first);

        assertThat(WorkReadTarget.withConnection(
                        workspaceId, first, () -> reconciler.reconcileRepository(workspaceId, repositoryId)))
                .isOne();
        assertThat(connectionsFor(ActivityEventType.PULL_REQUEST_OPENED)).containsExactlyInAnyOrder(first, second);
        assertThat(connectionsFor(ActivityEventType.ISSUE_CREATED)).isEmpty();
    }

    @Test
    void shouldNotFollowTheOtherGroupWhenOnlyItsNativeProjectMatches() {
        fixture(IdentityProviderType.GITLAB);
        long first =
                ledgerRepository.owner(workspaceId, repositoryId).orElseThrow().connectionId();
        secondGitLabImport();
        issue("PULL_REQUEST", 7, authorId);
        jdbc.update(
                "UPDATE repository_to_monitor SET native_id=2 WHERE workspace_id=? AND id=?", workspaceId, monitorId);

        assertThat(WorkReadTarget.withConnection(
                        workspaceId, first, () -> reconciler.reconcileRepository(workspaceId, repositoryId)))
                .isZero();
        assertThat(keys(workspaceId)).isEmpty();
    }

    @Test
    void shouldKeepTheDeliveryImportUntilCommitAndRemoveOnlyItsReplyReview() {
        fixture(IdentityProviderType.GITLAB);
        long first =
                ledgerRepository.owner(workspaceId, repositoryId).orElseThrow().connectionId();
        long second = secondGitLabImport();
        long pr = issue("PULL_REQUEST", 7, authorId);
        long rootReview = review(pr, "COMMENTED", 20);
        long replyReview = review(pr, "COMMENTED", 21);
        long thread = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id)
            VALUES (1,?,?) RETURNING id
            """, Long.class, providerId, pr));
        long root = reviewComment(pr, rootReview, thread, 30, null);
        long reply = reviewComment(pr, replyReview, thread, 31, root);
        event(workspaceId, ActivityEventType.REVIEW_COMMENTED, "review", replyReview);
        var comment = new ScmEventPayload.ReviewCommentData(
                reply, "Reply", "file.java", 1, null, replyReview, authorId, at, at, pr, repositoryId);
        var delivery = new ScmDomainEvent.ReviewCommentCreated(
                comment, pr, EventContext.forSync(workspaceId, null, IdentityProviderType.GITLAB, at));
        var tx = new TransactionTemplate(transactions);
        tx.executeWithoutResult(status -> publisher.publishEvent(delivery));
        assertThat(connectionsFor(ActivityEventType.REVIEW_COMMENT_CREATED)).isEmpty();
        for (long connection : List.of(second, first)) {
            tx.executeWithoutResult(status -> WorkReadTarget.withConnection(workspaceId, connection, () -> {
                publisher.publishEvent(delivery);
                return true;
            }));
            if (connection == second) {
                assertThat(connectionsFor(ActivityEventType.REVIEW_COMMENT_CREATED))
                        .containsExactly(second);
                assertThat(connectionsFor(ActivityEventType.REVIEW_COMMENTED)).containsExactly(first);
            }
        }
        assertThat(connectionsFor(ActivityEventType.REVIEW_COMMENT_CREATED)).containsExactlyInAnyOrder(first, second);
        assertThat(connectionsFor(ActivityEventType.REVIEW_COMMENTED)).isEmpty();
    }

    @Test
    void shouldRefuseAReplacedMonitorForPendingEventsAndRepairDeletes() throws Exception {
        fixture(IdentityProviderType.GITLAB);
        long first =
                ledgerRepository.owner(workspaceId, repositoryId).orElseThrow().connectionId();
        secondGitLabImport();
        long pr = issue("PULL_REQUEST", 7, authorId);
        String original = event(workspaceId, ActivityEventType.ISSUE_CREATED, "issue", pr);
        var tx = new TransactionTemplate(transactions);
        var change = HeldTransaction.holdIn(
                tx, jdbc, () -> assertThat(workspaceLocks.lock(workspaceId)).isPresent(), () -> {
                    WorkReadTarget.withConnection(workspaceId, first, () -> {
                        publisher.publishEvent(new ScmDomainEvent.CommentCreated(
                                new ScmEventPayload.CommentData(10L, "Note", null, authorId, at, at, pr, repositoryId),
                                pr,
                                EventContext.forSync(workspaceId, null, IdentityProviderType.GITLAB, at)));
                        return true;
                    });
                    jdbc.update("""
                        WITH stopped AS (DELETE FROM repository_to_monitor WHERE workspace_id=? AND id=? RETURNING *)
                        INSERT INTO repository_to_monitor(workspace_id,connection_id,provider_id,name_with_owner,native_id,generated_paths)
                        SELECT workspace_id,connection_id,provider_id,name_with_owner,native_id,generated_paths FROM stopped
                        """, workspaceId, monitorId);
                });
        var repair = CompletableFuture.supplyAsync(() -> WorkReadTarget.withConnection(
                workspaceId, first, () -> reconciler.reconcileRepository(workspaceId, repositoryId)));
        change.commitAfter(repair);
        assertThat(repair.get(20, TimeUnit.SECONDS)).isZero();
        assertThat(keys(workspaceId)).containsExactly(original);
    }

    private long reviewComment(long pr, @Nullable Long review, long thread, long nativeId, @Nullable Long parent) {
        return Objects.requireNonNull(jdbc.queryForObject(
                """
                INSERT INTO pull_request_review_comment(native_id,provider_id,pull_request_id,review_id,
                    thread_id,author_id,created_at,in_reply_to_id,line,original_line,path,body,html_url)
                VALUES (?,?,?,?,?,?,?, ?,1,1,'file.java','Comment','https://example.com/comment') RETURNING id
                """, Long.class, nativeId, providerId, pr, review, thread, authorId, Timestamp.from(at), parent));
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRestoreAnInlineCommentWithoutAReviewOnlyWhereItStandsAlone(IdentityProviderType type) {
        if (type == IdentityProviderType.GITLAB) fixture(type);
        long pr = issue("PULL_REQUEST", 1, author(4, "pr-author"));
        long thread = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id)
            VALUES (1,?,?) RETURNING id
            """, Long.class, providerId, pr));
        reviewComment(pr, null, thread, 30, null);

        reconciler.reconcileRepository(workspaceId, repositoryId);

        assertThat(connectionsFor(ActivityEventType.REVIEW_COMMENT_CREATED))
                .hasSize(type == IdentityProviderType.GITLAB ? 1 : 0);
    }

    private static Stream<Arguments> replyReviewCases() {
        return Stream.of(
                Arguments.of(IdentityProviderType.GITHUB, "", false),
                Arguments.of(IdentityProviderType.GITHUB, " \n\t", false),
                Arguments.of(IdentityProviderType.GITHUB, "A review summary", true),
                Arguments.of(IdentityProviderType.GITLAB, "", false),
                Arguments.of(IdentityProviderType.GITLAB, " \n\t", false),
                Arguments.of(IdentityProviderType.GITLAB, "A review summary", true));
    }

    @ParameterizedTest
    @MethodSource("replyReviewCases")
    void shouldKeepRepliesAsCommentsAndPreserveRealReviews(IdentityProviderType type, String body, boolean keepReview) {
        if (type == IdentityProviderType.GITLAB) fixture(type);
        long pr = issue("PULL_REQUEST", 1, author(4, "pr-author"));
        long replyAuthor = author(3, "reply-author");
        long rootReview = review(pr, "COMMENTED", 20);
        long replyReview = review(pr, "COMMENTED", 21);
        jdbc.update("UPDATE pull_request_review SET author_id=?,body=? WHERE id=?", replyAuthor, body, replyReview);
        long thread = Objects.requireNonNull(jdbc.queryForObject("""
            INSERT INTO pull_request_review_thread(native_id,provider_id,pull_request_id)
            VALUES (1,?,?) RETURNING id
            """, Long.class, providerId, pr));
        long root = reviewComment(pr, rootReview, thread, 30, null);
        long reply = reviewComment(pr, replyReview, thread, 31, root);
        jdbc.update("UPDATE pull_request_review_comment SET author_id=? WHERE id=?", replyAuthor, reply);
        jdbc.update(
                """
                INSERT INTO activity_event(id,event_key,event_type,occurred_at,actor_id,workspace_id,
                    repository_id,target_type,target_id,ingested_at,connection_id)
                VALUES (?,?,'REVIEW_COMMENTED',?,?,?,?,'review',?,now(),
                    (SELECT connection_id FROM repository_to_monitor WHERE workspace_id=? AND id=?))
                """,
                UUID.randomUUID(),
                ActivityEvent.buildKey(ActivityEventType.REVIEW_COMMENTED, replyReview, at),
                Timestamp.from(at),
                replyAuthor,
                workspaceId,
                repositoryId,
                replyReview,
                workspaceId,
                monitorId);
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isEqualTo(4);
        assertThat(jdbc.queryForList(
                        "SELECT target_id FROM activity_event WHERE workspace_id=? AND target_type='review'",
                        Long.class,
                        workspaceId))
                .containsExactlyInAnyOrderElementsOf(
                        keepReview ? List.of(rootReview, replyReview) : List.of(rootReview));
        assertThat(jdbc.queryForList(
                        "SELECT target_id FROM activity_event WHERE workspace_id=? AND target_type='review_comment'",
                        Long.class,
                        workspaceId))
                .containsExactlyInAnyOrder(root, reply);
        long comment = Objects.requireNonNull(
                jdbc.queryForObject("""
                    INSERT INTO issue_comment(native_id,provider_id,issue_id,author_id,created_at,body,html_url)
                    VALUES (1,?,?,?,?,'Discussion','https://example.com/comment') RETURNING id
                    """, Long.class, providerId, pr, authorId, Timestamp.from(at)));
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isEqualTo(1);
        assertThat(jdbc.queryForList(
                        "SELECT event_key FROM activity_event WHERE workspace_id=? AND target_type='issue_comment'",
                        String.class,
                        workspaceId))
                .containsExactly(ActivityEvent.buildKey(ActivityEventType.COMMENT_CREATED, comment, at));
    }

    @Test
    void shouldNotRestoreAnErasedPersonWhenRepairWaitsForErasure() throws Exception {
        issue("PULL_REQUEST", 1, authorId);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var writerPid = new AtomicInteger();
        var observed = mock(Removals.class);
        when(observed.holdForWrite(any())).thenAnswer(invocation -> {
            writerPid.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
            return removals.holdForWrite(invocation.getArgument(0));
        });
        reconciler = new ActivityLedgerReconciler(
                ledgerRepository,
                new ActivityPersonWriteAdmission(users, observed),
                transactions,
                identityProviders,
                workspaceLocks,
                writeCheck);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var eraser = executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                removals.holdForErasure(List.of(new PersonIdentity(providerId, "2", null)));
                locked.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Erasure timed out");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                databaseTestUtils.erase(providerId, "2", "");
            }));
            try {
                assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                var repair = executor.submit(() -> reconciler.reconcileRepository(workspaceId, repositoryId));
                await().atMost(Duration.ofSeconds(10))
                        .until(() -> writerPid.get() != 0
                                && Boolean.TRUE.equals(jdbc.queryForObject(
                                        "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE pid=? AND"
                                                + " wait_event='advisory')",
                                        Boolean.class,
                                        writerPid.get())));
                release.countDown();
                eraser.get(10, TimeUnit.SECONDS);
                assertThat(repair.get(10, TimeUnit.SECONDS)).isZero();
            } finally {
                release.countDown();
            }
        }
        assertThat(jdbc.queryForList("SELECT id FROM activity_event WHERE workspace_id=?", UUID.class, workspaceId))
                .isEmpty();
    }

    @Test
    void shouldRestoreNothingWhenTheWorkspaceLeavesTheRepositoryWhileTheRepairWaits() throws Exception {
        issue("PULL_REQUEST", 1, authorId);
        var erasure = HeldTransaction.holdIn(
                new TransactionTemplate(transactions),
                jdbc,
                () -> assertThat(workspaceLocks.lock(workspaceId)).isPresent(),
                () -> jdbc.update("DELETE FROM repository_to_monitor WHERE id = ?", monitorId));

        var repair = CompletableFuture.supplyAsync(() -> reconciler.reconcileRepository(workspaceId, repositoryId));
        erasure.commitAfter(repair);

        assertThat(repair.get(20, TimeUnit.SECONDS)).isZero();
        assertThat(jdbc.queryForList("SELECT id FROM activity_event WHERE workspace_id=?", UUID.class, workspaceId))
                .isEmpty();
    }

    @Test
    void shouldNotRestoreSuppressedErasedOrSoftDeletedWork() {
        issue("PULL_REQUEST", 1, authorId);
        issue("ISSUE", 2, null);
        long otherAuthor = author(3, "other");
        long deleted = issue("ISSUE", 3, otherAuthor);
        jdbc.update("UPDATE issue SET deleted_at=now() WHERE id=?", deleted);
        databaseTestUtils.erase(providerId, "2", "");
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isZero();
        assertThat(jdbc.queryForList("SELECT id FROM activity_event WHERE workspace_id=?", UUID.class, workspaceId))
                .isEmpty();
    }

    /** The write admission leaves an erased author out before. The statement refuses them also without it. */
    @Test
    void shouldInsertNothingForAnErasedAuthorThatTheAdmissionLetThrough() {
        issue("ISSUE", 1, authorId);
        long otherAuthor = author(3, "other");
        long last = issue("ISSUE", 2, otherAuthor);
        databaseTestUtils.erase(providerId, "2", "");
        var chunk = new ActivityLedgerRepository.Chunk("GITHUB", "ISSUE", 0, last);
        Integer inserted = new TransactionTemplate(transactions)
                .execute(status -> ledgerRepository.insertChunk(
                        workspaceId,
                        repositoryId,
                        chunk,
                        List.of(authorId, otherAuthor),
                        ledgerRepository.owner(workspaceId, repositoryId).orElseThrow()));
        assertThat(inserted).isOne();
        assertThat(jdbc.queryForList(
                        "SELECT actor_id FROM activity_event WHERE workspace_id=?", Long.class, workspaceId))
                .containsExactly(otherAuthor);
    }

    private String event(long workspace, ActivityEventType type, String targetType, long target) {
        String key = ActivityEvent.buildKey(type, target, at);
        jdbc.update(
                """
                INSERT INTO activity_event(id,event_key,event_type,occurred_at,actor_id,workspace_id,
                    repository_id,target_type,target_id,ingested_at,connection_id)
                VALUES (?,?,?,?,?,?,?,?,?,now(),(SELECT connection_id FROM repository_to_monitor WHERE workspace_id=? AND id=?))
                """,
                UUID.randomUUID(),
                key,
                type.name(),
                Timestamp.from(at),
                authorId,
                workspace,
                repositoryId,
                targetType,
                target,
                workspace,
                monitorId);
        return key;
    }

    private List<String> keys(long workspace) {
        return jdbc
                .queryForList("SELECT event_key FROM activity_event WHERE workspace_id=?", String.class, workspace)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private long otherWorkspace() {
        var other = new Workspace();
        other.setWorkspaceSlug("other-" + UUID.randomUUID());
        other.setDisplayName("Other");
        other.setAccountLogin("other");
        other.setAccountType(AccountType.ORG);
        return workspaces.saveAndFlush(other).getId();
    }

    /** GitHub shares one number space, so an issue row beside a stored pull request is not an issue. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRetireIssueFactsOfAnIssueRowAPullRequestContradicts(IdentityProviderType type) {
        if (type == IdentityProviderType.GITLAB) fixture(type);
        long pr = issue("PULL_REQUEST", 7, authorId);
        jdbc.update("UPDATE issue SET state='CLOSED',closed_at=? WHERE id=?", Timestamp.from(at.plusSeconds(5)), pr);
        long sibling = issue("ISSUE", 7007, authorId);
        jdbc.update("UPDATE issue SET number=7,state='CLOSED',closed_at=? WHERE id=?", Timestamp.from(at), sibling);
        long retiredPr = issue("PULL_REQUEST", 9, authorId);
        long retired = issue("ISSUE", 9009, authorId);
        jdbc.update("UPDATE issue SET number=9,deleted_at=now() WHERE id=?", retired);
        long comment = Objects.requireNonNull(
                jdbc.queryForObject("""
                    INSERT INTO issue_comment(native_id,provider_id,issue_id,author_id,created_at,body,html_url)
                    VALUES (1,?,?,?,?,'Discussion','https://example.com/comment') RETURNING id
                    """, Long.class, providerId, retired, authorId, Timestamp.from(at)));
        String retiredComment = event(workspaceId, ActivityEventType.COMMENT_CREATED, "issue_comment", comment);
        var issueFacts = List.of(
                event(workspaceId, ActivityEventType.ISSUE_CREATED, "issue", sibling),
                event(workspaceId, ActivityEventType.ISSUE_CLOSED, "issue", sibling),
                event(workspaceId, ActivityEventType.ISSUE_CREATED, "issue", retired));
        long other = otherWorkspace();
        String elsewhere = event(other, ActivityEventType.ISSUE_CREATED, "issue", sibling);

        reconciler.reconcileRepository(workspaceId, repositoryId);
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isZero();

        var expected = new ArrayList<>(List.of(
                retiredComment,
                ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_OPENED, pr, at),
                ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_CLOSED, pr, at.plusSeconds(5)),
                ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_OPENED, retiredPr, at)));
        // GitLab numbers issues and merge requests separately: its issue facts stand.
        if (type == IdentityProviderType.GITLAB) expected.addAll(issueFacts);
        assertThat(keys(workspaceId)).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(keys(other)).containsExactly(elsewhere);
        // The source rows are untouched: both issue rows remain with their own native ids.
        assertThat(jdbc.queryForList(
                        "SELECT native_id FROM issue WHERE id IN (?,?,?,?) ORDER BY native_id",
                        Long.class,
                        pr,
                        sibling,
                        retiredPr,
                        retired))
                .containsExactly(7L, 9L, 7007L, 9009L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_comment WHERE id=?", Long.class, comment))
                .isEqualTo(1L);
    }

    @Test
    void shouldReplaceIssueFactsOfAConvertedTargetOnlyWithRecordedPullRequestFacts() {
        long converted = issue("PULL_REQUEST", 1, authorId);
        // Closed with no recorded closing time: no close is invented.
        jdbc.update("UPDATE issue SET state='CLOSED',closed_at=NULL WHERE id=?", converted);
        long suppressedAuthor = author(5, "suppressed");
        long hidden = issue("PULL_REQUEST", 2, suppressedAuthor);
        databaseTestUtils.erase(providerId, "5", "");
        long gone = issue("ISSUE", 3, authorId);
        jdbc.update("UPDATE issue SET deleted_at=now() WHERE id=?", gone);
        event(workspaceId, ActivityEventType.ISSUE_CREATED, "issue", converted);
        event(workspaceId, ActivityEventType.ISSUE_REOPENED, "issue", converted);
        event(workspaceId, ActivityEventType.ISSUE_CREATED, "issue", hidden);
        String deletedIssue = event(workspaceId, ActivityEventType.ISSUE_CREATED, "issue", gone);
        long review = review(converted, "APPROVED");
        String approval = event(workspaceId, ActivityEventType.REVIEW_APPROVED, "review", review);

        reconciler.reconcileRepository(workspaceId, repositoryId);
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isZero();

        assertThat(keys(workspaceId))
                .containsExactlyInAnyOrder(
                        ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_OPENED, converted, at),
                        approval,
                        deletedIssue);
    }

    @Test
    void shouldReplaceTheCloseOfMergedWorkByItsMergeAndKeepEveryOtherClose() {
        long pr = issue("PULL_REQUEST", 1, authorId);
        long declined = issue("PULL_REQUEST", 2, authorId);
        for (long id : new long[] {pr, declined}) {
            jdbc.update(
                    "UPDATE issue SET state='CLOSED',closed_at=? WHERE id=?", Timestamp.from(at.plusSeconds(1)), id);
        }
        reconciler.reconcileRepository(workspaceId, repositoryId);
        // Reopened, and merged later. A partial payload stored the merge without its flag.
        jdbc.update("UPDATE issue SET closed_at=? WHERE id=?", Timestamp.from(at.plusSeconds(5)), pr);
        jdbc.update(
                "INSERT INTO activity_event SELECT (jsonb_populate_record(e, jsonb_build_object("
                        + "'id', gen_random_uuid(), 'event_key', ?::text, 'occurred_at', ?::timestamptz))).*"
                        + " FROM activity_event e WHERE e.workspace_id=? AND e.event_key=?",
                ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_CLOSED, pr, at.plusSeconds(5)),
                Timestamp.from(at.plusSeconds(5)),
                workspaceId,
                ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_CLOSED, pr, at.plusSeconds(1)));
        jdbc.update("UPDATE issue SET merged_at=? WHERE id=?", Timestamp.from(at.plusSeconds(5)), pr);

        reconciler.reconcileRepository(workspaceId, repositoryId);
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isZero();

        assertThat(keys(workspaceId))
                .containsExactlyInAnyOrder(
                        ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_OPENED, pr, at),
                        ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_CLOSED, pr, at.plusSeconds(1)),
                        ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_MERGED, pr, at.plusSeconds(5)),
                        ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_OPENED, declined, at),
                        ActivityEvent.buildKey(ActivityEventType.PULL_REQUEST_CLOSED, declined, at.plusSeconds(1)));
    }

    @Test
    void shouldRepairAcrossChunkBoundariesWithoutDuplicatingChangedTimestamps() {
        jdbc.update("""
            INSERT INTO issue(issue_type,native_id,provider_id,repository_id,number,
                author_id,created_at,state,comments_count,is_locked,is_merged,title,is_draft,additions,deletions,changed_files,commits)
            SELECT 'PULL_REQUEST',n,?,?,n,?,?,'OPEN',0,false,false,'Work',false,0,0,0,0
            FROM generate_series(1,1001) n
            """, providerId, repositoryId, authorId, Timestamp.from(at));
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isEqualTo(1001);
        jdbc.update("UPDATE issue SET created_at=created_at + interval '1 second' WHERE repository_id=?", repositoryId);
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM activity_event WHERE workspace_id=?", Long.class, workspaceId))
                .isEqualTo(1001);
    }

    @Test
    void shouldRestoreWorkUnderEveryChunkOfPullRequestsAndNoneOfAnotherRepository() {
        int count = ActivityLedgerReconciler.CHUNK_SIZE + 2;
        long first = issue("PULL_REQUEST", 1, authorId);
        for (int number = 2; number < count; number++) issue("PULL_REQUEST", number, authorId);
        long last = issue("PULL_REQUEST", count, authorId);
        long firstReview = review(first, "APPROVED");
        long lastReview = review(last, "COMMENTED");
        long lastComment = Objects.requireNonNull(
                jdbc.queryForObject("""
                INSERT INTO issue_comment(native_id,provider_id,issue_id,author_id,created_at,body,html_url)
                VALUES (1,?,?,?,?,'Discussion','https://example.com/comment') RETURNING id
                """, Long.class, providerId, last, authorId, Timestamp.from(at)));
        long otherRepository = Objects.requireNonNull(
                jdbc.queryForObject("""
            INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,html_url,pushed_at,visibility)
            VALUES (2,?,'other',?,false,false,false,'https://example.com/other',now(),'PUBLIC') RETURNING id
            """, Long.class, providerId, "repair/other-" + UUID.randomUUID()));
        long elsewhere = Objects.requireNonNull(jdbc.queryForObject(
                "UPDATE issue SET repository_id=? WHERE repository_id=? AND number=? RETURNING id",
                Long.class,
                otherRepository,
                repositoryId,
                count / 2));
        review(elsewhere, "APPROVED");

        reconciler.reconcileRepository(workspaceId, repositoryId);

        assertThat(jdbc.queryForList("""
                        SELECT target_type || ':' || target_id FROM activity_event
                        WHERE workspace_id=? AND target_type IN ('review','issue_comment')
                        """, String.class, workspaceId))
                .containsExactlyInAnyOrder(
                        "review:" + firstReview, "review:" + lastReview, "issue_comment:" + lastComment);
    }

    @Test
    void shouldCountDismissedWorkOnceWithoutInventingItsFormerVerdict() {
        long pr = issue("PULL_REQUEST", 1, authorId);
        long review = review(pr, "DISMISSED");
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isEqualTo(2);
        assertThat(jdbc.queryForList(
                        "SELECT event_type FROM activity_event WHERE workspace_id=? AND target_type='review'",
                        String.class,
                        workspaceId))
                .containsExactly("REVIEW_COMMENTED");
        jdbc.update(
                "UPDATE activity_event SET event_type='REVIEW_APPROVED',event_key=? WHERE workspace_id=? AND"
                        + " target_id=? AND target_type='review'",
                ActivityEvent.buildKey(ActivityEventType.REVIEW_APPROVED, review, at),
                workspaceId,
                review);
        assertThat(reconciler.reconcileRepository(workspaceId, repositoryId)).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM activity_event WHERE workspace_id=? AND target_type='review'",
                        Integer.class,
                        workspaceId))
                .isEqualTo(1);
    }

    @Test
    void shouldComputeTheSourceRowsOnceInEveryStatement() {
        issue("PULL_REQUEST", 1, authorId);
        issue("ISSUE", 2, authorId);

        var statements = reads.measure(() -> reconciler.reconcileRepository(workspaceId, repositoryId)).sql().stream()
                .filter(sql -> sql.contains("candidate"))
                .distinct()
                .toList();

        assertThat(statements)
                .anyMatch(sql -> sql.contains("e.target_type='review'"))
                .anyMatch(sql -> sql.contains("e.target_type='issue'"))
                .anyMatch(sql -> sql.contains("SELECT DISTINCT actor_id"))
                .anyMatch(sql -> sql.contains("INSERT INTO activity_event"))
                .allSatisfy(sql -> assertThat(plans.storedQueries(List.of(sql))).containsExactly("candidate"));
    }

    /**
     * Plans the search for one issue. In the whole statement, PostgreSQL chooses between this search and one read of all
     * pull requests, and that choice depends on what other tests left in the table.
     */
    @Test
    void shouldFindThePullRequestThatContradictsAnIssueByItsNumber() {
        jdbc.update("""
            INSERT INTO issue(issue_type,native_id,provider_id,repository_id,number,
                created_at,state,comments_count,is_locked,is_merged,title,is_draft,additions,deletions,changed_files,commits)
            SELECT 'PULL_REQUEST',n,?,?,n,now(),'OPEN',0,false,false,'Work',false,0,0,0,0
            FROM generate_series(1,2000) n
            """, providerId, repositoryId);
        // PostgreSQL only warns, and changes nothing, when a role that does not own the table runs this.
        PostgreSQLTestContainer.ownerJdbc().execute("ANALYZE issue");
        String sibling = ActivityLedgerRepository.PULL_REQUEST_SIBLING.replace(":#{#chunk.providerType()}", "'GITHUB'");

        var scans = plans.indexScans(List.of("SELECT " + sibling + " FROM (VALUES (" + providerId + "," + repositoryId
                + ",2)) i(provider_id,repository_id,number)"));

        assertThat(scans).singleElement().satisfies(scan -> {
            assertThat(scan.index()).isEqualTo("uq_issue_current_number");
            assertThat(scan.condition()).contains("repository_id", "number");
        });
    }

    @Test
    void shouldNotRestartTheSameCoverageGapAfterAnotherCompletedScan() {
        jdbc.update(
                "UPDATE repository_to_monitor SET"
                        + " pull_request_backfill_high_water_mark=950,pull_request_backfill_checkpoint=0 WHERE id=?",
                monitorId);
        var tx = new TransactionTemplate(transactions);
        assertThat(tx.<Integer>execute(
                        status -> monitors.restartCompletedBackfill(workspaceId, monitorId, 100, 0, false)))
                .isEqualTo(1);
        jdbc.update(
                "UPDATE repository_to_monitor SET"
                        + " pull_request_backfill_high_water_mark=950,pull_request_backfill_checkpoint=0 WHERE id=?",
                monitorId);
        assertThat(tx.<Integer>execute(
                        status -> monitors.restartCompletedBackfill(workspaceId, monitorId, 100, 0, false)))
                .isZero();
        assertThat(tx.<Integer>execute(
                        status -> monitors.restartCompletedBackfill(workspaceId, monitorId, 101, 0, false)))
                .isZero();
        assertThat(tx.<Integer>execute(
                        status -> monitors.restartCompletedBackfill(workspaceId, monitorId, 120, 0, false)))
                .isZero();
        assertThat(tx.<Integer>execute(
                        status -> monitors.restartCompletedBackfill(workspaceId, monitorId, 200, 100, false)))
                .isEqualTo(1);
    }

    @Test
    void shouldKeepHistoryResetWhenAnEarlierRecentSyncSnapshotIsSaved() {
        jdbc.update(
                "UPDATE repository_to_monitor SET"
                        + " pull_request_backfill_high_water_mark=950,pull_request_backfill_checkpoint=0 WHERE id=?",
                monitorId);
        var reset = new TransactionTemplate(transactions);
        reset.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            var earlier = monitors.findById(monitorId).orElseThrow();
            assertThat(reset.<Integer>execute(
                            inner -> monitors.restartCompletedBackfill(workspaceId, monitorId, 950, 0, false)))
                    .isEqualTo(1);
            earlier.setLabelsSyncedAt(at);
            monitors.saveAndFlush(earlier);
        });
        assertThat(jdbc.queryForObject(
                        "SELECT pull_request_backfill_high_water_mark FROM repository_to_monitor WHERE id=?",
                        Integer.class,
                        monitorId))
                .isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT labels_synced_at FROM repository_to_monitor WHERE id=?", Timestamp.class, monitorId))
                .isEqualTo(Timestamp.from(at));
    }

    @Test
    void shouldRestartOnlyTheCompletedMonitorInThisWorkspace() {
        jdbc.update("""
            UPDATE repository_to_monitor SET issue_backfill_high_water_mark=900,issue_backfill_checkpoint=0,
                pull_request_backfill_high_water_mark=950,pull_request_backfill_checkpoint=0,
                pull_request_sync_cursor='stale',pull_requests_synced_at=? WHERE id=?
            """, Timestamp.from(at), monitorId);
        var tx = new TransactionTemplate(transactions);
        assertThat(tx.<Integer>execute(
                        status -> monitors.restartCompletedBackfill(workspaceId + 10000, monitorId, 950, 0, false)))
                .isZero();
        assertThat(tx.<Integer>execute(
                        status -> monitors.restartCompletedBackfill(workspaceId, monitorId, 950, 0, false)))
                .isEqualTo(1);
        assertThat(tx.<Integer>execute(
                        status -> monitors.restartCompletedBackfill(workspaceId, monitorId, 950, 0, false)))
                .isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT pull_request_backfill_high_water_mark FROM repository_to_monitor WHERE id=?",
                        Integer.class,
                        monitorId))
                .isNull();
        assertThat(jdbc.queryForObject(
                        "SELECT pull_requests_synced_at FROM repository_to_monitor WHERE id=?",
                        Timestamp.class,
                        monitorId))
                .isEqualTo(Timestamp.from(at));
    }
}
