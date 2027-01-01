package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestResponses;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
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
    private TransactionTemplate transactionTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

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
        org.setServerId(Objects.requireNonNull(githubProvider.getId()));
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
        testRepository.setOrganization(org);
        testRepository.setServerId(Objects.requireNonNull(githubProvider.getId()));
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
        testIssue.setServerId(Objects.requireNonNull(githubProvider.getId()));
        testIssue.setNumber(42);
        testIssue.setTitle("Test Issue");
        testIssue.setState(GitHubWork.State.OPEN);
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
                Instant.now().truncatedTo(ChronoUnit.SECONDS),
                Instant.now().truncatedTo(ChronoUnit.SECONDS));
    }

    private <T extends GitHubWork> T stored(T work, Repository repository, int number, long nativeId) {
        work.setNativeId(nativeId);
        work.setServerId(repository.getServerId());
        work.setNumber(number);
        work.setTitle("Work " + number);
        work.setState(GitHubWork.State.OPEN);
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
            existing.setServerId(Objects.requireNonNull(githubProvider.getId()));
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
            existing.setServerId(Objects.requireNonNull(githubProvider.getId()));
            existing.setBody("Same body");
            existing.setHtmlUrl(
                    "https://github.com/" + TEST_REPO_FULL_NAME + "/issues/42#issuecomment-" + TEST_COMMENT_ID);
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

        @Test
        void shouldKeepTheReplyMarkerFromTheWebhookBody() {
            String body = "Already running.\n"
                    + DeliveryKeys.replyMarker(
                            DeliveryKeys.key(DeliveryKeys.Kind.REPLY, testWorkspace.getId(), "webhook fixture"));
            var comment = createCommentDTO(TEST_COMMENT_ID, body);
            var pull = createIssueDTOForNewIssue(NEW_PR_ID, true);

            assertThat(processor.storeDelivery(comment, pull, createContext())).isEqualTo(body);
            assertThat(commentRepository.findByNativeIdAndServerId(TEST_COMMENT_ID, githubServerId()))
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
                    "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                    Long.class,
                    nativeId,
                    githubProvider.getId(),
                    "erased-assignee"));
            jdbc.update(
                    "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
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
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM github.issue_assignee WHERE user_id = ?", Long.class, erased))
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
            // The webhook of a comment carries the id of the issue, not of the pull request.
            assertThat(createdPR.getNativeId()).isNull();
            assertThat(createdPR.getNumber()).isEqualTo(100);
            assertThat(createdPR.getTitle()).isEqualTo("New Issue from Comment Webhook");
            assertThat(createdPR.isPullRequest()).isTrue();

            assertThat(result.getWork().getId()).isEqualTo(createdPR.getId());
        }

        @Test
        void shouldUseExistingParentWhenItAlreadyExists() {
            GitHubCommentDTO commentDto = createCommentDTO(TEST_COMMENT_ID, "Comment on existing issue");
            // Use testIssue's number (42) so that findByRepositoryIdAndNumber finds the existing
            // issue
            GitHubIssueDTO issueDto = createIssueDTOForExistingIssue(
                    Objects.requireNonNull(testIssue.getNativeId()), testIssue.getNumber());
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
            existing.setServerId(Objects.requireNonNull(githubProvider.getId()));
            existing.setBody("To be deleted");
            existing.setHtmlUrl("https://github.com/test");
            existing.setCreatedAt(Instant.now());
            existing.setIssue(testIssue);
            commentRepository.save(existing);

            processor.delete(
                    createCommentDTO(TEST_COMMENT_ID, "Deleted"),
                    createIssueDTOForExistingIssue(TEST_ISSUE_ID, 42),
                    createContext());

            // Verify comment is deleted
            assertThat(commentRepository.findByNativeIdAndServerId(TEST_COMMENT_ID, githubServerId()))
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

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldNotStoreADeletedItemAgain(boolean storedBefore) {
            GitHubCommentDTO dto = createCommentDTO(TEST_COMMENT_ID, "Deleted on GitHub");
            if (storedBefore)
                assertThat(processor.process(dto, 42, createContext(), CommentRead.UNCONFIRMED))
                        .isNotNull();
            processor.delete(dto, createIssueDTOForExistingIssue(TEST_ISSUE_ID, 42), createContext());
            eventListener.clear();

            assertThat(processor.process(dto, 42, createContext(), CommentRead.UNCONFIRMED))
                    .isNull();

            assertThat(commentRepository.findByNativeIdAndServerId(TEST_COMMENT_ID, githubServerId()))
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
                var waiting = CompletableFuture.runAsync(OrganizationJobs.capture(() -> processor.delete(
                        createCommentDTO(TEST_COMMENT_ID, "Deleted"),
                        createIssueDTOForExistingIssue(TEST_ISSUE_ID, 42),
                        createContext())));
                awaitSessionThatWaitsForThisOne();
                return waiting;
            });
            Objects.requireNonNull(deletion).join();

            assertThat(commentRepository.findByNativeIdAndServerId(TEST_COMMENT_ID, githubServerId()))
                    .isEmpty();
        }

        @Test
        void shouldNotStoreTheCommentThatAnEventDeletesAtTheSameTime() {
            CompletableFuture<Boolean> skipped = transactionTemplate.execute(status -> {
                processor.delete(
                        createCommentDTO(TEST_COMMENT_ID, "Deleted"),
                        createIssueDTOForExistingIssue(TEST_ISSUE_ID, 42),
                        createContext());
                var waiting = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> processor.process(
                                createCommentDTO(TEST_COMMENT_ID, "Read before the deletion"),
                                42,
                                createContext(),
                                CommentRead.UNCONFIRMED)
                        == null));
                awaitSessionThatWaitsForThisOne();
                return waiting;
            });

            assertThat(Objects.requireNonNull(skipped).join()).isTrue();
            assertThat(commentRepository.findByNativeIdAndServerId(TEST_COMMENT_ID, githubServerId()))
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
            processor.delete(
                    createCommentDTO(null, "Deleted"),
                    createIssueDTOForExistingIssue(TEST_ISSUE_ID, 42),
                    createContext());

            assertThat(eventListener.inRepository(ScmDomainEvent.CommentDeleted.class, testRepository.getId()))
                    .isEmpty();
        }

        @Test
        void shouldNotifyWhenAnotherWorkspaceAlreadyRemovedTheComment() {
            processor.delete(
                    createCommentDTO(999999L, "Deleted"),
                    createIssueDTOForExistingIssue(TEST_ISSUE_ID, 42),
                    createContext());

            assertThat(eventListener.inRepository(ScmDomainEvent.CommentDeleted.class, testRepository.getId()))
                    .extracting(ScmDomainEvent.CommentDeleted::issueId)
                    .containsExactly(testIssue.getId());
        }

        @Test
        void shouldIgnoreAnIssueNumberNowHeldByAnotherIssue() {
            processor.delete(
                    createCommentDTO(999999L, "Deleted"),
                    createIssueDTOForExistingIssue(TEST_ISSUE_ID + 1, 42),
                    createContext());

            assertThat(eventListener.inRepository(ScmDomainEvent.CommentDeleted.class, testRepository.getId()))
                    .isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCommitRemainingCommentsAcrossPagesOfARepositoryFromAnEarlierTransaction(boolean missingNode) {
        Repository detachedRepository = Objects.requireNonNull(transactionTemplate.execute(
                status -> repositoryRepository.findById(testRepository.getId()).orElseThrow()));
        assertThat(detachedRepository.getServerId()).isEqualTo(githubServerId());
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
            assertThat(commentRepository.findByNativeIdAndServerId(nativeId, githubServerId()))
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
        GitHubWork item = parent.equals("issue") ? testIssue : storedPullRequest(testRepository, 43, TEST_ISSUE_ID + 1);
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
                        GitHubRepositoryPagesFixture.grant(testWorkspace.getId()), testIssue, "embedded");

        verify(request, times(2)).execute();
        assertThat(result).isEqualTo(complete ? SyncResult.completed(1) : SyncResult.completedWithWarnings(1));
        assertThat(commentRepository.findByNativeIdAndServerId(id, githubServerId()))
                .hasValueSatisfying(comment -> {
                    assertThat(comment.getWork().getId()).isEqualTo(item.getId());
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

    private Long githubServerId() {
        Long id = githubProvider.getId();
        assertNotNull(id);
        return id;
    }
}
