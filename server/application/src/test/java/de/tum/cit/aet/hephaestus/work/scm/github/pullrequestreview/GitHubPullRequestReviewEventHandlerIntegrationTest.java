package de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubWebhookEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubPullRequestEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.dto.GitHubPullRequestReviewEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubPullRequestReviewEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubPullRequestReviewEventHandler handler;

    @Autowired
    private PullRequestReviewRepository reviewRepository;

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

    @OwnSpy
    private IdentityProviderLookup identityProviders;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ProcessingContextFactory contexts;

    @Autowired
    private GitHubIssueCommentProcessor comments;

    @Autowired
    private GitHubPullRequestProcessor pullRequests;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    // An event fails on a locked monitor of its repository's name, also when the workspace of another test has it.
    private final String login = Unique.name("HephaestusTest");
    private IdentityProvider gitProvider;
    private Repository testRepository;
    private PullRequest testPullRequest = new PullRequest();
    private long workspaceId;

    @BeforeEach
    void setUp() {
        setupTestData();
    }

    /** As the inbox handles an event: it knows the workspace, and no login has to name it. */
    @Override
    protected <T> void handle(ProviderEventHandler<T> handler, T payload, Instant receivedAt) {
        new IntegrationDispatchScope(workspaceId).call(() -> {
            super.handle(handler, payload, receivedAt);
            return null;
        });
    }

    private void setupTestData() {
        // A GitHub server of its own, so the recorded names and ids belong to this test alone.
        gitProvider = IdentityProviderFixtures.ownGitHub(gitProviderRepository, identityProviders);

        // Create organization
        Organization org = new Organization();
        org.setNativeId(Unique.id());
        org.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        org.setLogin(login);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org = organizationRepository.save(org);

        // Create repository
        testRepository = new Repository();
        testRepository.setNativeId(998279771L);
        testRepository.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testRepository.setName("TestRepository");
        testRepository.setNameWithOwner(login + "/TestRepository");
        testRepository.setHtmlUrl("https://github.com/" + login + "/TestRepository");
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setPushedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(Unique.name("hephaestus-test"));
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setOrganizationId(org.getId());
        workspace.setAccountLogin(login);
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, Unique.id(), gitProvider.getServerUrl());
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNativeId(testRepository.getNativeId());
        monitor.setNameWithOwner(testRepository.getNameWithOwner());
        monitor.setWorkspace(workspace);
        monitors.save(monitor);
        workspaceId = Objects.requireNonNull(workspace.getId());
    }

    private void createTestPullRequest(Long prId, int number) {
        testPullRequest = new PullRequest();
        testPullRequest.setNativeId(prId);
        testPullRequest.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testPullRequest.setNumber(number);
        testPullRequest.setTitle("Test Pull Request");
        testPullRequest.setState(PullRequest.State.OPEN);
        testPullRequest.setRepository(testRepository);
        testPullRequest.setCreatedAt(Instant.now());
        testPullRequest.setUpdatedAt(Instant.now());
        testPullRequest = pullRequestRepository.save(testPullRequest);
    }

    @Test
    void shouldCreateReviewOnSubmittedEvent() throws Exception {
        GitHubPullRequestReviewEventDTO event = loadPayload("pull_request_review.submitted");

        // Create the PR that the review belongs to
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());

        // Verify review doesn't exist initially (lookup by native ID + provider)
        assertThat(reviewRepository.findByNativeIdAndProviderId(
                        required(event.review().id()), gitProviderId()))
                .isEmpty();

        handle(handler, event);

        // Then (lookup by native ID + provider, since JPA PK is auto-generated)
        assertThat(reviewRepository.findByNativeIdAndProviderId(
                        required(event.review().id()), gitProviderId()))
                .isPresent()
                .get()
                .satisfies(review -> {
                    assertThat(review.getNativeId())
                            .isEqualTo(required(event.review().id()));
                    assertThat(review.getBody()).isEqualTo(event.review().body());
                    assertThat(review.getHtmlUrl()).isEqualTo(event.review().htmlUrl());
                });
    }

    @Test
    void shouldStoreActualSubmissionTimeWhenPendingReviewIsSubmitted() throws Exception {
        var event = loadPayload("pull_request_review.submitted");
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());
        var pending = new PullRequestReview();
        pending.setNativeId(required(event.review().id()));
        pending.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        pending.setPullRequest(testPullRequest);
        pending.setState(PullRequestReview.State.PENDING);
        pending.setDismissed(false);
        reviewRepository.saveAndFlush(pending);

        handle(handler, event);

        var stored = reviewRepository
                .findByNativeIdAndProviderId(required(event.review().id()), gitProviderId())
                .orElseThrow();
        assertThat(stored.getSubmittedAt()).isEqualTo(event.review().submittedAt());
        assertThat(stored.getState()).isEqualTo(PullRequestReview.State.APPROVED);
    }

    @Test
    void shouldUpdateReviewOnEditedEvent() throws Exception {
        // Given - first create the review
        GitHubPullRequestReviewEventDTO submitEvent = loadPayload("pull_request_review.submitted");
        createTestPullRequest(
                required(submitEvent.pullRequest().getDatabaseId()),
                submitEvent.pullRequest().number());
        handle(handler, submitEvent);

        // Load edited event
        GitHubPullRequestReviewEventDTO editEvent = loadPayload("pull_request_review.edited");

        handle(handler, editEvent);

        assertThat(reviewRepository.findByNativeIdAndProviderId(
                        required(editEvent.review().id()), gitProviderId()))
                .isPresent()
                .get()
                .satisfies(review -> {
                    assertThat(review.getBody()).isEqualTo(editEvent.review().body());
                });
    }

    @Test
    void shouldHandleDismissedEvent() throws Exception {
        // Given - load dismissed event first to get the correct review ID
        GitHubPullRequestReviewEventDTO dismissEvent = loadPayload("pull_request_review.dismissed");
        createTestPullRequest(
                required(dismissEvent.pullRequest().getDatabaseId()),
                dismissEvent.pullRequest().number());

        PullRequest pr = testPullRequest;
        PullRequestReview existingReview = new PullRequestReview();
        existingReview.setNativeId(required(dismissEvent.review().id()));
        existingReview.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        existingReview.setState(PullRequestReview.State.APPROVED);
        existingReview.setPullRequest(pr);
        existingReview.setDismissed(false);
        reviewRepository.save(existingReview);

        handle(handler, dismissEvent);

        // Then - review should be marked as dismissed
        assertThat(reviewRepository.findByNativeIdAndProviderId(
                        required(dismissEvent.review().id()), gitProviderId()))
                .isPresent()
                .get()
                .satisfies(review -> {
                    assertThat(review.isDismissed()).isTrue();
                });
    }

    @Test
    void shouldKeepADismissedReviewDismissedWhenAnOlderSubmissionArrives() throws Exception {
        GitHubPullRequestReviewEventDTO dismissEvent = loadPayload("pull_request_review.dismissed");
        createTestPullRequest(
                required(dismissEvent.pullRequest().getDatabaseId()),
                dismissEvent.pullRequest().number());
        PullRequestReview existingReview = new PullRequestReview();
        existingReview.setNativeId(required(dismissEvent.review().id()));
        existingReview.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        existingReview.setState(PullRequestReview.State.APPROVED);
        existingReview.setPullRequest(testPullRequest);
        reviewRepository.save(existingReview);
        handle(handler, dismissEvent);

        // The submission GitHub sent before the dismissal, delivered again after it.
        ObjectNode submitted = json("pull_request_review.dismissed");
        submitted.put("action", "submitted");
        ObjectNode review = (ObjectNode) submitted.get("review");
        review.put("state", "approved");
        review.put("updated_at", review.get("submitted_at").asString());
        handle(handler, objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class));

        assertThat(reviewRepository.findByNativeIdAndProviderId(
                        required(dismissEvent.review().id()), gitProviderId()))
                .get()
                .satisfies(stored -> {
                    assertThat(stored.isDismissed()).isTrue();
                    assertThat(stored.getState()).isEqualTo(PullRequestReview.State.APPROVED);
                });
    }

    @Test
    void shouldObserveAReviewOnceWhenAPublicCommentStoredItsPullRequestFirst() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:36:00Z");
        GitHubPullRequestReviewEventDTO submitted = loadPayload("pull_request_review.submitted");

        handle(handler, submitted);

        var observed = submittedOccasions(submitted);
        assertThat(observed)
                .singleElement()
                .satisfies(occasion -> assertThat(occasion.get("item_version")).isNotNull());

        // An event of the pull request carries the same update time as the review's payload, and a new title.
        ObjectNode edited = json("pull_request_review.submitted");
        edited.remove("review");
        edited.put("action", "edited").put("number", 1);
        ((ObjectNode) edited.get("pull_request")).put("title", "Greet the reader");
        var event = objectMapper.treeToValue(edited, GitHubPullRequestEventDTO.class);
        pullRequests.process(required(event.pullRequest()), contextOf(event));

        assertThat(storedPullRequest().getTitle()).isEqualTo("Greet the reader");
        assertThat(submittedOccasions(submitted)).isEqualTo(observed);
    }

    @Test
    void shouldTakeTheWorkFromAReviewOfTheSameSecondAsTheComment() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:37:58Z");
        ObjectNode submitted = json("pull_request_review.submitted");
        ((ObjectNode) submitted.get("pull_request"))
                .put("draft", true)
                .put("state", "closed")
                .put("closed_at", "2025-10-28T21:37:00Z")
                .put("merged_at", "2025-10-28T21:37:00Z")
                .put("body", "Edited after the comment");

        handle(handler, objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class));

        PullRequest stored = storedPullRequest();
        assertThat(stored.isDraft()).isTrue();
        assertThat(stored.getBody()).isEqualTo("Edited after the comment");
        assertThat(stored.getState()).isEqualTo(PullRequest.State.CLOSED);
        assertThat(stored.isMerged()).isTrue();
        assertThat(stored.getMergedAt()).isEqualTo("2025-10-28T21:37:00Z");
        assertThat(stored.getClosedAt()).isEqualTo("2025-10-28T21:37:00Z");
        assertThat(stored.getHeadRefOid()).isNotNull();
    }

    @Test
    void shouldReportTheHeadOnceTheFirstWholePayloadFollowsTheReview() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:36:00Z");
        handle(handler, loadPayload("pull_request_review.submitted"));
        long pullRequestId = storedPullRequest().getId();
        assertThat(occasions("scm.pull_request.edited", pullRequestId)).isEmpty();

        receivePullRequest("2025-10-28T21:37:58Z", 1);

        assertThat(storedPullRequest().getChangedFiles()).isEqualTo(1);
        assertThat(occasions("scm.pull_request.edited", pullRequestId))
                .singleElement()
                .satisfies(occasion -> assertThat(occasion.get("item_version")).isNotNull());
    }

    @Test
    void shouldReportNoNewHeadWhenASyncOnlyFillsInTheCounts() throws Exception {
        handle(handler, loadPayload("pull_request_review.submitted"));
        assertThat(storedPullRequest().countsKnown()).isFalse();
        ObjectNode pullRequest =
                (ObjectNode) json("pull_request_review.submitted").get("pull_request");
        pullRequest.put("commits", 2).put("additions", 1).put("deletions", 1).put("changed_files", 1);

        pullRequests.process(
                objectMapper.treeToValue(pullRequest, GitHubPullRequestDTO.class),
                ProcessingContext.forSync(null, testRepository, IdentityProviderType.GITHUB));

        assertThat(storedPullRequest().getCommits()).isEqualTo(2);
        assertThat(occasions("scm.pull_request.edited", storedPullRequest().getId()))
                .isEmpty();
    }

    @Test
    void shouldReportNoNewHeadAfterAPayloadWithoutCounts() throws Exception {
        receivePullRequest("2025-10-28T21:37:58Z", 2);

        // The payload of a review thread has the pull request without its counts.
        receivePullRequest("2025-10-28T21:40:00Z", 0);
        assertThat(storedPullRequest().getUpdatedAt()).isEqualTo("2025-10-28T21:40:00Z");
        assertThat(storedPullRequest().getCommits()).isEqualTo(2);
        assertThat(storedPullRequest().getChangedFiles()).isEqualTo(1);
        receivePullRequest("2025-10-28T21:41:00Z", 2);

        assertThat(occasions("scm.pull_request.edited", storedPullRequest().getId()))
                .isEmpty();
    }

    @Test
    void shouldRetainNoWordsOfAnErasedAuthorFromTheReviewOfTheirPullRequest() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:36:00Z");
        long pullRequestId = storedPullRequest().getId();
        jdbc.update(
                "UPDATE issue SET author_id = NULL, authored_text_erased = true, title = 'Erased work', body = NULL"
                        + " WHERE id = ?",
                pullRequestId);
        ObjectNode submitted = json("pull_request_review.submitted");
        ((ObjectNode) submitted.get("pull_request"))
                .put("title", "Words of the author")
                .put("body", "More words");

        var event = objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class);
        handle(handler, event);

        assertThat(submittedOccasions(event)).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM item_event WHERE workspace_id = ?"
                                + " AND (evidence::text LIKE '%Words of the author%' OR evidence::text LIKE '%More words%')",
                        Long.class, workspaceId))
                .isZero();
        assertThat(storedPullRequest().getHeadRefOid()).isNotNull();
    }

    @Test
    void shouldKeepTheStoredHeadWhenANewerReviewNamesAnother() throws Exception {
        GitHubPullRequestReviewEventDTO submitted = loadPayload("pull_request_review.submitted");
        handle(handler, submitted);
        String head = storedPullRequest().getHeadRefOid();
        ObjectNode later = json("pull_request_review.submitted");
        ((ObjectNode) later.get("review")).put("id", 3390910882L);
        ObjectNode pullRequest = (ObjectNode) later.get("pull_request");
        pullRequest.put("updated_at", "2025-10-28T21:50:00Z");
        ((ObjectNode) pullRequest.get("head")).put("sha", "b".repeat(40));

        handle(handler, objectMapper.treeToValue(later, GitHubPullRequestReviewEventDTO.class));

        assertThat(head).isNotNull();
        assertThat(storedPullRequest().getHeadRefOid()).isEqualTo(head);
    }

    @Test
    void shouldStoreAMergedPullRequestAsMergedWhenItsReviewArrivesFirst() throws Exception {
        ObjectNode submitted = json("pull_request_review.submitted");
        ((ObjectNode) submitted.get("pull_request"))
                .put("state", "closed")
                .put("closed_at", "2025-10-28T21:37:00Z")
                .put("merged_at", "2025-10-28T21:37:00Z");

        handle(handler, objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class));

        assertThat(storedPullRequest().isMerged()).isTrue();
    }

    @Test
    void shouldKeepTheHeadThatAnotherWriterStoresWhileAReviewWaits() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:36:00Z");
        GitHubPullRequestReviewEventDTO submitted = loadPayload("pull_request_review.submitted");
        String newerHead = "b".repeat(40);
        long pullRequestId = storedPullRequest().getId();
        var writer = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "UPDATE issue SET head_ref_oid = ?, updated_at = now() WHERE id = ?",
                        newerHead,
                        pullRequestId));

        var review = CompletableFuture.runAsync(() -> handle(handler, submitted), Thread::startVirtualThread);
        writer.commitAfter(review);
        review.get(20, TimeUnit.SECONDS);

        assertThat(storedPullRequest().getHeadRefOid()).isEqualTo(newerHead);
    }

    @Test
    void shouldNotTakeTheBranchesOfAReviewThatIsOlderThanTheStoredPullRequest() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:45:00Z");
        GitHubPullRequestReviewEventDTO submitted = loadPayload("pull_request_review.submitted");

        handle(handler, submitted);

        assertThat(reviewRepository.findByNativeIdAndProviderId(
                        required(submitted.review().id()), gitProviderId()))
                .isPresent();
        assertThat(storedPullRequest().getHeadRefOid()).isNull();
        assertThat(submittedOccasions(submitted))
                .singleElement()
                .satisfies(occasion -> assertThat(occasion.get("item_version")).isNull());
    }

    @Test
    void shouldRecordAReviewWithoutTheBaseBranchWhileThePullRequestHasNone() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:36:00Z");
        ObjectNode submitted = json("pull_request_review.submitted");
        ((ObjectNode) submitted.at("/pull_request/base")).putNull("ref");
        var event = objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class);

        handle(handler, event);

        assertThat(storedPullRequest().getBaseRefName()).isNull();
        assertThat(submittedOccasions(event)).singleElement().satisfies(occasion -> {
            assertThat(occasion.get("item_version")).isNotNull();
            assertThat(occasion.get("base_branch_recorded")).isEqualTo(false);
        });
    }

    private void storePullRequestThroughAComment(String updatedAt) throws IOException {
        ObjectNode created = json("issue_comment.created.pull-request");
        ((ObjectNode) created.get("issue")).put("updated_at", updatedAt);
        var event = objectMapper.treeToValue(created, GitHubIssueCommentEventDTO.class);
        comments.processWithParentCreation(event.comment(), event.issue(), contextOf(event));
        assertThat(storedPullRequest().getHeadRefOid()).isNull();
    }

    /** An event of the pull request that changes no text and no head. With no commits its payload has no counts. */
    private void receivePullRequest(String updatedAt, int commits) throws IOException {
        ObjectNode labeled = json("pull_request_review.submitted");
        labeled.remove("review");
        labeled.put("action", "labeled").put("number", 1);
        ObjectNode pullRequest = (ObjectNode) labeled.get("pull_request");
        pullRequest.put("updated_at", updatedAt);
        if (commits > 0) {
            pullRequest
                    .put("commits", commits)
                    .put("additions", 1)
                    .put("deletions", 1)
                    .put("changed_files", 1);
        }
        var event = objectMapper.treeToValue(labeled, GitHubPullRequestEventDTO.class);
        pullRequests.process(required(event.pullRequest()), contextOf(event));
    }

    private ProcessingContext contextOf(GitHubWebhookEvent event) {
        return new IntegrationDispatchScope(workspaceId)
                .call(() -> contexts.forWebhookEvent(event).orElseThrow());
    }

    private PullRequest storedPullRequest() {
        return pullRequestRepository
                .findByRepositoryIdAndNumber(testRepository.getId(), 1)
                .orElseThrow();
    }

    private List<Map<String, @Nullable Object>> submittedOccasions(GitHubPullRequestReviewEventDTO event) {
        long reviewId = reviewRepository
                .findByNativeIdAndProviderId(required(event.review().id()), gitProviderId())
                .orElseThrow()
                .getId();
        return occasions("scm.pull_request_review.submitted", reviewId);
    }

    private List<Map<String, @Nullable Object>> occasions(String name, long sourceId) {
        return jdbc.queryForList("""
                SELECT e.id, e.item_version, jsonb_exists(e.evidence -> 'state', 'baseBranch') AS base_branch_recorded
                FROM item_event e
                JOIN item i ON i.id = e.item_id AND i.workspace_id = e.workspace_id
                WHERE e.name = ? AND i.source_id = ?
                """, name, sourceId);
    }

    private ObjectNode json(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        return (ObjectNode) objectMapper.readTree(
                resource.getContentAsString(StandardCharsets.UTF_8).replace("HephaestusTest", login));
    }

    private GitHubPullRequestReviewEventDTO loadPayload(String filename) throws IOException {
        return objectMapper.treeToValue(json(filename), GitHubPullRequestReviewEventDTO.class);
    }

    private Long gitProviderId() {
        Long id = gitProvider.getId();
        assertNotNull(id);
        return id;
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
