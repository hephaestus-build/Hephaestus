package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.dto.GitHubPullRequestReviewEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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

class GitHubPullRequestReviewEventHandlerIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {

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

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ProcessingContextFactory contexts;

    @Autowired
    private GitHubIssueCommentProcessor comments;

    @Autowired
    private GitHubPullRequestProcessor pullRequests;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private TransactionTemplate transactions;

    private IdentityProvider gitProvider;
    private Repository testRepository;
    private PullRequest testPullRequest = new PullRequest();

    private long workspaceId;

    @Override
    public long serviceWorkspaceId() {
        return workspaceId;
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        setupTestData();
    }

    private void setupTestData() {
        // Create git provider
        gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        // Create organization
        Organization org = new Organization();
        org.setNativeId(215361191L);
        org.setServerId(Objects.requireNonNull(gitProvider.getId()));
        org.setLogin("HephaestusTest");
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org = organizationRepository.save(org);

        // Create repository
        testRepository = new Repository();
        testRepository.setNativeId(998279771L);
        testRepository.setServerId(Objects.requireNonNull(gitProvider.getId()));
        testRepository.setName("TestRepository");
        testRepository.setNameWithOwner("HephaestusTest/TestRepository");
        testRepository.setHtmlUrl("https://github.com/HephaestusTest/TestRepository");
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);
        workspaceId = workspace.getId();
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, 4711L);
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
        monitors.save(connectedRepository(
                workspace,
                WorkspaceTestFixtures.sourceId(workspace.getId()),
                testRepository.getNameWithOwner(),
                testRepository.getNativeId()));
    }

    private void createTestPullRequest(Long prId, int number) {
        testPullRequest = new PullRequest();
        testPullRequest.setNativeId(prId);
        testPullRequest.setServerId(Objects.requireNonNull(gitProvider.getId()));
        testPullRequest.setNumber(number);
        testPullRequest.setTitle("Test Pull Request");
        testPullRequest.setState(GitHubWork.State.OPEN);
        testPullRequest.setRepository(testRepository);
        testPullRequest.setCreatedAt(Instant.now());
        testPullRequest.setUpdatedAt(Instant.now());
        testPullRequest = pullRequestRepository.save(testPullRequest);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("repository.pull_request_review");
    }

    @Test
    void shouldCreateReviewOnSubmittedEvent() throws Exception {
        GitHubPullRequestReviewEventDTO event = loadPayload("pull_request_review.submitted");

        // Create the PR that the review belongs to
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());

        // Verify review doesn't exist initially (lookup by native ID + provider)
        assertThat(reviewRepository.findByNativeIdAndServerId(
                        required(event.review().id()), gitServerId()))
                .isEmpty();

        handleIn(workspaceId, handler, event);

        // Then (lookup by native ID + provider, since JPA PK is auto-generated)
        assertThat(reviewRepository.findByNativeIdAndServerId(
                        required(event.review().id()), gitServerId()))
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
        pending.setServerId(Objects.requireNonNull(gitProvider.getId()));
        pending.setPullRequest(testPullRequest);
        pending.setState(PullRequestReview.State.PENDING);
        pending.setDismissed(false);
        reviewRepository.saveAndFlush(pending);

        handleIn(workspaceId, handler, event);

        var stored = reviewRepository
                .findByNativeIdAndServerId(required(event.review().id()), gitServerId())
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
        handleIn(workspaceId, handler, submitEvent);

        // Load edited event
        GitHubPullRequestReviewEventDTO editEvent = loadPayload("pull_request_review.edited");

        handleIn(workspaceId, handler, editEvent);

        assertThat(reviewRepository.findByNativeIdAndServerId(
                        required(editEvent.review().id()), gitServerId()))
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
        existingReview.setServerId(Objects.requireNonNull(gitProvider.getId()));
        existingReview.setState(PullRequestReview.State.APPROVED);
        existingReview.setPullRequest(pr);
        existingReview.setDismissed(false);
        reviewRepository.save(existingReview);

        handleIn(workspaceId, handler, dismissEvent);

        // Then - review should be marked as dismissed
        assertThat(reviewRepository.findByNativeIdAndServerId(
                        required(dismissEvent.review().id()), gitServerId()))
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
        existingReview.setServerId(Objects.requireNonNull(gitProvider.getId()));
        existingReview.setState(PullRequestReview.State.APPROVED);
        existingReview.setPullRequest(testPullRequest);
        reviewRepository.save(existingReview);
        handleIn(workspaceId, handler, dismissEvent);

        // The submission GitHub sent before the dismissal, delivered again after it.
        ClassPathResource resource = new ClassPathResource("integrations/github/pull_request_review.dismissed.json");
        ObjectNode submitted = (ObjectNode) objectMapper.readTree(resource.getContentAsString(StandardCharsets.UTF_8));
        submitted.put("action", "submitted");
        ObjectNode review = (ObjectNode) submitted.get("review");
        review.put("state", "approved");
        review.put("updated_at", review.get("submitted_at").asString());
        handleIn(workspaceId, handler, objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class));

        assertThat(reviewRepository.findByNativeIdAndServerId(
                        required(dismissEvent.review().id()), gitServerId()))
                .get()
                .satisfies(stored -> {
                    assertThat(stored.isDismissed()).isTrue();
                    assertThat(stored.getState()).isEqualTo(PullRequestReview.State.APPROVED);
                });
    }

    @Test
    void shouldRecordADismissalOnceAsAPartOfThePullRequest() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:36:00Z");
        GitHubPullRequestReviewEventDTO submitted = loadPayload("pull_request_review.submitted");
        handleIn(workspaceId, handler, submitted);
        ObjectNode payload = json("pull_request_review.submitted");
        payload.put("action", "dismissed");
        ((ObjectNode) payload.get("review")).put("state", "dismissed").put("updated_at", "2025-10-29T08:00:00Z");
        var dismissed = objectMapper.treeToValue(payload, GitHubPullRequestReviewEventDTO.class);

        handleIn(workspaceId, handler, dismissed);
        handleIn(workspaceId, handler, dismissed);

        assertThat(submittedOccasions(submitted)).hasSize(1);
        assertThat(occasions("review_dismissed", storedPullRequest().getId()))
                .singleElement()
                .satisfies(event -> assertThat(fixtureRows.queryForObject(
                                "SELECT part_type || ':' || part_key FROM item_event WHERE id = ?",
                                String.class,
                                event.get("id")))
                        .isEqualTo("review:" + submitted.review().id()));
    }

    @Test
    void shouldObserveAReviewOnceWhenAPublicCommentStoredItsPullRequestFirst() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:36:00Z");
        GitHubPullRequestReviewEventDTO submitted = loadPayload("pull_request_review.submitted");

        handleIn(workspaceId, handler, submitted);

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
        pullRequests.process(
                required(event.pullRequest()),
                contexts.forWebhookEvent(
                                new Event("github", "fixture", workspaceId, Instant.EPOCH, "", null, null), event)
                        .orElseThrow());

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

        handleIn(workspaceId, handler, objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class));

        PullRequest stored = storedPullRequest();
        assertThat(stored.getDraft()).isTrue();
        assertThat(stored.getBody()).isEqualTo("Edited after the comment");
        assertThat(stored.getState()).isEqualTo(GitHubWork.State.CLOSED);
        assertThat(stored.isMerged()).isTrue();
        assertThat(stored.getMergedAt()).isEqualTo("2025-10-28T21:37:00Z");
        assertThat(stored.getClosedAt()).isEqualTo("2025-10-28T21:37:00Z");
        assertThat(stored.getHeadRefOid()).isNotNull();
    }

    @Test
    void shouldReportOnlyAChangedHeadAfterTheFirstWholePayloadFollowsTheReview() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:36:00Z");
        handleIn(workspaceId, handler, loadPayload("pull_request_review.submitted"));
        long pullRequestId = storedPullRequest().getId();
        assertThat(occasions("edited", pullRequestId)).isEmpty();

        receivePullRequest("2025-10-28T21:37:58Z", 1);

        assertThat(storedPullRequest().getChangedFiles()).isEqualTo(1);
        assertThat(occasions("edited", pullRequestId)).isEmpty();
        assertThat(occasions("new_version", pullRequestId)).isEmpty();

        receivePullRequest("2025-10-28T21:38:00Z", 2, "c".repeat(40));

        assertThat(storedPullRequest().getHeadRefOid()).isEqualTo("c".repeat(40));
        assertThat(occasions("edited", pullRequestId)).isEmpty();
        assertThat(occasions("new_version", pullRequestId))
                .singleElement()
                .satisfies(occasion -> assertThat(occasion.get("item_version")).isNotNull());
    }

    @Test
    void shouldReportNoNewHeadWhenASyncOnlyFillsInTheCounts() throws Exception {
        handleIn(workspaceId, handler, loadPayload("pull_request_review.submitted"));
        assertThat(storedPullRequest().countsKnown()).isFalse();
        ObjectNode pullRequest =
                (ObjectNode) json("pull_request_review.submitted").get("pull_request");
        pullRequest.put("commits", 2).put("additions", 1).put("deletions", 1).put("changed_files", 1);

        pullRequests.process(
                objectMapper.treeToValue(pullRequest, GitHubPullRequestDTO.class),
                ProcessingContext.forSync(null, testRepository, IdentityProviderType.GITHUB));

        assertThat(storedPullRequest().getCommits()).isEqualTo(2);
        assertThat(occasions("edited", storedPullRequest().getId())).isEmpty();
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

        assertThat(occasions("edited", storedPullRequest().getId())).isEmpty();
    }

    @Test
    void shouldRetainNoWordsOfAnErasedAuthorFromTheReviewOfTheirPullRequest() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:36:00Z");
        long pullRequestId = storedPullRequest().getId();
        fixtureRows.update(
                "UPDATE github.pull_request SET author_id = NULL, authored_text_erased = true, title = 'Erased work', body = NULL"
                        + " WHERE id = ?",
                pullRequestId);
        ObjectNode submitted = json("pull_request_review.submitted");
        ((ObjectNode) submitted.get("pull_request"))
                .put("title", "Words of the author")
                .put("body", "More words");

        var event = objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class);
        handleIn(workspaceId, handler, event);

        assertThat(submittedOccasions(event)).hasSize(1);
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM item_event WHERE evidence::text LIKE '%Words of the author%'"
                                + " OR evidence::text LIKE '%More words%'",
                        Long.class))
                .isZero();
        assertThat(storedPullRequest().getHeadRefOid()).isNotNull();
    }

    @Test
    void shouldKeepTheStoredHeadWhenANewerReviewNamesAnother() throws Exception {
        GitHubPullRequestReviewEventDTO submitted = loadPayload("pull_request_review.submitted");
        handleIn(workspaceId, handler, submitted);
        String head = storedPullRequest().getHeadRefOid();
        ObjectNode later = json("pull_request_review.submitted");
        ((ObjectNode) later.get("review")).put("id", 3390910882L);
        ObjectNode pullRequest = (ObjectNode) later.get("pull_request");
        pullRequest.put("updated_at", "2025-10-28T21:50:00Z");
        ((ObjectNode) pullRequest.get("head")).put("sha", "b".repeat(40));

        handleIn(workspaceId, handler, objectMapper.treeToValue(later, GitHubPullRequestReviewEventDTO.class));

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

        handleIn(workspaceId, handler, objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class));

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
                () -> fixtureRows.update(
                        "UPDATE github.pull_request SET head_sha = ?, updated_at = now() WHERE id = ?",
                        newerHead,
                        pullRequestId));

        var review =
                CompletableFuture.runAsync(OrganizationJobs.capture(() -> handleIn(workspaceId, handler, submitted)));
        writer.commitAfter(review);
        review.get(20, TimeUnit.SECONDS);

        assertThat(storedPullRequest().getHeadRefOid()).isEqualTo(newerHead);
    }

    @Test
    void shouldNotTakeTheBranchesOfAReviewThatIsOlderThanTheStoredPullRequest() throws Exception {
        storePullRequestThroughAComment("2025-10-28T21:45:00Z");
        GitHubPullRequestReviewEventDTO submitted = loadPayload("pull_request_review.submitted");

        handleIn(workspaceId, handler, submitted);

        assertThat(reviewRepository.findByNativeIdAndServerId(
                        required(submitted.review().id()), gitServerId()))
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

        handleIn(workspaceId, handler, event);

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
        comments.processWithParentCreation(
                event.comment(),
                event.issue(),
                contexts.forWebhookEvent(
                                new Event("github", "fixture", workspaceId, Instant.EPOCH, "", null, null), event)
                        .orElseThrow());
        assertThat(storedPullRequest().getHeadRefOid()).isNull();
    }

    /** An event of the pull request that changes no text and no head. With no commits its payload has no counts. */
    private void receivePullRequest(String updatedAt, int commits) throws IOException {
        receivePullRequest(updatedAt, commits, null);
    }

    private void receivePullRequest(String updatedAt, int commits, @Nullable String head) throws IOException {
        ObjectNode labeled = json("pull_request_review.submitted");
        labeled.remove("review");
        labeled.put("action", "labeled").put("number", 1);
        ObjectNode pullRequest = (ObjectNode) labeled.get("pull_request");
        pullRequest.put("updated_at", updatedAt);
        if (head != null) ((ObjectNode) pullRequest.required("head")).put("sha", head);
        if (commits > 0) {
            pullRequest
                    .put("commits", commits)
                    .put("additions", 1)
                    .put("deletions", 1)
                    .put("changed_files", 1);
        }
        var event = objectMapper.treeToValue(labeled, GitHubPullRequestEventDTO.class);
        pullRequests.process(
                required(event.pullRequest()),
                contexts.forWebhookEvent(
                                new Event("github", "fixture", workspaceId, Instant.EPOCH, "", null, null), event)
                        .orElseThrow());
    }

    private PullRequest storedPullRequest() {
        return pullRequestRepository
                .findByRepositoryIdAndNumber(testRepository.getId(), 1)
                .orElseThrow();
    }

    private List<Map<String, @Nullable Object>> submittedOccasions(GitHubPullRequestReviewEventDTO event) {
        long changeId = Objects.requireNonNull(reviewRepository
                        .findByNativeIdAndServerId(required(event.review().id()), gitServerId())
                        .orElseThrow()
                        .getPullRequest())
                .getId();
        return occasions("review_submitted", changeId);
    }

    private List<Map<String, @Nullable Object>> occasions(String name, long sourceId) {
        return fixtureRows.queryForList("""
                SELECT e.id, e.item_version, jsonb_exists(e.evidence -> 'state', 'baseBranch') AS base_branch_recorded
                FROM item_event e
                JOIN item i ON i.id = e.item_id AND i.workspace_id = e.workspace_id
                JOIN (SELECT id,server_id,native_id,'github.pull_request' AS kind FROM github.pull_request) w
                  ON w.kind=i.kind AND w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id
                WHERE e.name = ? AND w.id = ?
                """, name, sourceId);
    }

    private ObjectNode json(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        return (ObjectNode) objectMapper.readTree(resource.getContentAsString(StandardCharsets.UTF_8));
    }

    private GitHubPullRequestReviewEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubPullRequestReviewEventDTO.class);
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
