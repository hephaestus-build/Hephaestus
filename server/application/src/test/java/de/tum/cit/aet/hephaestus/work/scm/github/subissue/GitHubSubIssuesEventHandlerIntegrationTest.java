package de.tum.cit.aet.hephaestus.work.scm.github.subissue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.subissue.dto.GitHubSubIssuesEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubSubIssuesEventHandlerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubSubIssuesEventHandler handler;

    @Autowired
    private IssueRepository issueRepository;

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
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    // An event fails on a locked monitor of its repository's name, also when the workspace of another test has it.
    private final String login = Unique.name("HephaestusTest");
    private IdentityProvider gitProvider;
    private Repository testRepository;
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
        workspaceId = Objects.requireNonNull(workspaceRepository.save(workspace).getId());
    }

    private Issue createTestIssue(Long issueId, int number, String title) {
        Issue issue = new Issue();
        issue.setNativeId(issueId);
        issue.setProviderId(Objects.requireNonNull(gitProvider.getId()));
        issue.setNumber(number);
        issue.setTitle(title);
        issue.setState(Issue.State.OPEN);
        issue.setRepository(testRepository);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        return issueRepository.save(issue);
    }

    @Test
    void shouldHandleSubIssueAddedEvent() throws Exception {
        GitHubSubIssuesEventDTO event = loadPayload("sub_issues.sub_issue_added");

        // Create parent issue
        createTestIssue(
                required(event.parentIssue().getDatabaseId()),
                event.parentIssue().number(),
                "Parent Issue");

        handle(handler, event);

        Issue parent = issueRepository
                .findByRepositoryIdAndNumber(
                        testRepository.getId(), event.parentIssue().number())
                .orElseThrow();
        Issue child = issueRepository
                .findByRepositoryIdAndNumber(
                        testRepository.getId(), event.subIssue().number())
                .orElseThrow();
        assertThat(child.getParentIssue()).isNotNull();
        assertThat(child.getParentIssue().getId()).isEqualTo(parent.getId());
        assertThat(parent.getSubIssuesTotal()).isEqualTo(1);
        assertThat(parent.getSubIssuesCompleted()).isEqualTo(0);
        assertThat(parent.getSubIssuesPercentCompleted()).isEqualTo(0);
        var summary = required(event.parentIssue().subIssuesSummary());
        var workspace = monitoredWorkspace();
        assertThat(parentOccasions(workspace, parent)).isEmpty();
        ObjectNode withoutSummary = (ObjectNode) objectMapper.readTree(json("sub_issues.sub_issue_added"));
        ((ObjectNode) withoutSummary.required("parent_issue")).remove("sub_issues_summary");
        var noSummary = objectMapper.treeToValue(withoutSummary, GitHubSubIssuesEventDTO.class);
        assertThat(noSummary.parentIssue().subIssuesSummary()).isNull();

        handle(handler, noSummary);

        var retained = issueRepository.findById(parent.getId()).orElseThrow();
        assertThat(retained.getSubIssuesTotal()).isEqualTo(summary.total());
        assertThat(retained.getSubIssuesCompleted()).isEqualTo(summary.completed());
        assertThat(retained.getSubIssuesPercentCompleted()).isEqualTo(summary.percentCompleted());
        assertThat(required(issueRepository
                                .findById(child.getId())
                                .orElseThrow()
                                .getParentIssue())
                        .getId())
                .isEqualTo(parent.getId());
        assertThat(parentOccasions(workspace, retained)).isEmpty();

        // A genuine relationship change without a summary cannot certify the old provider counts.
        var unlinked = issueRepository.findById(child.getId()).orElseThrow();
        unlinked.setParentIssue(null);
        issueRepository.saveAndFlush(unlinked);
        assertThat(issueRepository.findById(child.getId()).orElseThrow().getParentIssue())
                .isNull();
        handle(handler, noSummary);

        var changed = issueRepository.findById(parent.getId()).orElseThrow();
        assertThat(changed.getSubIssuesTotal()).isNull();
        assertThat(changed.getSubIssuesCompleted()).isNull();
        assertThat(changed.getSubIssuesPercentCompleted()).isNull();
        assertThat(required(issueRepository
                                .findById(child.getId())
                                .orElseThrow()
                                .getParentIssue())
                        .getId())
                .isEqualTo(parent.getId());
        assertThat(parentOccasions(workspace, changed)).hasSize(1);
    }

    @Test
    void shouldHandleSubIssueRemovedEvent() throws Exception {
        GitHubSubIssuesEventDTO event = loadPayload("sub_issues.sub_issue_removed");
        var summary = required(event.parentIssue().subIssuesSummary());
        // Hydrate native text before monitoring, so a metadata edit cannot disguise the summary occasion.
        handle(handler, event);
        var parent = issueRepository
                .findByRepositoryIdAndNumber(
                        testRepository.getId(), event.parentIssue().number())
                .orElseThrow();
        var child = issueRepository
                .findByRepositoryIdAndNumber(
                        testRepository.getId(), event.subIssue().number())
                .orElseThrow();
        assertThat(child.getParentIssue()).isNull();
        parent.setSubIssuesTotal(summary.total() + 3);
        parent.setSubIssuesCompleted(summary.completed() + 1);
        parent.setSubIssuesPercentCompleted(33);
        issueRepository.saveAndFlush(parent);
        var workspace = monitoredWorkspace();
        assertThat(parentOccasions(workspace, parent)).isEmpty();

        handle(handler, event);

        parent = issueRepository.findById(parent.getId()).orElseThrow();
        assertThat(parent.getSubIssuesTotal()).isEqualTo(summary.total());
        assertThat(parent.getSubIssuesCompleted()).isEqualTo(summary.completed());
        assertThat(parent.getSubIssuesPercentCompleted()).isEqualTo(summary.percentCompleted());
        var occasions = parentOccasions(workspace, parent);
        assertThat(occasions).hasSize(1);
        assertThat(issueRepository.findById(child.getId()).orElseThrow().getParentIssue())
                .isNull();

        var retainedParent = createTestIssue(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                event.parentIssue().number() + 10_000,
                "A different stored parent");
        child.setParentIssue(retainedParent);
        issueRepository.saveAndFlush(child);
        handle(handler, event);
        assertThat(required(issueRepository
                                .findById(child.getId())
                                .orElseThrow()
                                .getParentIssue())
                        .getId())
                .isEqualTo(retainedParent.getId());

        // No tracked relationship changes and no provider summary means no new progress fact.
        ObjectNode withoutSummary = (ObjectNode) objectMapper.readTree(json("sub_issues.sub_issue_removed"));
        ((ObjectNode) withoutSummary.required("parent_issue")).putNull("sub_issues_summary");
        handle(handler, objectMapper.treeToValue(withoutSummary, GitHubSubIssuesEventDTO.class));
        var unchanged = issueRepository.findById(parent.getId()).orElseThrow();
        assertThat(unchanged.getSubIssuesTotal()).isEqualTo(summary.total());
        assertThat(unchanged.getSubIssuesCompleted()).isEqualTo(summary.completed());
        assertThat(required(issueRepository
                                .findById(child.getId())
                                .orElseThrow()
                                .getParentIssue())
                        .getId())
                .isEqualTo(retainedParent.getId());
        assertThat(parentOccasions(workspace, unchanged)).containsExactlyInAnyOrderElementsOf(occasions);
    }

    private Workspace monitoredWorkspace() {
        long installation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var workspace = workspaceRepository.findById(workspaceId).orElseThrow();
        var config = new GitHubAppConfig(installation, gitProvider.getServerUrl());
        var connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, config);
        connection.setDisplayName(workspace.getAccountLogin());
        ReflectionTestUtils.setField(connection, "state", ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var monitor = WorkspaceTestFixtures.repositoryMonitor(
                workspace, testRepository.getNameWithOwner(), testRepository.getNativeId());
        monitors.saveAndFlush(monitor);
        return workspace;
    }

    private List<UUID> parentOccasions(Workspace workspace, Issue parent) {
        return jdbc
                .queryForList(
                        "SELECT e.id FROM item_event e JOIN item i"
                                + " ON i.id=e.item_id AND i.workspace_id=e.workspace_id"
                                + " WHERE e.workspace_id=? AND i.kind=? AND i.source_id=? AND e.name=?",
                        UUID.class,
                        workspace.getId(),
                        ScmItemEvents.ISSUE.value(),
                        parent.getId(),
                        ScmItemEvents.ISSUE_UPDATED.value())
                .stream()
                .map(GitHubSubIssuesEventHandlerIntegrationTest::required)
                .toList();
    }

    @Test
    void shouldNotStoreASubIssueFromAnotherRepositoryUnderTheDeliveringOne() throws Exception {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(json("sub_issues.sub_issue_added"));
        ((ObjectNode) payload.required("sub_issue_repo")).put("id", 1L).put("full_name", login + "/Unsynchronized");
        GitHubSubIssuesEventDTO event = objectMapper.treeToValue(payload, GitHubSubIssuesEventDTO.class);
        createTestIssue(
                required(event.parentIssue().getDatabaseId()),
                event.parentIssue().number(),
                "Parent Issue");

        handle(handler, event);

        assertThat(issueRepository.findByRepositoryIdAndNumber(
                        testRepository.getId(), event.subIssue().number()))
                .isEmpty();
    }

    private GitHubSubIssuesEventDTO loadPayload(String filename) throws IOException {
        return objectMapper.readValue(json(filename), GitHubSubIssuesEventDTO.class);
    }

    private String json(String filename) throws IOException {
        return new ClassPathResource("github/" + filename + ".json")
                .getContentAsString(StandardCharsets.UTF_8)
                .replace("HephaestusTest", login);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
