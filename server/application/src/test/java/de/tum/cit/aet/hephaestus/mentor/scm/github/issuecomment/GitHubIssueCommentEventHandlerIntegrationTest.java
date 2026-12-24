package de.tum.cit.aet.hephaestus.mentor.scm.github.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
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

    @OwnSpy
    private IdentityProviderLookup identityProviders;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private Repository testRepository;
    private Issue testIssue = new Issue();
    private IdentityProvider gitProvider;
    private long workspaceId;

    @BeforeEach
    void setUp() {
        setupTestData();
    }

    private void setupTestData() {
        gitProvider = IdentityProviderFixtures.ownGitHub(gitProviderRepository, identityProviders);

        // Create organization
        Organization org = new Organization();
        org.setNativeId(Unique.id());
        org.setLogin("HephaestusTest");
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setName("Hephaestus Test");
        org.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        org.setHtmlUrl("https://github.com/HephaestusTest");
        org.setProviderId(Objects.requireNonNull(gitProvider.getId()));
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
        testRepository.setPushedAt(Instant.now());
        testRepository.setOrganization(org);
        testRepository.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testRepository = repositoryRepository.save(testRepository);

        // Create workspace
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(Unique.name("hephaestus-test"));
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setOrganizationId(org.getId());
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceId = workspaceRepository.save(workspace).getId();
    }

    /** As the inbox handles an event: it knows the workspace, and no login has to name it. */
    @Override
    protected <T> void handle(ProviderEventHandler<T> handler, T payload, Instant receivedAt) {
        new IntegrationDispatchScope(workspaceId).call(() -> {
            super.handle(handler, payload, receivedAt);
            return null;
        });
    }

    private void createTestIssue(Long issueId, int number) {
        testIssue = new Issue();
        testIssue.setNativeId(issueId);
        testIssue.setNumber(number);
        testIssue.setTitle("Test Issue");
        testIssue.setState(Issue.State.OPEN);
        testIssue.setRepository(testRepository);
        testIssue.setCreatedAt(Instant.now());
        testIssue.setUpdatedAt(Instant.now());
        testIssue.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        testIssue = issueRepository.save(testIssue);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.key().eventType()).isEqualTo("repository.issue_comment");
    }

    @Test
    void shouldCreateCommentOnCreatedEvent() throws Exception {
        GitHubIssueCommentEventDTO event = loadPayload("issue_comment.created");

        // Create the issue that the comment belongs to
        createTestIssue(required(event.issue().getDatabaseId()), event.issue().number());

        // Verify comment doesn't exist initially
        assertThat(commentRepository.findByNativeIdAndProviderId(
                        required(event.comment().id()), gitProviderId()))
                .isEmpty();

        handle(handler, event);

        assertThat(commentRepository.findByNativeIdAndProviderId(
                        required(event.comment().id()), gitProviderId()))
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
        handle(handler, createEvent);

        // Load edited event
        GitHubIssueCommentEventDTO editEvent = loadPayload("issue_comment.edited");

        handle(handler, editEvent);

        assertThat(commentRepository.findByNativeIdAndProviderId(
                        required(editEvent.comment().id()), gitProviderId()))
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
        handle(handler, createEvent);
        GitHubIssueCommentEventDTO editEvent = loadPayload("issue_comment.edited");
        handle(handler, editEvent);

        handle(handler, loadPayload("issue_comment.created"));

        assertThat(commentRepository.findByNativeIdAndProviderId(
                        required(editEvent.comment().id()), gitProviderId()))
                .get()
                .satisfies(comment -> {
                    assertThat(comment.getBody()).isEqualTo(editEvent.comment().body());
                    assertThat(comment.getUpdatedAt())
                            .isEqualTo(editEvent.comment().updatedAt());
                });
    }

    @Test
    void shouldDeleteCommentOnDeletedEvent() throws Exception {
        // Given - first create the comment
        GitHubIssueCommentEventDTO createEvent = loadPayload("issue_comment.created");
        createTestIssue(
                required(createEvent.issue().getDatabaseId()),
                createEvent.issue().number());
        handle(handler, createEvent);

        // Verify it exists
        assertThat(commentRepository.findByNativeIdAndProviderId(
                        required(createEvent.comment().id()), gitProviderId()))
                .isPresent();

        // Load deleted event
        GitHubIssueCommentEventDTO deleteEvent = loadPayload("issue_comment.deleted");

        handle(handler, deleteEvent);

        assertThat(commentRepository.findByNativeIdAndProviderId(
                        required(deleteEvent.comment().id()), gitProviderId()))
                .isEmpty();
    }

    private GitHubIssueCommentEventDTO loadPayload(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("github/" + filename + ".json");
        String json = resource.getContentAsString(StandardCharsets.UTF_8);
        return objectMapper.readValue(json, GitHubIssueCommentEventDTO.class);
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
