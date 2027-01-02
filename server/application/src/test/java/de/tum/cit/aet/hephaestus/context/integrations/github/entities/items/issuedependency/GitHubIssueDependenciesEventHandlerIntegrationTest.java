package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuedependency;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuedependency.dto.GitHubIssueDependenciesEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class GitHubIssueDependenciesEventHandlerIntegrationTest extends BaseIntegrationTest {

    private static final int BLOCKED_NUMBER = 1;
    private static final int BLOCKING_NUMBER = 2;

    @Autowired
    private GitHubIssueDependenciesEventHandler handler;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private ObjectMapper objectMapper;

    private Repository repository;

    private long workspaceId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();

        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        Organization organization = new Organization();
        organization.setNativeId(215361191L);
        organization.setServerId(Objects.requireNonNull(provider.getId()));
        organization.setLogin("HephaestusTest");
        organization.setName("Hephaestus Test");
        organization.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization = organizationRepository.save(organization);

        repository = new Repository();
        repository.setNativeId(1134507394L);
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setName("NewRepository");
        repository.setNameWithOwner("HephaestusTest/NewRepository");
        repository.setHtmlUrl("https://github.com/HephaestusTest/NewRepository");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setOrganization(organization);
        repository = repositoryRepository.save(repository);

        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("hephaestus-test");
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceId = workspaceRepository.save(workspace).getId();
        WorkspaceTestFixtures.linkOrganization(workspace, organization.getId());
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, organization.getNativeId());
        StoredWorkFixtures.connectRepository(workspaceId, repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"blocked_by_added", "blocking_added"})
    void shouldRecordTheBlockerWhenEitherSideReportsIt(String action) throws IOException {
        handleIn(workspaceId, handler, load(action));

        assertThat(blockerNumbers()).containsExactly(BLOCKING_NUMBER);
    }

    @ParameterizedTest
    @CsvSource({"blocked_by_added, blocked_by_removed", "blocking_added, blocking_removed"})
    void shouldRemoveTheBlockerWhenEitherSideReportsItsRemoval(String added, String removed) throws IOException {
        handleIn(workspaceId, handler, load(added));
        handleIn(workspaceId, handler, load(removed));

        assertThat(blockerNumbers()).isEmpty();
    }

    @Test
    void shouldNotStoreABlockerFromAnotherRepositoryUnderTheDeliveringOne() throws IOException {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(fixture("blocked_by_added"));
        ((ObjectNode) payload.required("blocking_issue_repo"))
                .put("id", 1L)
                .put("full_name", "HephaestusTest/Unsynchronized");

        handleIn(workspaceId, handler, objectMapper.treeToValue(payload, GitHubIssueDependenciesEventDTO.class));

        assertThat(issueRepository.findByRepositoryIdAndNumber(repository.getId(), BLOCKING_NUMBER))
                .isEmpty();
        assertThat(blockerNumbers()).isEmpty();
    }

    private List<Integer> blockerNumbers() {
        Issue blocked = issueRepository
                .findByRepositoryIdAndNumber(repository.getId(), BLOCKED_NUMBER)
                .orElseThrow();
        return issueRepository.findAllById(StoredWorkFixtures.blockers(workspaceId, blocked.getId())).stream()
                .map(Issue::getNumber)
                .toList();
    }

    private GitHubIssueDependenciesEventDTO load(String action) throws IOException {
        return objectMapper.readValue(fixture(action), GitHubIssueDependenciesEventDTO.class);
    }

    private static String fixture(String action) throws IOException {
        return new ClassPathResource("integrations/github/issue_dependencies." + action + ".json")
                .getContentAsString(StandardCharsets.UTF_8);
    }
}
