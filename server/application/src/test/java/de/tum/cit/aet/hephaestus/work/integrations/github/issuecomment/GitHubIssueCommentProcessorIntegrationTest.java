package de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.platform.time.TimeRange;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityQueryRepository;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityScope;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityWorkCursor;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.GitHubGraphQlTestResponses;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.hibernate.Hibernate;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.Limit;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class GitHubIssueCommentProcessorIntegrationTest extends BaseIntegrationTest {

    private static final Long TEST_ORG_ID = 215361191L;
    private static final Long TEST_REPO_ID = 998279771L;
    private static final Long TEST_ISSUE_ID = 123456789L;
    private static final Long TEST_COMMENT_ID = 987654321L;
    private static final String TEST_ORG_LOGIN = "HephaestusTest";
    private static final String TEST_REPO_FULL_NAME = "HephaestusTest/TestRepository";

    @Autowired
    private GitHubIssueCommentProcessor processor;

    @Autowired
    private GitHubIssueProcessor issueProcessor;

    @Autowired
    private IssueCommentRepository commentRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private SharedEventRecorder eventListener;

    @Autowired
    private GitHubIssueCommentSyncService commentSyncService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ActivityQueryRepository activityQueries;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    private Repository testRepository;
    private Workspace testWorkspace;
    private Issue testIssue;
    private IdentityProvider githubProvider;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        eventListener.clear();
        setupTestData();
    }

    private void setupTestData() {
        // Create GitHub provider
        githubProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        // Create organization
        Organization org = new Organization();
        org.setNativeId(TEST_ORG_ID);
        org.setLogin(TEST_ORG_LOGIN);
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/" + TEST_ORG_ID);
        org.setHtmlUrl("https://github.com/" + TEST_ORG_LOGIN);
        org.setProviderId(Objects.requireNonNull(githubProvider.getId()));
        org = organizationRepository.save(org);

        // Create repository
        testRepository = new Repository();
        testRepository.setNativeId(TEST_REPO_ID);
        testRepository.setName("TestRepository");
        testRepository.setNameWithOwner(TEST_REPO_FULL_NAME);
        testRepository.setHtmlUrl("https://github.com/" + TEST_REPO_FULL_NAME);
        testRepository.setVisibility(Repository.Visibility.PUBLIC);
        testRepository.setDefaultBranch("main");
        testRepository.setCreatedAt(Instant.now());
        testRepository.setUpdatedAt(Instant.now());
        testRepository.setPushedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository.setProviderId(Objects.requireNonNull(githubProvider.getId()));
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        testWorkspace = new Workspace();
        testWorkspace.setWorkspaceSlug("test-workspace");
        testWorkspace.setDisplayName("Test Workspace");
        testWorkspace.resume();
        testWorkspace.setAccountLogin(TEST_ORG_LOGIN);
        testWorkspace.setAccountType(AccountType.ORG);
        testWorkspace = workspaceRepository.save(testWorkspace);
        WorkspaceTestFixtures.linkOrganization(testWorkspace, org.getId());

        // Create issue
        testIssue = new Issue();
        testIssue.setNativeId(TEST_ISSUE_ID);
        testIssue.setProviderId(Objects.requireNonNull(githubProvider.getId()));
        testIssue.setNumber(42);
        testIssue.setTitle("Test Issue");
        testIssue.setState(Issue.State.OPEN);
        testIssue.setHtmlUrl("https://github.com/" + TEST_REPO_FULL_NAME + "/issues/42");
        testIssue.setCreatedAt(Instant.now());
        testIssue.setUpdatedAt(Instant.now());
        testIssue.setRepository(testRepository);
        testIssue = issueRepository.save(testIssue);
    }

    private ProcessingContext createContext() {
        return ProcessingContext.forSync(testWorkspace.getId(), testRepository, IdentityProviderType.GITHUB);
    }

    private GitHubCommentDTO createCommentDTO(@Nullable Long id, String body) {
        return new GitHubCommentDTO(
                id,
                "node_id_" + id,
                "https://github.com/" + TEST_REPO_FULL_NAME + "/issues/42#issuecomment-" + id,
                body,
                null,
                "OWNER",
                Instant.now().truncatedTo(ChronoUnit.SECONDS),
                Instant.now().truncatedTo(ChronoUnit.SECONDS));
    }

    private Repository storedRepository(IdentityProvider provider, long nativeId, String nameWithOwner) {
        var repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setName("Other");
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl("https://example.com/" + nameWithOwner);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        return repositoryRepository.save(repository);
    }

    private <T extends Issue> T stored(T work, Repository repository, int number, long nativeId) {
        work.setNativeId(nativeId);
        work.setProviderId(repository.getProviderId());
        work.setNumber(number);
        work.setTitle("Work " + number);
        work.setState(Issue.State.OPEN);
        work.setHtmlUrl(repository.getHtmlUrl() + "/" + number);
        work.setCreatedAt(Instant.now());
        work.setUpdatedAt(Instant.now());
        work.setRepository(repository);
        return work;
    }

    private PullRequest storedPullRequest(Repository repository, int number, long nativeId) {
        PullRequest pr = stored(new PullRequest(), repository, number, nativeId);
        pr.setAdditions(0);
        pr.setDeletions(0);
        pr.setChangedFiles(0);
        pr.setCommits(0);
        return pullRequestRepository.save(pr);
    }

    /** A comment stored on {@code parent} as an earlier version did, with no processing. */
    private IssueComment storedComment(Issue parent, long nativeId) {
        var comment = new IssueComment();
        comment.setNativeId(nativeId);
        comment.setProviderId(parent.getProviderId());
        comment.setIssue(parent);
        comment.setBody("Comment " + nativeId);
        comment.setHtmlUrl(parent.getHtmlUrl() + "#issuecomment-" + nativeId);
        comment.setCreatedAt(Instant.parse("2025-01-01T10:00:00Z"));
        comment.setUpdatedAt(Instant.parse("2025-01-01T10:00:00Z"));
        comment.setAuthorAssociation(AuthorAssociation.fromString("OWNER"));
        return commentRepository.save(comment);
    }

    private IssueComment reloaded(IssueComment comment) {
        return commentRepository
                .findById(Objects.requireNonNull(comment.getId()))
                .orElseThrow();
    }

    private Long parentOf(IssueComment comment) {
        return Objects.requireNonNull(
                Objects.requireNonNull(reloaded(comment).getIssue()).getId());
    }

    // GitHub shares issue and pull-request numbers; the stored pull request determines a comment's canonical parent.
    @Nested
    class CanonicalPullRequestParent {

        @Test
        void shouldMoveAReplayedCommentToTheStoredPullRequestWithoutAnEvent() {
            GitHubCommentDTO dto = createCommentDTO(TEST_COMMENT_ID, "On the pull request");
            IssueComment first =
                    Objects.requireNonNull(processor.process(dto, 42, createContext(), CommentRead.UNCONFIRMED));
            assertThat(parentOf(first)).isEqualTo(testIssue.getId());
            PullRequest pr = storedPullRequest(testRepository, 42, TEST_ISSUE_ID + 1);
            eventListener.clear();

            IssueComment replayed =
                    Objects.requireNonNull(processor.process(dto, 42, createContext(), CommentRead.UNCONFIRMED));

            assertThat(replayed.getId()).isEqualTo(first.getId());
            assertThat(reloaded(replayed).getNativeId()).isEqualTo(TEST_COMMENT_ID);
            assertThat(reloaded(replayed).getBody()).isEqualTo("On the pull request");
            assertThat(parentOf(replayed)).isEqualTo(pr.getId());
            assertThat(issueRepository.findById(Objects.requireNonNull(testIssue.getId())))
                    .isPresent();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentUpdated.class, testRepository.getId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, testRepository.getId()))
                    .isEmpty();
        }

        @Test
        void shouldMoveStoredCommentsOnceAndLeaveEveryOtherParent() {
            // A retired issue row keeps its tombstone; only its comments move. Retired before any
            // comment is
            // stored, so saving the detached row cannot orphan one.
            testIssue.setDeletedAt(Instant.parse("2025-02-01T00:00:00Z"));
            testIssue = issueRepository.save(testIssue);
            IssueComment first = storedComment(testIssue, 1);
            IssueComment second = storedComment(testIssue, 2);
            Issue genuine = issueRepository.save(stored(new Issue(), testRepository, 43, 4300));
            IssueComment onGenuine = storedComment(genuine, 3);
            Repository otherRepository =
                    storedRepository(githubProvider, TEST_REPO_ID + 1, "HephaestusTest/OtherRepository");
            Issue sameNumberElsewhere = issueRepository.save(stored(new Issue(), otherRepository, 42, 4201));
            IssueComment elsewhere = storedComment(sameNumberElsewhere, 4);
            var gitlab = gitProviderRepository.save(
                    new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.example.com"));
            Repository gitlabRepository = storedRepository(gitlab, 77, "group/project");
            Issue gitlabIssue = issueRepository.save(stored(new Issue(), gitlabRepository, 42, 4202));
            storedPullRequest(gitlabRepository, 42, 4203);
            IssueComment onGitlabIssue = storedComment(gitlabIssue, 5);
            PullRequest pr = storedPullRequest(testRepository, 42, TEST_ISSUE_ID + 1);

            assertThat(commentSyncService.repairCanonicalParents(testRepository.getId()))
                    .isEqualTo(2);
            assertThat(commentSyncService.repairCanonicalParents(testRepository.getId()))
                    .isZero();
            assertThat(commentSyncService.repairCanonicalParents(gitlabRepository.getId()))
                    .isZero();
            assertThat(Objects.requireNonNull(processor.process(
                                    createCommentDTO(5L, "Comment 5"),
                                    42,
                                    ProcessingContext.forSync(
                                            testWorkspace.getId(), gitlabRepository, IdentityProviderType.GITLAB),
                                    CommentRead.UNCONFIRMED))
                            .getIssue())
                    .isNotNull()
                    .extracting(Issue::getId)
                    .isEqualTo(gitlabIssue.getId());

            assertThat(parentOf(first)).isEqualTo(pr.getId());
            assertThat(parentOf(second)).isEqualTo(pr.getId());
            assertThat(reloaded(first).getBody()).isEqualTo("Comment 1");
            assertThat(reloaded(first).getNativeId()).isEqualTo(1L);
            assertThat(parentOf(onGenuine)).isEqualTo(genuine.getId());
            assertThat(parentOf(elsewhere)).isEqualTo(sameNumberElsewhere.getId());
            assertThat(parentOf(onGitlabIssue)).isEqualTo(gitlabIssue.getId());
            assertThat(issueRepository.findById(Objects.requireNonNull(testIssue.getId())))
                    .hasValueSatisfying(issue -> {
                        assertThat(issue.getDeletedAt()).isEqualTo(Instant.parse("2025-02-01T00:00:00Z"));
                        assertThat(issue.getNativeId()).isEqualTo(TEST_ISSUE_ID);
                    });
            assertThat(pullRequestRepository.findById(Objects.requireNonNull(pr.getId())))
                    .hasValueSatisfying(
                            stored -> assertThat(stored.getNativeId()).isEqualTo(TEST_ISSUE_ID + 1));
        }

        @Test
        void shouldRegroupTheSameLedgerEventWithoutChangingItsFacts() {
            IssueComment comment = storedComment(testIssue, 1);
            PullRequest pr = storedPullRequest(testRepository, 42, TEST_ISSUE_ID + 1);
            long actorId = Objects.requireNonNull(jdbc.queryForObject(
                    "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES" + " (?,?,?,'USER') RETURNING id",
                    Long.class,
                    77,
                    githubProvider.getId(),
                    "commenter"));
            WorkspaceTestFixtures.connectGitHubApp(connections, testWorkspace, 9402L);
            var monitor = monitors.saveAndFlush(
                    WorkspaceTestFixtures.repositoryMonitor(testWorkspace, TEST_REPO_FULL_NAME, TEST_REPO_ID));
            UUID eventId = UUID.randomUUID();
            jdbc.update(
                    """
                    INSERT INTO activity_event(id,workspace_id,connection_id,event_key,event_type,occurred_at,actor_id,
                        repository_id,target_type,target_id,ingested_at)
                    VALUES (?,?,?,'stored-comment','COMMENT_CREATED','2025-01-01 10:00:00Z',?,?,'issue_comment',?,now())
                    """,
                    eventId,
                    testWorkspace.getId(),
                    monitor.getConnectionId(),
                    actorId,
                    testRepository.getId(),
                    comment.getId());
            var before = jdbc.queryForMap("SELECT * FROM activity_event WHERE id=?", eventId);
            var scope = new ActivityScope(
                    testWorkspace.getId(),
                    Set.of(actorId),
                    Set.of(),
                    Set.of(new ActivityScope.Import(
                            monitor.getId(),
                            monitor.getConnectionId(),
                            monitor.getProviderId(),
                            testRepository.getId(),
                            Feature.ALL,
                            false)));
            var range = new TimeRange(Instant.parse("2024-01-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z"));
            var cursor = new ActivityWorkCursor(range.to(), range.to(), "");
            assertThat(activityQueries.findWork(
                            scope, List.of(ActivityEventType.COMMENT_CREATED), range, cursor, Limit.of(10)))
                    .singleElement()
                    .satisfies(group -> assertThat(group.getId()).isEqualTo("work:" + testIssue.getId()));

            assertThat(commentSyncService.repairCanonicalParents(testRepository.getId()))
                    .isEqualTo(1);

            assertThat(jdbc.queryForMap("SELECT * FROM activity_event WHERE id=?", eventId))
                    .isEqualTo(before);
            assertThat(activityQueries.findWork(
                            scope, List.of(ActivityEventType.COMMENT_CREATED), range, cursor, Limit.of(10)))
                    .singleElement()
                    .satisfies(group -> {
                        assertThat(group.getId()).isEqualTo("work:" + pr.getId());
                        assertThat(group.getComments()).isEqualTo(1);
                    });
        }

        @Test
        void shouldContinueAfterTheLastIdUnderTheFixedCeilingAndRecheckTheParent() {
            IssueComment first = storedComment(testIssue, 1);
            IssueComment second = storedComment(testIssue, 2);
            PullRequest pr = storedPullRequest(testRepository, 42, TEST_ISSUE_ID + 1);
            long ceiling = processor.canonicalParentCeiling(testRepository.getId());
            assertThat(ceiling).isEqualTo(second.getId());
            // Stored after the pass began: above its ceiling.
            IssueComment later = storedComment(testIssue, 3);

            var chunk = processor.moveToCanonicalParents(testRepository.getId(), 0, ceiling, 1);
            assertThat(chunk.lastId()).isEqualTo(first.getId());
            assertThat(chunk.moved()).isEqualTo(1);
            assertThat(parentOf(second)).isEqualTo(testIssue.getId());

            // A parent changed after selection is not overwritten by the selected-ID update.
            Issue genuine = issueRepository.save(stored(new Issue(), testRepository, 43, 4300));
            IssueComment changed = reloaded(second);
            changed.setIssue(genuine);
            commentRepository.save(changed);
            int moved = Objects.requireNonNull(
                    transactionTemplate.execute(status -> commentRepository.moveToCanonicalPullRequest(
                            testRepository.getId(), List.of(Objects.requireNonNull(second.getId())))));
            assertThat(moved).isZero();
            assertThat(parentOf(second)).isEqualTo(genuine.getId());

            var rest = processor.moveToCanonicalParents(testRepository.getId(), chunk.lastId(), ceiling, 1);
            assertThat(rest.moved()).isZero();
            assertThat(parentOf(later)).isEqualTo(testIssue.getId());
            assertThat(commentSyncService.repairCanonicalParents(testRepository.getId()))
                    .isEqualTo(1);
            assertThat(parentOf(later)).isEqualTo(pr.getId());
        }
    }

    @Nested
    class ProcessMethodCreate {

        @Test
        void shouldCreateCommentAndPublishEvent() {
            GitHubCommentDTO dto = createCommentDTO(TEST_COMMENT_ID, "This is a test comment.");
            ProcessingContext context = createContext();

            IssueComment result = processor.process(dto, testIssue.getNumber(), context, CommentRead.UNCONFIRMED);

            assertNotNull(result);
            assertThat(result.getNativeId()).isEqualTo(TEST_COMMENT_ID);
            assertThat(result.getBody()).isEqualTo("This is a test comment.");
            assertNotNull(result.getIssue());
            assertThat(result.getIssue().getId()).isEqualTo(testIssue.getId());

            // Verify CommentCreated event was published
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertThat(event.comment().id()).isEqualTo(result.getId());
                        assertThat(event.issueId()).isEqualTo(testIssue.getId());
                        assertThat(event.context().scopeId()).isEqualTo(testWorkspace.getId());
                    });
        }

        @Test
        void shouldHandleNullDTO() {
            IssueComment result =
                    processor.process(null, testIssue.getNumber(), createContext(), CommentRead.UNCONFIRMED);

            assertThat(result).isNull();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, testRepository.getId()))
                    .isEmpty();
        }

        @Test
        void shouldHandleMissingIssue() {
            GitHubCommentDTO dto = createCommentDTO(TEST_COMMENT_ID, "Test");

            IssueComment result = processor.process(dto, 999999, createContext(), CommentRead.UNCONFIRMED);

            assertThat(result).isNull();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, testRepository.getId()))
                    .isEmpty();
        }
    }

    @Nested
    class ProcessMethodUpdate {

        @Test
        void shouldUpdateCommentAndPublishEvent() {
            // Create initial comment
            IssueComment existing = new IssueComment();
            existing.setNativeId(TEST_COMMENT_ID);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            existing.setBody("Original body");
            existing.setHtmlUrl("https://github.com/test");
            existing.setCreatedAt(Instant.now());
            existing.setIssue(testIssue);
            commentRepository.save(existing);

            // Update with new body
            GitHubCommentDTO dto = createCommentDTO(TEST_COMMENT_ID, "Updated body");
            ProcessingContext context = createContext();

            IssueComment result = processor.process(dto, testIssue.getNumber(), context, CommentRead.UNCONFIRMED);

            assertNotNull(result);
            assertThat(result.getBody()).isEqualTo("Updated body");

            // Verify CommentUpdated event was published
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentUpdated.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertThat(event.comment().id()).isEqualTo(result.getId());
                        assertThat(event.changedFields()).contains("body");
                        assertThat(event.issueId()).isEqualTo(testIssue.getId());
                    });
        }

        @Test
        void shouldNotPublishEventWhenNothingChanges() {
            // Create initial comment with matching data
            IssueComment existing = new IssueComment();
            existing.setNativeId(TEST_COMMENT_ID);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            existing.setBody("Same body");
            existing.setHtmlUrl(
                    "https://github.com/" + TEST_REPO_FULL_NAME + "/issues/42#issuecomment-" + TEST_COMMENT_ID);
            existing.setAuthorAssociation(AuthorAssociation.OWNER);
            existing.setCreatedAt(Instant.now());
            existing.setIssue(testIssue);
            commentRepository.save(existing);

            // Process with same data
            GitHubCommentDTO dto = createCommentDTO(TEST_COMMENT_ID, "Same body");

            processor.process(dto, testIssue.getNumber(), createContext(), CommentRead.UNCONFIRMED);

            // No events should be published for unchanged data
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, testRepository.getId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentUpdated.class, testRepository.getId()))
                    .isEmpty();
        }
    }

    @Nested
    class ProcessWithParentCreation {

        private static final Long NEW_ISSUE_ID = 555555555L;
        private static final Long NEW_PR_ID = 666666666L;

        private GitHubIssueDTO createIssueDTOForNewIssue(Long issueId, boolean isPullRequest) {
            return new GitHubIssueDTO(
                    issueId,
                    issueId,
                    "node_id_" + issueId,
                    100,
                    "New Issue from Comment Webhook",
                    "Issue body",
                    "open",
                    null,
                    "https://github.com/" + TEST_REPO_FULL_NAME + "/issues/100",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false,
                    null,
                    Collections.emptyList(),
                    Collections.emptyList(),
                    null,
                    null,
                    null,
                    isPullRequest
                            ? new GitHubIssueDTO.PullRequestRef(
                                    "https://api.github.com/repos/test/pulls/100", "https://github.com/test/pull/100")
                            : null,
                    null // subIssuesSummary
                    );
        }

        private GitHubIssueDTO createIssueDTOForExistingIssue(Long issueId, int number) {
            return new GitHubIssueDTO(
                    issueId,
                    issueId,
                    "node_id_" + issueId,
                    number,
                    "Existing Issue from Comment Webhook",
                    "Issue body",
                    "open",
                    null,
                    "https://github.com/" + TEST_REPO_FULL_NAME + "/issues/" + number,
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false,
                    null,
                    Collections.emptyList(),
                    Collections.emptyList(),
                    null,
                    null,
                    null,
                    null,
                    null // subIssuesSummary
                    );
        }

        @Test
        void shouldKeepTheReplyMarkerFromTheWebhookBody() {
            String body = "Already running.\n"
                    + DeliveryKeys.replyMarker(
                            DeliveryKeys.key(DeliveryKeys.Kind.REPLY, testWorkspace.getId(), "webhook fixture"));
            var comment = createCommentDTO(TEST_COMMENT_ID, body);
            var pull = createIssueDTOForNewIssue(NEW_PR_ID, true);

            assertThat(processor.storeDelivery(comment, pull, createContext())).isEqualTo(body);
            assertThat(commentRepository.findByNativeIdAndProviderId(TEST_COMMENT_ID, githubProviderId()))
                    .hasValueSatisfying(stored -> assertThat(stored.getBody()).isEqualTo(body));
        }

        @Test
        void shouldCreateIssueStubWhenParentDoesNotExist() {
            GitHubCommentDTO commentDto = createCommentDTO(TEST_COMMENT_ID, "Comment on new issue");
            GitHubIssueDTO issueDto = createIssueDTOForNewIssue(NEW_ISSUE_ID, false);
            ProcessingContext context = createContext();

            // Verify issue does not exist
            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 100))
                    .isEmpty();

            IssueComment result = processor.processWithParentCreation(commentDto, issueDto, context);

            // Verify comment was created
            assertNotNull(result);
            assertThat(result.getNativeId()).isEqualTo(TEST_COMMENT_ID);
            assertThat(result.getBody()).isEqualTo("Comment on new issue");

            // Verify Issue stub was created
            Issue createdIssue = issueRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 100)
                    .orElseThrow();
            assertThat(createdIssue.getNativeId()).isEqualTo(NEW_ISSUE_ID);
            assertThat(createdIssue.getNativeState()).isEqualTo(issueDto.state());
            assertThat(createdIssue.getNativeStateObservedAt()).isNotNull();
            assertThat(createdIssue.getNumber()).isEqualTo(100);
            assertThat(createdIssue.getTitle()).isEqualTo("New Issue from Comment Webhook");
            assertThat(createdIssue.isPullRequest()).isFalse();

            // Verify comment is linked to the new issue
            assertNotNull(result.getIssue());
            assertThat(result.getIssue().getId()).isEqualTo(createdIssue.getId());
        }

        @Test
        void shouldStoreNoStubForAnIssueThatGitHubDeleted() {
            GitHubIssueDTO issueDto = createIssueDTOForNewIssue(NEW_ISSUE_ID, false);
            issueProcessor.processDeleted(issueDto, createContext());

            assertThat(processor.processWithParentCreation(
                            createCommentDTO(TEST_COMMENT_ID, "Written before the deletion"),
                            issueDto,
                            createContext()))
                    .isNull();

            assertThat(issueRepository.findByRepositoryIdAndNumber(testRepository.getId(), 100))
                    .isEmpty();
        }

        /** A stub names no erased person as assignee (#6188), in the session as in the database. */
        @Test
        void shouldAssignNoErasedPersonToAStub() {
            long nativeId = 961_880_201L;
            long erased = Objects.requireNonNull(jdbc.queryForObject(
                    "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                    Long.class,
                    nativeId,
                    githubProvider.getId(),
                    "erased-assignee"));
            jdbc.update(
                    "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                            + " VALUES (?,?,?,'','ERASED')",
                    UUID.randomUUID(),
                    githubProvider.getId(),
                    Long.toString(nativeId));
            GitHubIssueDTO issueDto = new GitHubIssueDTO(
                    NEW_ISSUE_ID,
                    NEW_ISSUE_ID,
                    "node_id_" + NEW_ISSUE_ID,
                    100,
                    "New Issue from Comment Webhook",
                    "Issue body",
                    "open",
                    null,
                    "https://github.com/" + TEST_REPO_FULL_NAME + "/issues/100",
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false,
                    null,
                    List.of(new GitHubUserDTO(
                            nativeId, nativeId, "erased-assignee", null, "https://github.com/erased", null, null)),
                    Collections.emptyList(),
                    null,
                    null,
                    null,
                    null,
                    null);

            Integer assigned = transactionTemplate.execute(status -> {
                IssueComment comment = Objects.requireNonNull(processor.processWithParentCreation(
                        createCommentDTO(TEST_COMMENT_ID, "Comment on new issue"), issueDto, createContext()));
                return Objects.requireNonNull(comment.getIssue()).getAssignees().size();
            });

            assertThat(assigned).as("the session's stub names no assignee").isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM issue_assignee WHERE user_id = ?", Long.class, erased))
                    .isZero();
        }

        @Test
        void shouldCreatePullRequestStubWhenParentIsPRAndDoesNotExist() {
            GitHubCommentDTO commentDto = createCommentDTO(TEST_COMMENT_ID, "Comment on new PR");
            GitHubIssueDTO issueDto = createIssueDTOForNewIssue(NEW_PR_ID, true);
            ProcessingContext context = createContext();

            // Verify PR does not exist
            assertThat(pullRequestRepository.findByRepositoryIdAndNumber(testRepository.getId(), 100))
                    .isEmpty();

            IssueComment result = processor.processWithParentCreation(commentDto, issueDto, context);

            // Verify comment was created
            assertNotNull(result);
            assertThat(result.getNativeId()).isEqualTo(TEST_COMMENT_ID);

            // Verify PullRequest stub was created (not Issue!)
            PullRequest createdPR = pullRequestRepository
                    .findByRepositoryIdAndNumber(testRepository.getId(), 100)
                    .orElseThrow();
            assertThat(createdPR.getNativeId()).isEqualTo(NEW_PR_ID);
            assertThat(createdPR.getNumber()).isEqualTo(100);
            assertThat(createdPR.getTitle()).isEqualTo("New Issue from Comment Webhook");
            assertThat(createdPR.isPullRequest()).isTrue();

            // Verify comment is linked to the new PR (via Issue base class)
            assertNotNull(result.getIssue());
            assertThat(result.getIssue().getId()).isEqualTo(createdPR.getId());
        }

        @Test
        void shouldUseExistingParentWhenItAlreadyExists() {
            GitHubCommentDTO commentDto = createCommentDTO(TEST_COMMENT_ID, "Comment on existing issue");
            // Use testIssue's number (42) so that findByRepositoryIdAndNumber finds the existing
            // issue
            GitHubIssueDTO issueDto = createIssueDTOForExistingIssue(testIssue.getNativeId(), testIssue.getNumber());
            ProcessingContext context = createContext();

            // Get initial issue count
            long initialCount = issueRepository.count();

            IssueComment result = processor.processWithParentCreation(commentDto, issueDto, context);

            // Verify comment was created
            assertNotNull(result);
            assertNotNull(result.getIssue());
            assertThat(result.getIssue().getId()).isEqualTo(testIssue.getId());

            // Verify no new issue was created
            assertThat(issueRepository.count()).isEqualTo(initialCount);
        }

        @Test
        void shouldUseTheStoredPullRequestForAWebhookBesideAnIssueSibling() {
            PullRequest pr = storedPullRequest(testRepository, 42, TEST_ISSUE_ID + 1);
            GitHubCommentDTO dto = createCommentDTO(TEST_COMMENT_ID, "Conversation");
            GitHubIssueDTO issueDto = createIssueDTOForExistingIssue(TEST_ISSUE_ID, 42);

            IssueComment comment =
                    Objects.requireNonNull(processor.processWithParentCreation(dto, issueDto, createContext()));

            assertThat(parentOf(comment)).isEqualTo(pr.getId());
            assertThat(reloaded(comment).getNativeId()).isEqualTo(TEST_COMMENT_ID);
            assertThat(issueRepository.findById(Objects.requireNonNull(testIssue.getId())))
                    .isPresent();
        }

        @Test
        void shouldHandleMissingIssueIdGracefully() {
            GitHubCommentDTO commentDto = createCommentDTO(TEST_COMMENT_ID, "Comment");
            GitHubIssueDTO issueDto = new GitHubIssueDTO(
                    null,
                    null,
                    null,
                    100,
                    "Title",
                    null,
                    "open",
                    null,
                    null,
                    0,
                    Instant.now(),
                    Instant.now(),
                    null,
                    false,
                    null,
                    Collections.emptyList(),
                    Collections.emptyList(),
                    null,
                    null,
                    null,
                    null,
                    null // subIssuesSummary
                    );
            ProcessingContext context = createContext();

            IssueComment result = processor.processWithParentCreation(commentDto, issueDto, context);

            assertThat(result).isNull();
        }
    }

    @Nested
    class DeleteMethod {

        @Test
        void shouldDeleteCommentAndPublishEvent() {
            // Create comment to delete
            IssueComment existing = new IssueComment();
            existing.setNativeId(TEST_COMMENT_ID);
            existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
            existing.setBody("To be deleted");
            existing.setHtmlUrl("https://github.com/test");
            existing.setCreatedAt(Instant.now());
            existing.setIssue(testIssue);
            commentRepository.save(existing);

            processor.delete(createCommentDTO(TEST_COMMENT_ID, "Deleted"), createContext());

            // Verify comment is deleted
            assertThat(commentRepository.findByNativeIdAndProviderId(TEST_COMMENT_ID, githubProviderId()))
                    .isEmpty();

            // Verify CommentDeleted event was published
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentDeleted.class, testRepository.getId()))
                    .hasSize(1)
                    .first()
                    .satisfies(event -> {
                        assertThat(event.commentId()).isEqualTo(TEST_COMMENT_ID);
                        assertThat(event.issueId()).isEqualTo(testIssue.getId());
                    });
        }

        @Test
        void shouldSyncBidirectionalRelationshipWhenDeleting() {
            transactionTemplate.executeWithoutResult(status -> {
                // Create comment with bidirectional relationship set up
                IssueComment existing = new IssueComment();
                existing.setNativeId(TEST_COMMENT_ID);
                existing.setProviderId(Objects.requireNonNull(githubProvider.getId()));
                existing.setBody("Comment to test bidirectional sync");
                existing.setHtmlUrl("https://github.com/test");
                existing.setCreatedAt(Instant.now());
                existing.setIssue(testIssue);
                commentRepository.save(existing);

                // Load the issue and initialize its comments collection (simulates
                // real-world scenario where parent is in persistence context)
                Issue loadedIssue = issueRepository.findById(testIssue.getId()).orElseThrow();
                Hibernate.initialize(loadedIssue.getComments());

                // Delete should work without TransientObjectException
                // because the processor syncs bidirectional relationship
                assertThatCode(() -> processor.delete(createCommentDTO(TEST_COMMENT_ID, "Deleted"), createContext()))
                        .doesNotThrowAnyException();

                // Verify comment is deleted
                assertThat(commentRepository.findByNativeIdAndProviderId(TEST_COMMENT_ID, githubProviderId()))
                        .isEmpty();
            });
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldNotStoreADeletedItemAgain(boolean storedBefore) {
            GitHubCommentDTO dto = createCommentDTO(TEST_COMMENT_ID, "Deleted on GitHub");
            if (storedBefore)
                assertThat(processor.process(dto, 42, createContext(), CommentRead.UNCONFIRMED))
                        .isNotNull();
            processor.delete(dto, createContext());
            eventListener.clear();

            assertThat(processor.process(dto, 42, createContext(), CommentRead.UNCONFIRMED))
                    .isNull();

            assertThat(commentRepository.findByNativeIdAndProviderId(TEST_COMMENT_ID, githubProviderId()))
                    .isEmpty();
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, testRepository.getId()))
                    .isEmpty();
            assertThat(processor.process(
                            createCommentDTO(TEST_COMMENT_ID + 1, "Still there"),
                            42,
                            createContext(),
                            CommentRead.UNCONFIRMED))
                    .isNotNull();
        }

        @Test
        void shouldDeleteTheCommentThatASyncStoresAtTheSameTime() {
            CompletableFuture<Void> deletion = transactionTemplate.execute(status -> {
                processor.process(
                        createCommentDTO(TEST_COMMENT_ID, "Read before the deletion"),
                        42,
                        createContext(),
                        CommentRead.UNCONFIRMED);
                var waiting = CompletableFuture.runAsync(
                        () -> processor.delete(createCommentDTO(TEST_COMMENT_ID, "Deleted"), createContext()));
                awaitSessionThatWaitsForThisOne();
                return waiting;
            });
            Objects.requireNonNull(deletion).join();

            assertThat(commentRepository.findByNativeIdAndProviderId(TEST_COMMENT_ID, githubProviderId()))
                    .isEmpty();
        }

        @Test
        void shouldNotStoreTheCommentThatAnEventDeletesAtTheSameTime() {
            CompletableFuture<Boolean> skipped = transactionTemplate.execute(status -> {
                processor.delete(createCommentDTO(TEST_COMMENT_ID, "Deleted"), createContext());
                var waiting = CompletableFuture.supplyAsync(() -> processor.process(
                                createCommentDTO(TEST_COMMENT_ID, "Read before the deletion"),
                                42,
                                createContext(),
                                CommentRead.UNCONFIRMED)
                        == null);
                awaitSessionThatWaitsForThisOne();
                return waiting;
            });

            assertThat(Objects.requireNonNull(skipped).join()).isTrue();
            assertThat(commentRepository.findByNativeIdAndProviderId(TEST_COMMENT_ID, githubProviderId()))
                    .isEmpty();
        }

        private void awaitSessionThatWaitsForThisOne() {
            Integer holder = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
            await().atMost(Duration.ofSeconds(10))
                    .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class,
                            holder)));
        }

        @Test
        void shouldHandleNullCommentId() {
            processor.delete(createCommentDTO(null, "Deleted"), createContext());

            assertThat(eventListener.inRepository(ScmDomainEvent.CommentDeleted.class, testRepository.getId()))
                    .isEmpty();
        }

        @Test
        void shouldHandleNonExistentComment() {
            processor.delete(createCommentDTO(999999L, "Deleted"), createContext());

            // No event should be published for non-existent comment
            assertThat(eventListener.inRepository(ScmDomainEvent.CommentDeleted.class, testRepository.getId()))
                    .isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCommitRemainingCommentsAcrossPagesOfARepositoryFromAnEarlierTransaction(boolean missingNode) {
        Repository detachedRepository = Objects.requireNonNull(transactionTemplate.execute(
                status -> repositoryRepository.findById(testRepository.getId()).orElseThrow()));
        assertThat(detachedRepository.getProviderId()).isEqualTo(githubProviderId());
        Issue detachedIssue = new Issue();
        detachedIssue.setId(testIssue.getId());
        detachedIssue.setNumber(testIssue.getNumber());
        detachedIssue.setRepository(detachedRepository);

        String body = "Already running.\n"
                + DeliveryKeys.replyMarker(
                        DeliveryKeys.key(DeliveryKeys.Kind.REPLY, testWorkspace.getId(), "sync fixture"));
        var cursors = new ArrayList<@Nullable String>();
        var reads = GitHubRepositoryPagesFixture.reads((grant, document, args, waiter) -> {
            assertThat(document).isEqualTo("GetIssueComments");
            cursors.add(args.text().get("after"));
            return commentPage("issue", TEST_COMMENT_ID + cursors.size(), cursors.size() == 1, missingNode, body);
        });
        var service = new GitHubIssueCommentSyncService(
                processor, repositoryRepository, SourceWritesFixture.over(transactionTemplate), reads);

        var result = transactionTemplate.execute(status -> service.syncIssueComments(
                GitHubRepositoryPagesFixture.grant(testWorkspace.getId()), detachedIssue, "embedded-page"));

        assertThat(cursors).containsExactly("embedded-page", "next-page");
        assertThat(result).isEqualTo(SyncResult.completed(2));
        for (long nativeId : List.of(TEST_COMMENT_ID + 1, TEST_COMMENT_ID + 2)) {
            assertThat(commentRepository.findByNativeIdAndProviderId(nativeId, githubProviderId()))
                    .hasValueSatisfying(comment -> {
                        Issue parent = comment.getIssue();
                        assertNotNull(parent);
                        assertThat(parent.getId()).isEqualTo(testIssue.getId());
                        assertThat(comment.getBody()).isEqualTo(body);
                    });
        }
        assertThat(eventListener.inRepository(ScmDomainEvent.CommentCreated.class, testRepository.getId()))
                .hasSize(2);
    }

    @ParameterizedTest
    @CsvSource({
        "issue,issue,NOT_FOUND,true",
        "pullRequest,pullRequest,NOT_FOUND,false",
        "issue,pullRequest,NOT_FOUND,false",
        "pullRequest,pullRequest,FORBIDDEN,false",
        "issue,issue,none,false"
    })
    void shouldFinishOnlyWhenTheIssueDisappears(
            String parent, String errorParent, String type, boolean complete, @Autowired ApplicationContext context) {
        Issue item = parent.equals("issue") ? testIssue : storedPullRequest(testRepository, 43, TEST_ISSUE_ID + 1);
        long id = TEST_COMMENT_ID + 1;
        var first = commentPage(parent, id, true, false, "Already read").text();
        var last = type.equals("none") ? "{\"data\":null}" : """
                {"data":null,"errors":[{"message":"Unavailable","path":["repository","%s"],"extensions":{"type":"%s"}}]}
                """.formatted(errorParent, type);
        var client = mock(HttpGraphQlClient.class);
        var request = mock(RequestSpec.class);
        when(client.document(anyString())).thenReturn(request);
        when(request.variables(anyMap())).thenReturn(request);
        when(request.execute())
                .thenReturn(Mono.just(GitHubGraphQlTestResponses.decode("{\"data\":" + first + "}")))
                .thenReturn(Mono.just(GitHubGraphQlTestResponses.decode(last)));
        var service = new GitHubIssueCommentSyncService(
                processor,
                repositoryRepository,
                SourceWritesFixture.over(transactionTemplate),
                GitHubRepositoryPagesFixture.over(context, client));

        var result = item instanceof PullRequest pull
                ? service.syncRemainingComments(testWorkspace.getId(), pull, "embedded", true)
                : service.syncIssueComments(
                        GitHubRepositoryPagesFixture.grant(testWorkspace.getId()), item, "embedded");

        verify(request, times(2)).execute();
        assertThat(result).isEqualTo(complete ? SyncResult.completed(1) : SyncResult.completedWithWarnings(1));
        assertThat(commentRepository.findByNativeIdAndProviderId(id, githubProviderId()))
                .hasValueSatisfying(comment -> {
                    assertThat(Objects.requireNonNull(comment.getIssue()).getId())
                            .isEqualTo(item.getId());
                    assertThat(comment.getBody()).isEqualTo("Already read");
                });
    }

    private GitHubContent.Data commentPage(
            String parent, long nativeId, boolean hasNext, boolean missingNode, String body) {
        String prefix = hasNext && missingNode ? "null," : "";
        return new GitHubContent.Data(
                """
                {"repository":{"%7$s":{"comments":{"nodes":[%4$s{"id":"IC_%1$d","fullDatabaseId":"%1$d",
                "url":"https://github.com/%2$s/issues/42#issuecomment-%1$d","body":%6$s,
                "createdAt":"2026-10-17T12:00:00Z","updatedAt":"2026-10-17T12:00:00Z"}],"totalCount":%5$d,
                "pageInfo":{"hasNextPage":%3$b,"endCursor":"next-page"}}}}}
                """.formatted(
                                nativeId,
                                TEST_REPO_FULL_NAME,
                                hasNext,
                                prefix,
                                missingNode ? 3 : 2,
                                JsonMapper.builder().build().writeValueAsString(body),
                                parent),
                List.of());
    }

    private Long githubProviderId() {
        Long id = githubProvider.getId();
        assertNotNull(id);
        return id;
    }
}
