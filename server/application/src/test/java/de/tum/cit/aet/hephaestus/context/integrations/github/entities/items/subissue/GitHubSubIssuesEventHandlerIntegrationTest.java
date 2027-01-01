package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue.dto.GitHubSubIssuesEventDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private IdentityProvider gitProvider;
    private Repository testRepository;

    private long workspaceId;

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
        workspaceId = workspaceRepository.save(workspace).getId();
        WorkspaceTestFixtures.linkOrganization(workspace, org.getId());
    }

    private Issue createTestIssue(Long issueId, int number, String title) {
        Issue issue = new Issue();
        issue.setNativeId(issueId);
        issue.setServerId(Objects.requireNonNull(gitProvider.getId()));
        issue.setNumber(number);
        issue.setTitle(title);
        issue.setState(GitHubWork.State.OPEN);
        issue.setRepository(testRepository);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        return issueRepository.save(issue);
    }

    @Test
    void shouldReturnCorrectEventKey() {
        assertThat(handler.eventName()).isEqualTo("repository.sub_issues");
    }

    @Test
    void shouldHandleSubIssueAddedEvent() throws Exception {
        var workspace = monitoredWorkspace();
        GitHubSubIssuesEventDTO event = loadPayload("sub_issues.sub_issue_added");

        // Create parent issue
        createTestIssue(
                required(event.parentIssue().getDatabaseId()),
                event.parentIssue().number(),
                "Parent Issue");

        handleIn(workspaceId, handler, event);

        Issue parent = issueRepository
                .findByRepositoryIdAndNumber(
                        testRepository.getId(), event.parentIssue().number())
                .orElseThrow();
        Issue child = issueRepository
                .findByRepositoryIdAndNumber(
                        testRepository.getId(), event.subIssue().number())
                .orElseThrow();
        assertThat(StoredWorkFixtures.parentId(workspaceId, child.getId())).contains(parent.getId());
        assertThat(parent.getSubIssuesTotal()).isEqualTo(1);
        assertThat(parent.getSubIssuesCompleted()).isEqualTo(0);
        var summary = required(event.parentIssue().subIssuesSummary());
        var initial = parentOccasions(workspace, parent);
        ObjectNode withoutSummary = (ObjectNode) objectMapper.readTree(json("sub_issues.sub_issue_added"));
        ((ObjectNode) withoutSummary.required("parent_issue")).remove("sub_issues_summary");
        var noSummary = objectMapper.treeToValue(withoutSummary, GitHubSubIssuesEventDTO.class);
        assertThat(noSummary.parentIssue().subIssuesSummary()).isNull();

        handleIn(workspaceId, handler, noSummary);

        var retained = issueRepository.findById(parent.getId()).orElseThrow();
        assertThat(retained.getSubIssuesTotal()).isEqualTo(summary.total());
        assertThat(retained.getSubIssuesCompleted()).isEqualTo(summary.completed());
        assertThat(StoredWorkFixtures.parentId(workspaceId, child.getId())).contains(parent.getId());
        assertThat(parentOccasions(workspace, retained)).containsExactlyInAnyOrderElementsOf(initial);

        // A genuine relationship change without a summary cannot certify the old provider counts.
        StoredWorkFixtures.parent(workspaceId, child.getId(), null);
        assertThat(StoredWorkFixtures.parentId(workspaceId, child.getId())).isEmpty();
        handleIn(workspaceId, handler, noSummary);

        var changed = issueRepository.findById(parent.getId()).orElseThrow();
        assertThat(changed.getSubIssuesTotal()).isNull();
        assertThat(changed.getSubIssuesCompleted()).isNull();
        assertThat(StoredWorkFixtures.parentId(workspaceId, child.getId())).contains(parent.getId());
        assertThat(parentOccasions(workspace, changed)).containsAll(initial).hasSize(initial.size() + 1);
    }

    @Test
    void shouldHandleSubIssueRemovedEvent() throws Exception {
        GitHubSubIssuesEventDTO event = loadPayload("sub_issues.sub_issue_removed");
        var summary = required(event.parentIssue().subIssuesSummary());
        var workspace = monitoredWorkspace();
        ObjectNode earlier = (ObjectNode) objectMapper.readTree(json("sub_issues.sub_issue_removed"));
        ((ObjectNode) earlier.required("parent_issue").required("sub_issues_summary"))
                .put("total", summary.total() + 3)
                .put("completed", summary.completed() + 1);
        handleIn(workspaceId, handler, objectMapper.treeToValue(earlier, GitHubSubIssuesEventDTO.class));
        var parent = issueRepository
                .findByRepositoryIdAndNumber(
                        testRepository.getId(), event.parentIssue().number())
                .orElseThrow();
        var child = issueRepository
                .findByRepositoryIdAndNumber(
                        testRepository.getId(), event.subIssue().number())
                .orElseThrow();
        assertThat(StoredWorkFixtures.parentId(workspaceId, child.getId())).isEmpty();
        assertThat(parent.getSubIssuesTotal()).isEqualTo(summary.total() + 3);
        assertThat(parent.getSubIssuesCompleted()).isEqualTo(summary.completed() + 1);
        var initial = parentOccasions(workspace, parent);

        handleIn(workspaceId, handler, event);

        parent = issueRepository.findById(parent.getId()).orElseThrow();
        assertThat(parent.getSubIssuesTotal()).isEqualTo(summary.total());
        assertThat(parent.getSubIssuesCompleted()).isEqualTo(summary.completed());
        var occasions = parentOccasions(workspace, parent);
        assertThat(occasions).containsAll(initial).hasSize(initial.size() + 1);
        assertThat(StoredWorkFixtures.parentId(workspaceId, child.getId())).isEmpty();

        var retainedParent = createTestIssue(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                event.parentIssue().number() + 10_000,
                "A different stored parent");
        StoredWorkFixtures.parent(workspaceId, child.getId(), retainedParent.getId());
        handleIn(workspaceId, handler, event);
        assertThat(StoredWorkFixtures.parentId(workspaceId, child.getId())).contains(retainedParent.getId());

        // No tracked relationship changes and no provider summary means no new progress fact.
        ObjectNode withoutSummary = (ObjectNode) objectMapper.readTree(json("sub_issues.sub_issue_removed"));
        ((ObjectNode) withoutSummary.required("parent_issue")).putNull("sub_issues_summary");
        handleIn(workspaceId, handler, objectMapper.treeToValue(withoutSummary, GitHubSubIssuesEventDTO.class));
        var unchanged = issueRepository.findById(parent.getId()).orElseThrow();
        assertThat(unchanged.getSubIssuesTotal()).isEqualTo(summary.total());
        assertThat(unchanged.getSubIssuesCompleted()).isEqualTo(summary.completed());
        assertThat(StoredWorkFixtures.parentId(workspaceId, child.getId())).contains(retainedParent.getId());
        assertThat(parentOccasions(workspace, unchanged)).containsExactlyInAnyOrderElementsOf(occasions);
    }

    private Workspace monitoredWorkspace() {
        long installation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var workspace =
                workspaceRepository.findByWorkspaceSlug("hephaestus-test").orElseThrow();
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, installation);
        StoredWorkFixtures.connectRepository(workspaceId, testRepository);
        return workspace;
    }

    private List<UUID> parentOccasions(Workspace workspace, Issue parent) {
        return jdbc
                .queryForList(
                        "SELECT e.id FROM item_event e JOIN item i"
                                + " ON i.id=e.item_id AND i.workspace_id=e.workspace_id"
                                + " JOIN github.issue w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id"
                                + " WHERE e.workspace_id=? AND i.kind=? AND w.id=? AND e.name=?",
                        UUID.class,
                        workspace.getId(),
                        "github.issue",
                        parent.getId(),
                        ScmItemEvents.ISSUE_UPDATED.value())
                .stream()
                .map(GitHubSubIssuesEventHandlerIntegrationTest::required)
                .toList();
    }

    @Test
    void shouldNotStoreASubIssueFromAnotherRepositoryUnderTheDeliveringOne() throws Exception {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(json("sub_issues.sub_issue_added"));
        ((ObjectNode) payload.required("sub_issue_repo"))
                .put("id", 1L)
                .put("full_name", "HephaestusTest/Unsynchronized");
        GitHubSubIssuesEventDTO event = objectMapper.treeToValue(payload, GitHubSubIssuesEventDTO.class);
        createTestIssue(
                required(event.parentIssue().getDatabaseId()),
                event.parentIssue().number(),
                "Parent Issue");

        handleIn(workspaceId, handler, event);

        assertThat(issueRepository.findByRepositoryIdAndNumber(
                        testRepository.getId(), event.subIssue().number()))
                .isEmpty();
    }

    private GitHubSubIssuesEventDTO loadPayload(String filename) throws IOException {
        return objectMapper.readValue(json(filename), GitHubSubIssuesEventDTO.class);
    }

    private static String json(String filename) throws IOException {
        return new ClassPathResource("integrations/github/" + filename + ".json")
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private static <T> T required(@Nullable T value) {
        assertNotNull(value);
        return value;
    }
}
