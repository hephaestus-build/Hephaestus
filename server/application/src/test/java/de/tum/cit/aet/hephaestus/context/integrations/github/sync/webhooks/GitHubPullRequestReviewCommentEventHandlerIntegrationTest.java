package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewCommentConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewCommentState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubReviewThreadDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubPullRequestReviewCommentEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SharedEventRecorder publications;

    @Autowired
    private GitHubPullRequestReviewCommentEventHandler handler;

    @Autowired
    private GitHubPullRequestReviewCommentSyncService sync;

    @Autowired
    private PullRequestReviewCommentRepository commentRepository;

    @Autowired
    private PullRequestReviewThreadRepository threadRepository;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PullRequestReviewRepository reviews;

    private IdentityProvider gitProvider;
    private Repository testRepository;
    private PullRequest testPullRequest = new PullRequest();

    private long workspaceId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        setupTestData();
    }

    private void setupTestData() {
        // Create GitHub provider
        gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        // Create organization
        Organization org = new Organization();
        org.setNativeId(215361191L);
        org.setLogin("HephaestusTest");
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org.setServerId(Objects.requireNonNull(gitProvider.getId()));
        org = organizationRepository.save(org);

        // Create repository
        testRepository = new Repository();
        testRepository.setNativeId(998279771L);
        testRepository.setName("TestRepository");
        testRepository.setNameWithOwner("HephaestusTest/TestRepository");
        testRepository.setHtmlUrl("https://github.com/HephaestusTest/TestRepository");
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository.setServerId(Objects.requireNonNull(gitProvider.getId()));
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceId = workspaceRepository.save(workspace).getId();
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
    }

    private void createTestPullRequest(Long prId, int number) {
        testPullRequest = new PullRequest();
        testPullRequest.setNativeId(prId);
        testPullRequest.setNumber(number);
        testPullRequest.setTitle("Test Pull Request");
        testPullRequest.setState(GitHubWork.State.OPEN);
        testPullRequest.setRepository(testRepository);
        testPullRequest.setCreatedAt(Instant.now());
        testPullRequest.setUpdatedAt(Instant.now());
        testPullRequest.setServerId(Objects.requireNonNull(gitProvider.getId()));
        testPullRequest = pullRequestRepository.save(testPullRequest);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("repository.pull_request_review_comment");
    }

    @Test
    void shouldCreateReviewCommentOnCreatedEvent() throws Exception {
        GitHubPullRequestReviewCommentEventDTO event = loadPayload("pull_request_review_comment.created");

        // Create the PR that the comment belongs to
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());

        pullRequestRepository.recordDiscussionRead(testPullRequest.getId(), true);
        // Verify comment doesn't exist initially
        assertThat(commentRepository.findByNativeIdAndServerId(event.comment().id(), gitServerId()))
                .isEmpty();

        handleIn(workspaceId, handler, event);

        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole FROM github.pull_request WHERE id = ?",
                        Boolean.class,
                        testPullRequest.getId()))
                .isFalse();
        assertThat(visibleReplies(required(event.comment().id()))).isZero();
        // Then - verify comment is created with required fields
        assertThat(commentRepository.findByNativeIdAndServerId(event.comment().id(), gitServerId()))
                .isPresent()
                .get()
                .satisfies(comment -> {
                    assertThat(comment.getNativeId()).isEqualTo(event.comment().id());
                    assertThat(comment.getBody()).isEqualTo(event.comment().body());
                    assertThat(comment.getPath()).isEqualTo(event.comment().path());
                    // Verify thread is created (required FK)
                    assertThat(comment.getThread()).isNotNull();
                    assertThat(comment.getThread().getId()).isNotNull();
                    // Verify required fields are populated
                    assertThat(comment.getCommitId()).isNotEmpty();
                    assertThat(comment.getSide()).isEqualTo(PullRequestReviewComment.Side.RIGHT);
                });
    }

    @Test
    void shouldUpdateReviewCommentOnEditedEvent() throws Exception {
        // Given - first create the comment
        GitHubPullRequestReviewCommentEventDTO createEvent = loadPayload("pull_request_review_comment.created");
        createTestPullRequest(
                required(createEvent.pullRequest().getDatabaseId()),
                createEvent.pullRequest().number());
        handleIn(workspaceId, handler, createEvent);

        // Load edited event
        GitHubPullRequestReviewCommentEventDTO editEvent = loadPayload("pull_request_review_comment.edited");

        handleIn(workspaceId, handler, editEvent);

        assertThat(commentRepository.findByNativeIdAndServerId(
                        editEvent.comment().id(), gitServerId()))
                .isPresent()
                .get()
                .satisfies(comment -> {
                    assertThat(comment.getBody()).isEqualTo(editEvent.comment().body());
                });
    }

    @Test
    void shouldKeepTheLaterEditWhenAnOlderEditArrives() throws Exception {
        GitHubPullRequestReviewCommentEventDTO createEvent = loadPayload("pull_request_review_comment.created");
        createTestPullRequest(
                required(createEvent.pullRequest().getDatabaseId()),
                createEvent.pullRequest().number());
        handleIn(workspaceId, handler, createEvent);
        GitHubPullRequestReviewCommentEventDTO editEvent = loadPayload("pull_request_review_comment.edited");
        handleIn(workspaceId, handler, editEvent);

        // The created payload, delivered as an edit, carries the older words and the older updated_at.
        handleIn(workspaceId, handler, loadPayload("pull_request_review_comment.created", "edited"));

        assertThat(commentRepository.findByNativeIdAndServerId(
                        editEvent.comment().id(), gitServerId()))
                .get()
                .satisfies(comment -> assertThat(comment.getBody())
                        .isEqualTo(editEvent.comment().body()));
    }

    @Test
    void shouldDeleteReviewCommentOnDeletedEvent() throws Exception {
        // Given - first create the comment
        var created = loadPayloadObject("pull_request_review_comment.created");
        ((ObjectNode) created.path("comment").path("user")).put("type", "Bot").put("login", "hephaestus[bot]");
        var createEvent = objectMapper.treeToValue(created, GitHubPullRequestReviewCommentEventDTO.class);
        createTestPullRequest(
                required(createEvent.pullRequest().getDatabaseId()),
                createEvent.pullRequest().number());
        handleIn(workspaceId, handler, createEvent);

        // Verify it exists
        assertThat(commentRepository.findByNativeIdAndServerId(
                        createEvent.comment().id(), gitServerId()))
                .isPresent();

        // Load deleted event
        GitHubPullRequestReviewCommentEventDTO deleteEvent = loadPayload("pull_request_review_comment.deleted");

        handleIn(workspaceId, handler, deleteEvent);
        handleIn(workspaceId, handler, deleteEvent);

        assertThat(commentRepository.findByNativeIdAndServerId(
                        deleteEvent.comment().id(), gitServerId()))
                .isEmpty();
        // Each delivery can withdraw receipts even after the first one removed the shared comment.
        var deleted = publications.inRepository(ScmDomainEvent.ReviewCommentDeleted.class, testRepository.getId());
        assertThat(deleted)
                .extracting(
                        ScmDomainEvent.ReviewCommentDeleted::pullRequestId,
                        ScmDomainEvent.ReviewCommentDeleted::providerCommentId)
                .containsExactly(
                        tuple(testPullRequest.getId(), deleteEvent.comment().nodeId()),
                        tuple(testPullRequest.getId(), deleteEvent.comment().nodeId()));

        ObjectNode previous = objectMapper.valueToTree(deleted.getFirst());
        previous.remove("providerCommentId");
        assertThat(objectMapper
                        .treeToValue(previous, ScmDomainEvent.ReviewCommentDeleted.class)
                        .providerCommentId())
                .isNull();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotStoreADeletedReviewCommentAgainWhenItsCreatedEventComesLater(boolean storedBefore) throws Exception {
        GitHubPullRequestReviewCommentEventDTO createEvent = loadPayload("pull_request_review_comment.created");
        createTestPullRequest(
                required(createEvent.pullRequest().getDatabaseId()),
                createEvent.pullRequest().number());
        if (storedBefore) handleIn(workspaceId, handler, createEvent);
        handleIn(workspaceId, handler, loadPayload("pull_request_review_comment.created", "deleted"));
        long threads = storedThreads();

        handleIn(workspaceId, handler, createEvent);

        assertThat(commentRepository.findByNativeIdAndServerId(
                        createEvent.comment().id(), gitServerId()))
                .isEmpty();
        assertThat(storedThreads()).isEqualTo(threads);
        assertThat(publications.inRepository(ScmDomainEvent.ReviewCommentCreated.class, testRepository.getId()))
                .hasSize(storedBefore ? 1 : 0);
    }

    private long storedThreads() {
        return required(jdbc.queryForObject(
                "SELECT count(*) FROM github.review_thread t JOIN github.pull_request i ON i.id = t.pull_request_id"
                        + " WHERE i.repository_id = ?",
                Long.class,
                testRepository.getId()));
    }

    @Test
    void shouldDeleteTheSyncedRootAndKeepItsReplyWhenTheWebhookIsRedelivered() throws Exception {
        var thread = persistThreadWithRootAndReply();
        var deleteEvent = loadPayload("pull_request_review_comment.deleted");

        handleIn(workspaceId, handler, deleteEvent);
        handleIn(workspaceId, handler, deleteEvent);

        assertRootDeletedAndReplyKept(thread);
        assertThat(publications.inRepository(ScmDomainEvent.ReviewCommentDeleted.class, testRepository.getId()))
                .extracting(ScmDomainEvent.ReviewCommentDeleted::commentId)
                .containsExactly(
                        deleteEvent.comment().id(), deleteEvent.comment().id());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepOneThreadWhenTheDeleteWebhookArrivesBeforeOrAfterSync(boolean deleteFirst) throws Exception {
        var stored = persistThreadWithRootAndReply();
        var deletion = loadPayload("pull_request_review_comment.deleted");
        long replyId = deletion.comment().id() + 1;
        if (deleteFirst) handleIn(workspaceId, handler, deletion);

        syncReply(replyId);
        if (!deleteFirst) handleIn(workspaceId, handler, deletion);
        syncReply(replyId);

        assertThat(storedThreads()).isOne();
        assertThat(commentRepository.findById(stored.rootId())).isEmpty();
        transactions.executeWithoutResult(status -> {
            var thread = threadRepository.findById(stored.threadId()).orElseThrow();
            assertThat(thread.getNodeId()).isEqualTo("PRRT_original");
            assertThat(required(thread.getRootComment()).getId()).isEqualTo(stored.replyId());
            assertThat(thread.getComments())
                    .extracting(PullRequestReviewComment::getId)
                    .containsExactly(stored.replyId());
        });
    }

    @Test
    void shouldStoreANewReplyInTheKnownThreadWhenNoStoredCommentRemains() throws Exception {
        var stored = persistThreadWithRootAndReply();
        var deletion = loadPayload("pull_request_review_comment.deleted");
        long nextId = deletion.comment().id() + 2;
        handleIn(workspaceId, handler, deletion);
        transactions.executeWithoutResult(status -> {
            threadRepository.completeNodeId(stored.threadId(), "PRRT_original");
            commentRepository.deleteOnPullRequest(nextId - 1, gitServerId(), testPullRequest.getId());
        });

        syncReply(nextId);

        assertThat(storedThreads()).isOne();
        transactions.executeWithoutResult(status -> {
            var reply = commentRepository
                    .findByNativeIdAndServerId(nextId, gitServerId())
                    .orElseThrow();
            assertThat(required(reply.getThread()).getId()).isEqualTo(stored.threadId());
        });
    }

    @Test
    void shouldPreferTheThreadWithTheReplyWhenAnEmptyCopyHasTheSameNodeId() throws Exception {
        var deletion = loadPayload("pull_request_review_comment.deleted");
        createTestPullRequest(
                required(deletion.pullRequest().getDatabaseId()),
                deletion.pullRequest().number());
        long replyId = deletion.comment().id() + 1;
        var copy = new PullRequestReviewThread();
        copy.setNativeId(replyId);
        copy.setServerId(gitServerId());
        copy.setPullRequest(testPullRequest);
        copy.setNodeId("PRRT_original");
        threadRepository.saveAndFlush(copy);

        var stored = storeRootAndReply();
        assertThat(required(copy.getId())).isLessThan(stored.threadId());
        handleIn(workspaceId, handler, deletion);
        transactions.executeWithoutResult(
                status -> threadRepository.completeNodeId(stored.threadId(), "PRRT_original"));

        syncReply(replyId);

        // A later page can name only a new reply. The node id then has to distinguish the two rows.
        syncReply(replyId + 1);
        transactions.executeWithoutResult(status -> {
            var next = commentRepository
                    .findByNativeIdAndServerId(replyId + 1, gitServerId())
                    .orElseThrow();
            assertThat(required(next.getThread()).getId()).isEqualTo(stored.threadId());
        });
        assertThat(storedThreads()).isEqualTo(2);
        transactions.executeWithoutResult(status -> assertThat(required(threadRepository
                                .findById(stored.threadId())
                                .orElseThrow()
                                .getRootComment())
                        .getId())
                .isEqualTo(stored.replyId()));
    }

    @Test
    void shouldStoreAnInlineCommentOnlyAfterSubmission() {
        createTestPullRequest(12345L, 10);
        long replyId = 987654321L;
        syncReply(replyId, GHPullRequestReviewCommentState.PENDING, 0);
        assertThat(storedReplies(replyId)).isZero();
        syncReply(replyId);
        assertThat(storedReplies(replyId)).isOne();
    }

    @Test
    void shouldLinkAnAlreadyStoredCommentWhenSyncFindsItsSubmittedReview() {
        createTestPullRequest(12345L, 10);
        long replyId = 987654321L;
        syncReply(replyId);
        assertThat(visibleReplies(replyId)).isZero();
        var review = new PullRequestReview();
        review.setNativeId(123456L);
        review.setServerId(gitServerId());
        review.setPullRequest(testPullRequest);
        review.setState(PullRequestReview.State.COMMENTED);
        review.setSubmittedAt(Instant.now());
        review.setHtmlUrl(testRepository.getHtmlUrl() + "/pull/10#review");
        reviews.saveAndFlush(review);
        syncReply(replyId);
        assertThat(visibleReplies(replyId)).isOne();
        assertThat(storedReplies(replyId)).isOne();
    }

    private long visibleReplies(long replyId) {
        return commentRepository.findSubmittedByPullRequestId(testPullRequest.getId(), Limit.unlimited()).stream()
                .filter(comment -> Objects.equals(comment.getNativeId(), replyId))
                .count();
    }

    private long storedReplies(long replyId) {
        return required(jdbc.queryForObject(
                "SELECT count(*) FROM github.review_comment WHERE native_id = ? AND server_id = ?",
                Long.class,
                replyId,
                testRepository.getServerId()));
    }

    private void syncReply(long replyId) {
        syncReply(replyId, GHPullRequestReviewCommentState.SUBMITTED, 1);
    }

    private void syncReply(long replyId, GHPullRequestReviewCommentState state, int expected) {
        var reply = new GHPullRequestReviewComment();
        reply.setState(state);
        var review = new GHPullRequestReview();
        review.setFullDatabaseId(BigInteger.valueOf(123456L));
        reply.setPullRequestReview(review);
        reply.setFullDatabaseId(BigInteger.valueOf(replyId));
        reply.setId("PRRC_" + replyId);
        reply.setPath("README.md");
        reply.setBody("One more reply");
        var connection = new GHPullRequestReviewCommentConnection();
        connection.setNodes(List.of(reply));
        var dto = new GitHubReviewThreadDTO(
                "PRRT_original", "README.md", 1, null, "RIGHT", null, false, false, null, connection);
        transactions.executeWithoutResult(
                status -> assertThat(sync.processThread(dto, testPullRequest, 1L, SyncResult.Status.COMPLETED)
                                .comments())
                        .isEqualTo(expected));
    }

    @Test
    void shouldClearBothOptionalLinksWhenTheDatabaseDeletesTheRoot() throws Exception {
        var thread = persistThreadWithRootAndReply();

        assertThat(jdbc.update("DELETE FROM github.review_comment WHERE id = ?", thread.rootId()))
                .isEqualTo(1);

        assertRootDeletedAndReplyKept(thread);
    }

    private StoredThread persistThreadWithRootAndReply() throws IOException {
        var event = loadPayload("pull_request_review_comment.created");
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());
        return storeRootAndReply();
    }

    private StoredThread storeRootAndReply() throws IOException {
        ObjectNode json = loadPayloadObject("pull_request_review_comment.created");
        var createEvent = objectMapper.treeToValue(json, GitHubPullRequestReviewCommentEventDTO.class);
        handleIn(workspaceId, handler, createEvent);

        long rootNativeId = createEvent.comment().id();
        long replyNativeId = rootNativeId + 1;
        ObjectNode replyJson = (ObjectNode) json.get("comment");
        replyJson.put("id", replyNativeId);
        replyJson.put("node_id", "PRRC_reply");
        replyJson.put("in_reply_to_id", rootNativeId);
        replyJson.put("body", "Reply to the root comment");
        handleIn(workspaceId, handler, objectMapper.treeToValue(json, GitHubPullRequestReviewCommentEventDTO.class));

        return required(transactions.execute(status -> {
            var root = commentRepository
                    .findByNativeIdAndServerId(rootNativeId, gitServerId())
                    .orElseThrow();
            var reply = commentRepository
                    .findByNativeIdAndServerId(replyNativeId, gitServerId())
                    .orElseThrow();
            Long threadId = required(required(root.getThread()).getId());
            assertThat(required(reply.getThread()).getId()).isEqualTo(threadId);
            assertThat(required(reply.getInReplyTo()).getId()).isEqualTo(root.getId());
            // Sync commits the root pointer after storing the comments.
            assertThat(threadRepository.completeRootComment(threadId, root)).isEqualTo(1);
            return new StoredThread(required(root.getId()), required(reply.getId()), threadId);
        }));
    }

    private void assertRootDeletedAndReplyKept(StoredThread thread) {
        transactions.executeWithoutResult(status -> {
            assertThat(commentRepository.findById(thread.rootId())).isEmpty();
            var reply = commentRepository.findById(thread.replyId()).orElseThrow();
            assertThat(required(reply.getThread()).getId()).isEqualTo(thread.threadId());
            assertThat(reply.getInReplyTo()).isNull();
            assertThat(threadRepository
                            .findById(thread.threadId())
                            .orElseThrow()
                            .getRootComment())
                    .isNull();
        });
    }

    private record StoredThread(long rootId, long replyId, long threadId) {}

    private ObjectNode loadPayloadObject(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        return (ObjectNode) objectMapper.readTree(resource.getContentAsString(StandardCharsets.UTF_8));
    }

    private GitHubPullRequestReviewCommentEventDTO loadPayload(String filename, String action) throws IOException {
        ObjectNode json = loadPayloadObject(filename);
        json.put("action", action);
        return objectMapper.treeToValue(json, GitHubPullRequestReviewCommentEventDTO.class);
    }

    private GitHubPullRequestReviewCommentEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubPullRequestReviewCommentEventDTO.class);
    }

    private Long gitServerId() {
        Long id = gitProvider.getId();
        assertNotNull(id);
        return id;
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
