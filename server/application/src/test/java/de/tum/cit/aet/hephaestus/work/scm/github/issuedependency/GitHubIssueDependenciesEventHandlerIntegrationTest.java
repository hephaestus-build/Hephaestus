package de.tum.cit.aet.hephaestus.work.scm.github.issuedependency;

import static org.assertj.core.api.Assertions.assertThat;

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
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.issuedependency.dto.GitHubIssueDependenciesEventDTO;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.IntegrationDispatchScope;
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
    private IdentityProviderRepository identityProviderRepository;

    @OwnSpy
    private IdentityProviderLookup identityProviders;

    @Autowired
    private ObjectMapper objectMapper;

    private Repository repository;
    private long workspaceId;

    @BeforeEach
    void setUp() {
        IdentityProvider provider = IdentityProviderFixtures.ownGitHub(identityProviderRepository, identityProviders);

        Organization organization = new Organization();
        organization.setNativeId(Unique.id());
        organization.setProviderId(Objects.requireNonNull(provider.getId()));
        organization.setLogin("HephaestusTest");
        organization.setName("Hephaestus Test");
        organization.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization = organizationRepository.save(organization);

        repository = new Repository();
        repository.setNativeId(1134507394L);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("NewRepository");
        repository.setNameWithOwner("HephaestusTest/NewRepository");
        repository.setHtmlUrl("https://github.com/HephaestusTest/NewRepository");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setOrganization(organization);
        repository = repositoryRepository.save(repository);

        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(Unique.name("hephaestus-test"));
        workspace.setDisplayName("Hephaestus Test");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setOrganizationId(organization.getId());
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspaceId = Objects.requireNonNull(workspaceRepository.save(workspace).getId());
    }

    /** As the inbox handles an event: it knows the workspace, and no login has to name it. */
    @Override
    protected <T> void handle(ProviderEventHandler<T> handler, T payload, Instant receivedAt) {
        new IntegrationDispatchScope(workspaceId).call(() -> {
            super.handle(handler, payload, receivedAt);
            return null;
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"blocked_by_added", "blocking_added"})
    void shouldRecordTheBlockerWhenEitherSideReportsIt(String action) throws IOException {
        handle(handler, load(action));

        assertThat(blockerNumbers()).containsExactly(BLOCKING_NUMBER);
    }

    @ParameterizedTest
    @CsvSource({"blocked_by_added, blocked_by_removed", "blocking_added, blocking_removed"})
    void shouldRemoveTheBlockerWhenEitherSideReportsItsRemoval(String added, String removed) throws IOException {
        handle(handler, load(added));
        handle(handler, load(removed));

        assertThat(blockerNumbers()).isEmpty();
    }

    @Test
    void shouldNotStoreABlockerFromAnotherRepositoryUnderTheDeliveringOne() throws IOException {
        ObjectNode payload = (ObjectNode) objectMapper.readTree(fixture("blocked_by_added"));
        ((ObjectNode) payload.required("blocking_issue_repo"))
                .put("id", 1L)
                .put("full_name", "HephaestusTest/Unsynchronized");

        handle(handler, objectMapper.treeToValue(payload, GitHubIssueDependenciesEventDTO.class));

        assertThat(issueRepository.findByRepositoryIdAndNumber(repository.getId(), BLOCKING_NUMBER))
                .isEmpty();
        assertThat(blockerNumbers()).isEmpty();
    }

    private List<Integer> blockerNumbers() {
        Issue blocked = issueRepository
                .findByRepositoryIdAndNumber(repository.getId(), BLOCKED_NUMBER)
                .flatMap(issue -> issueRepository.findByIdWithBlockedBy(issue.getId()))
                .orElseThrow();
        return blocked.getBlockedBy().stream().map(Issue::getNumber).toList();
    }

    private GitHubIssueDependenciesEventDTO load(String action) throws IOException {
        return objectMapper.readValue(fixture(action), GitHubIssueDependenciesEventDTO.class);
    }

    private static String fixture(String action) throws IOException {
        return new ClassPathResource("github/issue_dependencies." + action + ".json")
                .getContentAsString(StandardCharsets.UTF_8);
    }
}
