package de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewthread;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewthread.dto.GitHubPullRequestReviewThreadEventDTO;
import de.tum.cit.aet.hephaestus.work.spi.MirroredThreadStateQuery;
import de.tum.cit.aet.hephaestus.work.spi.ReviewThreadChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class GitHubPullRequestReviewThreadEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SharedEventRecorder publications;

    @Autowired
    private GitHubPullRequestReviewThreadEventHandler handler;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private PullRequestReviewThreadRepository threadRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ItemRepository items;

    @Autowired
    private MirroredThreadStateQuery states;

    @Autowired
    private JdbcTemplate jdbc;

    private IdentityProvider gitProvider;
    private Workspace workspace;
    private Repository testRepository;
    private PullRequest testPullRequest = new PullRequest();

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

        // Create organization - use ID from fixture
        Organization org = new Organization();
        org.setNativeId(215361191L);
        org.setLogin("HephaestusTest");
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        org = organizationRepository.save(org);

        // Create repository matching the fixture's repository
        testRepository = new Repository();
        testRepository.setNativeId(1087937297L); // ID from fixture
        testRepository.setName("payload-fixture-repo-renamed");
        testRepository.setNameWithOwner("HephaestusTest/payload-fixture-repo-renamed");
        testRepository.setHtmlUrl("https://github.com/HephaestusTest/payload-fixture-repo-renamed");
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setPushedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaceRepository.save(workspace);
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
    }

    private void createTestPullRequest(Long prId, int number) {
        testPullRequest = new PullRequest();
        testPullRequest.setNativeId(prId);
        testPullRequest.setNumber(number);
        testPullRequest.setTitle("Test Pull Request");
        testPullRequest.setState(PullRequest.State.OPEN);
        testPullRequest.setRepository(testRepository);
        testPullRequest.setCreatedAt(Instant.now());
        testPullRequest.setUpdatedAt(Instant.now());
        testPullRequest.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testPullRequest = pullRequestRepository.save(testPullRequest);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("repository.pull_request_review_thread");
    }

    @Test
    void shouldResolveByNodeIdWhenTheFirstCommentChanged() throws Exception {
        GitHubPullRequestReviewThreadEventDTO event = loadPayload("pull_request_review_thread.resolved");
        event.thread().comments().add(null);

        // Create the PR that the thread belongs to
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());

        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setNativeId(required(event.thread().getFirstCommentId()) - 1);
        thread.setNodeId(event.thread().nodeId());
        thread.setPullRequest(testPullRequest);
        thread.setState(PullRequestReviewThread.State.UNRESOLVED);
        thread.setPath(event.thread().path());
        thread.setLine(event.thread().line());
        thread.setCreatedAt(Instant.now());
        thread.setUpdatedAt(Instant.now());
        thread.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        thread = threadRepository.save(thread);

        // Verify initial state
        assertThat(threadRepository.findById(thread.getId()))
                .isPresent()
                .get()
                .satisfies(t -> assertThat(t.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED));

        handleIn(workspace.getId(), handler, event);

        assertThat(threadRepository.findById(thread.getId())).isPresent().get().satisfies(t -> {
            assertThat(t.getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
            assertThat(t.getResolvedAt()).isEqualTo(Instant.parse("2025-11-05T12:15:24Z"));
        });
    }

    /**
     * An erased sender resolves the thread as nobody, and the change names no actor (#6188). The person still has a
     * mirror row, which a user lookup would find.
     */
    @Test
    void shouldResolveTheThreadAsNobodyWhenTheSenderIsErased() throws Exception {
        GitHubPullRequestReviewThreadEventDTO event = loadPayload("pull_request_review_thread.resolved");
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());
        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setNativeId(required(event.thread().getFirstCommentId()));
        thread.setNodeId(event.thread().nodeId());
        thread.setPullRequest(testPullRequest);
        thread.setState(PullRequestReviewThread.State.UNRESOLVED);
        thread.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        thread = threadRepository.save(thread);
        long sender = required(event.sender().getDatabaseId());
        jdbc.update(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER')",
                sender,
                gitProvider.getId(),
                "erased:" + sender);
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                gitProvider.getId(),
                Long.toString(sender));

        handleIn(workspace.getId(), handler, event);

        assertThat(jdbc.queryForMap(
                        "SELECT state, resolved_by_id FROM pull_request_review_thread WHERE id = ?", thread.getId()))
                .containsEntry("state", "RESOLVED")
                .containsEntry("resolved_by_id", null);
        assertThat(publications.stream(
                        ScmDomainEvent.ReviewThreadResolved.class,
                        change -> change.thread().id(),
                        thread.getId()))
                .singleElement()
                .satisfies(resolved -> assertThat(resolved.context().actorUserId())
                        .as("the change names no actor")
                        .isNull());
    }

    @Test
    void shouldRecordOneResolutionWhenSyncResolvedTheThreadFirstAndTheWebhookIsRedelivered() throws Exception {
        GitHubPullRequestReviewThreadEventDTO event = loadPayload("pull_request_review_thread.resolved");
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());
        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setNativeId(required(event.thread().getFirstCommentId()));
        thread.setNodeId(event.thread().nodeId());
        thread.setPullRequest(testPullRequest);
        // Sync marks a resolved thread without a date and without an event.
        thread.setState(PullRequestReviewThread.State.RESOLVED);
        thread.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        threadRepository.save(thread);

        handleIn(workspace.getId(), handler, event);
        handleIn(workspace.getId(), handler, event);

        assertThat(publications.stream(
                        ScmDomainEvent.ReviewThreadResolved.class,
                        change -> change.thread().id(),
                        thread.getId()))
                .singleElement()
                .satisfies(resolved ->
                        assertThat(resolved.thread().resolvedAt()).isEqualTo(Instant.parse("2025-11-05T12:15:24Z")));
    }

    @Test
    void shouldHandleUnresolvedEvent() throws Exception {
        GitHubPullRequestReviewThreadEventDTO event = loadPayload("pull_request_review_thread.unresolved");

        // Create the PR that the thread belongs to
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());

        // The thread ID is derived from the first comment's ID in the webhook payload.
        Long threadId = required(event.thread().getFirstCommentId());
        assertThat(threadId).isEqualTo(2494208170L); // First comment ID from fixture

        // Create the thread in RESOLVED state first
        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setNativeId(threadId);
        thread.setNodeId(event.thread().nodeId());
        thread.setPullRequest(testPullRequest);
        thread.setState(PullRequestReviewThread.State.RESOLVED);
        thread.setResolvedAt(Instant.parse("2025-11-05T12:15:24Z"));
        thread.setPath(event.thread().path());
        thread.setLine(event.thread().line());
        thread.setCreatedAt(Instant.now());
        thread.setUpdatedAt(Instant.now());
        thread.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        thread = threadRepository.save(thread);

        // Verify initial state
        assertThat(threadRepository.findById(thread.getId()))
                .isPresent()
                .get()
                .satisfies(t -> assertThat(t.getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED));

        handleIn(workspace.getId(), handler, event);

        assertThat(threadRepository.findById(thread.getId())).isPresent().get().satisfies(t -> {
            assertThat(t.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
            assertThat(t.getResolvedAt()).isNull();
        });
    }

    @Test
    void shouldKeepTheThreadUnresolvedWhenItsEarlierResolveArrivesAfterTheUnresolve() throws Exception {
        // GitHub resolved the thread at 12:15:24 and unresolved it at 12:15:37; the resolve is redelivered late.
        GitHubPullRequestReviewThreadEventDTO resolve = loadPayload("pull_request_review_thread.resolved");
        GitHubPullRequestReviewThreadEventDTO unresolve = loadPayload("pull_request_review_thread.unresolved");
        PullRequestReviewThread thread = unresolvedThreadFor(resolve);

        handleIn(workspace.getId(), handler, unresolve);
        handleIn(workspace.getId(), handler, resolve);

        assertThat(threadRepository.findById(thread.getId())).get().satisfies(stored -> {
            assertThat(stored.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
            assertThat(stored.getResolvedAt()).isNull();
            assertThat(stored.getResolutionChangedAt()).isEqualTo(Instant.parse("2025-11-05T12:15:37Z"));
        });
        assertThat(publications.stream(
                        ScmDomainEvent.ReviewThreadResolved.class,
                        change -> change.thread().id(),
                        thread.getId()))
                .isEmpty();
    }

    @Test
    void shouldKeepTheThreadResolvedWhenAnEarlierUnresolveArrivesAfterALaterResolve() throws Exception {
        GitHubPullRequestReviewThreadEventDTO unresolve = loadPayload("pull_request_review_thread.unresolved");
        GitHubPullRequestReviewThreadEventDTO recorded = loadPayload("pull_request_review_thread.resolved");
        Instant resolvedAgainAt = Instant.parse("2025-11-05T12:16:00Z");
        GitHubPullRequestReviewThreadEventDTO resolveAgain = new GitHubPullRequestReviewThreadEventDTO(
                recorded.action(),
                recorded.thread(),
                recorded.pullRequest(),
                resolvedAgainAt,
                recorded.repository(),
                recorded.sender());
        PullRequestReviewThread thread = unresolvedThreadFor(resolveAgain);

        handleIn(workspace.getId(), handler, resolveAgain);
        handleIn(workspace.getId(), handler, unresolve);

        assertThat(threadRepository.findById(thread.getId())).get().satisfies(stored -> {
            assertThat(stored.getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
            assertThat(stored.getResolvedAt()).isEqualTo(resolvedAgainAt);
        });
        assertThat(publications.stream(
                        ScmDomainEvent.ReviewThreadUnresolved.class,
                        change -> change.thread().id(),
                        thread.getId()))
                .isEmpty();
    }

    private PullRequestReviewThread unresolvedThreadFor(GitHubPullRequestReviewThreadEventDTO event) {
        createTestPullRequest(
                required(event.pullRequest().getDatabaseId()),
                event.pullRequest().number());
        // The review-comment webhook stores a thread under its root comment's id, without the thread's node id.
        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setNativeId(required(event.thread().getFirstCommentId()));
        thread.setPullRequest(testPullRequest);
        thread.setState(PullRequestReviewThread.State.UNRESOLVED);
        thread.setPath(event.thread().path());
        thread.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        return threadRepository.save(thread);
    }

    @Test
    void shouldRecordTheNodeIdAndAnnounceTheChangeWhenAThreadStoredWithoutOneIsResolved() throws Exception {
        GitHubPullRequestReviewThreadEventDTO event = loadPayload("pull_request_review_thread.resolved");
        var copy = unresolvedThreadFor(event);
        copy.setNodeId(event.thread().nodeId());
        threadRepository.saveAndFlush(copy);
        long replyId = required(event.thread().getFirstCommentId());
        var thread = new PullRequestReviewThread();
        thread.setNativeId(replyId - 1);
        thread.setProviderId(copy.getProviderId());
        thread.setPullRequest(testPullRequest);
        threadRepository.saveAndFlush(thread);
        jdbc.update("""
                INSERT INTO pull_request_review_comment(native_id,provider_id,pull_request_id,thread_id,line,original_line)
                VALUES (?,?,?,?,1,1)
                """, replyId, copy.getProviderId(), testPullRequest.getId(), thread.getId());
        Item item = new Item();
        item.setWorkspaceId(required(workspace.getId()));
        item.setKind(ScmItemEvents.PULL_REQUEST);
        item.setSourceId(testPullRequest.getId());
        item.setCreatedAt(Instant.now());
        item = items.saveAndFlush(item);

        handleIn(workspace.getId(), handler, event);

        assertThat(threadRepository.findById(thread.getId()))
                .get()
                .satisfies(stored ->
                        assertThat(stored.getNodeId()).isEqualTo(event.thread().nodeId()));
        assertThat(threadRepository.findById(copy.getId()).orElseThrow().getState())
                .isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
        assertThat(states.resolved(
                        required(workspace.getId()),
                        List.of(required(item.getId())),
                        List.of(event.thread().nodeId())))
                .containsEntry(event.thread().nodeId(), true);
        assertThat(publications.stream(ReviewThreadChangedEvent.class, ReviewThreadChangedEvent::itemId, item.getId()))
                .singleElement()
                .satisfies(changed -> {
                    assertThat(changed.threadRef()).isEqualTo(event.thread().nodeId());
                    assertThat(changed.resolved()).isTrue();
                    assertThat(changed.actor())
                            .isEqualTo(String.valueOf(required(event.sender()).getDatabaseId()));
                });
    }

    @Test
    void shouldKeepTheStoredNodeIdWhenTheEventNamesAnother() throws Exception {
        GitHubPullRequestReviewThreadEventDTO event = loadPayload("pull_request_review_thread.resolved");
        PullRequestReviewThread thread = unresolvedThreadFor(event);
        thread.setNodeId("PRRT_stored");
        threadRepository.save(thread);

        handleIn(workspace.getId(), handler, event);

        assertThat(threadRepository.findById(thread.getId())).get().satisfies(stored -> {
            assertThat(stored.getNodeId()).isEqualTo("PRRT_stored");
            assertThat(stored.getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
        });
    }

    @Test
    void shouldResolveThreadWhenIdIsKnown() throws Exception {
        // Given - create a thread directly
        createTestPullRequest(12345L, 1);
        Long threadNativeId = 100L;

        PullRequestReviewThread thread = new PullRequestReviewThread();
        thread.setNativeId(threadNativeId);
        thread.setPullRequest(testPullRequest);
        thread.setState(PullRequestReviewThread.State.UNRESOLVED);
        thread.setPath("README.md");
        thread.setCreatedAt(Instant.now());
        thread.setUpdatedAt(Instant.now());
        thread.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        thread = threadRepository.save(thread);

        // Verify initial state
        assertThat(threadRepository.findById(thread.getId()))
                .isPresent()
                .get()
                .satisfies(t -> assertThat(t.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED));

        // When - directly call repository method (simulating proper thread ID resolution)
        thread.setState(PullRequestReviewThread.State.RESOLVED);
        threadRepository.save(thread);

        assertThat(threadRepository.findById(thread.getId()))
                .isPresent()
                .get()
                .satisfies(t -> assertThat(t.getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED));
    }

    private GitHubPullRequestReviewThreadEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubPullRequestReviewThreadEventDTO.class);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
