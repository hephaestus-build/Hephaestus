package de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.dto.GitHubPullRequestReviewEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubPullRequestReviewMessageHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubPullRequestReviewMessageHandler handler;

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

    private IdentityProvider gitProvider;
    private Repository testRepository;
    private PullRequest testPullRequest = new PullRequest();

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
        org.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        org.setLogin("HephaestusTest");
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
        testRepository.setNameWithOwner("HephaestusTest/TestRepository");
        testRepository.setHtmlUrl("https://github.com/HephaestusTest/TestRepository");
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setPushedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setOrganizationId(org.getId());
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceRepository.save(workspace);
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
    void shouldReturnCorrectEventKey() {
        assertThat(handler.key().eventType()).isEqualTo("repository.pull_request_review");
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

        handler.handleEvent(event);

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

        handler.handleEvent(event);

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
        handler.handleEvent(submitEvent);

        // Load edited event
        GitHubPullRequestReviewEventDTO editEvent = loadPayload("pull_request_review.edited");

        handler.handleEvent(editEvent);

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

        handler.handleEvent(dismissEvent);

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
        handler.handleEvent(dismissEvent);

        // The submission GitHub sent before the dismissal, delivered again after it.
        ClassPathResource resource = new ClassPathResource("github/pull_request_review.dismissed.json");
        ObjectNode submitted = (ObjectNode) objectMapper.readTree(resource.getContentAsString(StandardCharsets.UTF_8));
        submitted.put("action", "submitted");
        ObjectNode review = (ObjectNode) submitted.get("review");
        review.put("state", "approved");
        review.put("updated_at", review.get("submitted_at").asString());
        handler.handleEvent(objectMapper.treeToValue(submitted, GitHubPullRequestReviewEventDTO.class));

        assertThat(reviewRepository.findByNativeIdAndProviderId(
                        required(dismissEvent.review().id()), gitProviderId()))
                .get()
                .satisfies(stored -> {
                    assertThat(stored.isDismissed()).isTrue();
                    assertThat(stored.getState()).isEqualTo(PullRequestReview.State.APPROVED);
                });
    }

    private GitHubPullRequestReviewEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubPullRequestReviewEventDTO.class);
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
