package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmReviewFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.reviews.triggers.events.BotCommandReceivedEvent;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RefusedPublication;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubIssueCommentEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubIssueCommentEventHandler handler;

    @Autowired
    private IssueCommentRepository commentRepository;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private SharedEventRecorder events;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private long workspaceId;
    private Repository testRepository;
    private Issue testIssue = new Issue();
    private IdentityProvider gitProvider;

    @BeforeEach
    void setUp(@Autowired ConnectionRepository connections) {
        databaseTestUtils.cleanDatabase();
        setupTestData(connections);
    }

    private void setupTestData(ConnectionRepository connections) {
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
        org.setHtmlUrl("https://github.com/HephaestusTest");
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
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, 7312347L);
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
    }

    private void createTestIssue(Long issueId, int number) {
        testIssue = new Issue();
        testIssue.setNativeId(issueId);
        testIssue.setNumber(number);
        testIssue.setTitle("Test Issue");
        testIssue.setState(GitHubWork.State.OPEN);
        testIssue.setRepository(testRepository);
        testIssue.setCreatedAt(Instant.now());
        testIssue.setUpdatedAt(Instant.now());
        testIssue.setServerId(Objects.requireNonNull(gitProvider.getId()));
        testIssue = issueRepository.save(testIssue);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("repository.issue_comment");
    }

    @Test
    void shouldCreateCommentOnCreatedEvent() throws Exception {
        GitHubIssueCommentEventDTO event = loadPayload("issue_comment.created");

        // Create the issue that the comment belongs to
        createTestIssue(required(event.issue().getDatabaseId()), event.issue().number());

        // Verify comment doesn't exist initially
        assertThat(commentRepository.findByNativeIdAndServerId(
                        required(event.comment().id()), gitServerId()))
                .isEmpty();

        handleIn(workspaceId, handler, event);

        assertThat(commentRepository.findByNativeIdAndServerId(
                        required(event.comment().id()), gitServerId()))
                .isPresent()
                .get()
                .satisfies(comment -> {
                    assertThat(comment.getNativeId())
                            .isEqualTo(required(event.comment().id()));
                    assertThat(comment.getBody()).isEqualTo(event.comment().body());
                    assertThat(comment.getHtmlUrl()).isEqualTo(event.comment().htmlUrl());
                });
    }

    @Test
    void shouldUpdateCommentOnEditedEvent() throws Exception {
        // Given - first create the comment
        GitHubIssueCommentEventDTO createEvent = loadPayload("issue_comment.created");
        createTestIssue(
                required(createEvent.issue().getDatabaseId()),
                createEvent.issue().number());
        handleIn(workspaceId, handler, createEvent);

        // Load edited event
        GitHubIssueCommentEventDTO editEvent = loadPayload("issue_comment.edited");

        handleIn(workspaceId, handler, editEvent);

        assertThat(commentRepository.findByNativeIdAndServerId(
                        required(editEvent.comment().id()), gitServerId()))
                .isPresent()
                .get()
                .satisfies(comment -> {
                    assertThat(comment.getBody()).isEqualTo(editEvent.comment().body());
                });
    }

    @Test
    void shouldKeepTheEditedCommentWhenTheCreatedDeliveryIsReplayed() throws Exception {
        GitHubIssueCommentEventDTO createEvent = loadPayload("issue_comment.created");
        createTestIssue(
                required(createEvent.issue().getDatabaseId()),
                createEvent.issue().number());
        handleIn(workspaceId, handler, createEvent);
        GitHubIssueCommentEventDTO editEvent = loadPayload("issue_comment.edited");
        handleIn(workspaceId, handler, editEvent);

        handleIn(workspaceId, handler, loadPayload("issue_comment.created"));

        assertThat(commentRepository.findByNativeIdAndServerId(
                        required(editEvent.comment().id()), gitServerId()))
                .get()
                .satisfies(comment -> {
                    assertThat(comment.getBody()).isEqualTo(editEvent.comment().body());
                    assertThat(comment.getUpdatedAt())
                            .isEqualTo(editEvent.comment().updatedAt());
                });
    }

    @Test
    void shouldDeleteCommentOnDeletedEvent(@Autowired ApplicationContext context) throws Exception {
        // Given - first create the comment
        var created = json("issue_comment.created");
        ((ObjectNode) created.path("comment").path("user")).put("type", "Bot").put("login", "hephaestus[bot]");
        var createEvent = objectMapper.treeToValue(created, GitHubIssueCommentEventDTO.class);
        createTestIssue(
                required(createEvent.issue().getDatabaseId()),
                createEvent.issue().number());
        handleIn(workspaceId, handler, createEvent);

        // Verify it exists
        assertThat(commentRepository.findByNativeIdAndServerId(
                        required(createEvent.comment().id()), gitServerId()))
                .isPresent();

        // Load deleted event
        GitHubIssueCommentEventDTO deleteEvent = loadPayload("issue_comment.deleted");

        var author = ScmReviewFixtures.author(context, gitProvider);
        testIssue.setAuthor(author);
        var place = new StoredWorkFixtures.Place(
                true,
                testRepository.getId(),
                gitServerId(),
                testRepository.getNativeId(),
                testRepository.getNameWithOwner(),
                testRepository.getHtmlUrl());
        StoredWorkFixtures.connect(
                PostgreSQLTestContainer.ownerJdbc(), workspaceId, WorkspaceTestFixtures.sourceId(workspaceId), place);
        var shared = ScmReviewFixtures.deliveredToBoth(
                context,
                workspaceId,
                place,
                new ScmReviewFixtures.Work(
                        testIssue.getId(),
                        testIssue.getRepository().getId(),
                        author,
                        testIssue.getTitle(),
                        testIssue.getBody()),
                "issue:" + deleteEvent.comment().id(),
                "issue:" + (required(deleteEvent.comment().id()) + 1));
        handleIn(workspaceId, handler, deleteEvent);
        shared.assertTakenBack(true, false);
        handleIn(shared.second(), handler, deleteEvent);
        shared.assertTakenBack(true, true);
        assertThat(events.inRepository(ScmDomainEvent.CommentDeleted.class, testRepository.getId()))
                .extracting(ScmDomainEvent.CommentDeleted::providerCommentId)
                .containsExactly(
                        deleteEvent.comment().nodeId(), deleteEvent.comment().nodeId());

        assertThat(commentRepository.findByNativeIdAndServerId(
                        required(deleteEvent.comment().id()), gitServerId()))
                .isEmpty();
    }

    /** GitHub does not order its deliveries, so the new comment can arrive after its edit or its deletion. */
    @ParameterizedTest
    @CsvSource({"none, 1", "edited, 0", "deleted, 0"})
    void shouldAskForAReviewOnlyWhileTheCommentIsStillTheCommand(String earlierDelivery, int reviews) throws Exception {
        String created = "issue_comment.created.pull-request";
        var pull = createTestPullRequest(loadPayload(created).issue().number());
        long source = importPullRequest(pull);
        if (!"none".equals(earlierDelivery)) {
            var earlier = json(created);
            earlier.put("action", earlierDelivery);
            var comment = (ObjectNode) earlier.get("comment");
            comment.put("body", "Never mind");
            comment.put("updated_at", "2025-10-28T21:46:30Z");
            deliver(source, earlier);
        }
        var command = json(created);
        ((ObjectNode) command.get("comment")).put("body", "/hephaestus review");

        deliver(source, command);

        assertThat(events.of(BotCommandReceivedEvent.class, BotCommandReceivedEvent::workspaceId, workspaceId))
                .hasSize(reviews);
    }

    @ParameterizedTest
    @CsvSource({"231938035, 0", "231938036, 1"})
    void shouldIgnoreTheReviewCommandOfAnErasedPersonOnly(String erasedPerson, int reviews) throws Exception {
        jdbc.update(
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                gitServerId(),
                erasedPerson);
        var command = json("issue_comment.created.pull-request");
        ((ObjectNode) command.get("comment")).put("body", "/hephaestus review");
        var pull = createTestPullRequest(1);
        long source = importPullRequest(pull);

        deliver(source, command);

        assertThat(events.of(BotCommandReceivedEvent.class, BotCommandReceivedEvent::workspaceId, workspaceId))
                .hasSize(reviews);
    }

    @Test
    void shouldStoreTheCommentAndItsCommandTogetherWhenTheFirstAttemptFailsAtTheCommand() throws Exception {
        var command = json("issue_comment.created.pull-request");
        ((ObjectNode) command.get("comment")).put("body", "/hephaestus review");
        long source = importPullRequest(createTestPullRequest(1));
        long commentId = command.get("comment").get("id").asLong();

        try (var _ = new RefusedPublication(BotCommandReceivedEvent.class)) {
            assertThatThrownBy(() -> deliver(source, command)).hasStackTraceContaining("refused by a test");
        }
        assertThat(commentRepository.findByNativeIdAndServerId(commentId, gitServerId()))
                .isEmpty();
        assertThat(commands()).isEmpty();

        deliver(source, command);

        assertThat(commentRepository.findByNativeIdAndServerId(commentId, gitServerId()))
                .isPresent();
        assertThat(commands()).hasSize(1);
    }

    private List<BotCommandReceivedEvent> commands() {
        return events.of(BotCommandReceivedEvent.class, BotCommandReceivedEvent::workspaceId, workspaceId);
    }

    private long importPullRequest(PullRequest pull) {
        long source = WorkspaceTestFixtures.sourceId(workspaceId);
        var repository = StoredWorkFixtures.selectPlace(workspaceId, source, testRepository.getId());
        StoredWorkFixtures.selectWork(workspaceId, repository.itemId(), pull.getId());
        return source;
    }

    private void deliver(long source, ObjectNode payload) {
        TestEventAttempt.handleIn(
                workspaceId,
                source,
                handler,
                objectMapper.treeToValue(payload, GitHubIssueCommentEventDTO.class),
                new TestEventAttempt(Instant.now(), transactions, false));
    }

    private PullRequest createTestPullRequest(int number) {
        var pull = new PullRequest();
        pull.setNativeId(2956850041L);
        pull.setNumber(number);
        pull.setTitle("Test pull request");
        pull.setState(GitHubWork.State.OPEN);
        pull.setRepository(testRepository);
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setServerId(gitServerId());
        return pullRequestRepository.save(pull);
    }

    private ObjectNode json(String filename) throws IOException {
        return (ObjectNode) objectMapper.readTree(
                new ClassPathResource("integrations/github/" + filename + ".json").getContentAsByteArray());
    }

    private GitHubIssueCommentEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("integrations/github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubIssueCommentEventDTO.class);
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
