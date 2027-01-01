package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuedependency;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class GitHubIssueDependencySyncServiceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubIssueDependencySyncService issueDependencySyncService;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    private long workspace;

    private IdentityProvider gitProvider;
    private Repository testRepository;
    private Issue blockedIssue;
    private Issue blockingIssue;

    @BeforeEach
    void setUp() {
        // Create git provider
        gitProvider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> gitProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));

        // Create test repository
        testRepository = new Repository();
        long installation = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var builder = WorkspaceTestFixtures.installationWorkspace(installation, "test-org")
                .withSlug("issue-" + installation);
        workspace = WorkspaceTestFixtures.persistInstallationWorkspace(workspaces, connections, builder, installation)
                .getId();
        testRepository.setNativeId(installation);
        testRepository.setName("test-repo");
        testRepository.setNameWithOwner("test-org/test-repo-" + installation);
        testRepository.setHtmlUrl("https://github.com/test-org/test-repo");
        testRepository.setServerId(Objects.requireNonNull(gitProvider.getId()));
        testRepository = repositoryRepository.saveAndFlush(testRepository);
        StoredWorkFixtures.connectRepository(workspace, testRepository);

        // Create issue that will be blocked
        blockedIssue = new Issue();
        blockedIssue.setNativeId(installation);
        blockedIssue.setUpdatedAt(Instant.now());
        blockedIssue.setNumber(10);
        blockedIssue.setTitle("Feature: Implement something");
        blockedIssue.setState(GitHubWork.State.OPEN);
        blockedIssue.setRepository(testRepository);
        blockedIssue.setServerId(Objects.requireNonNull(gitProvider.getId()));
        blockedIssue = issueRepository.save(blockedIssue);

        // Create issue that will block
        blockingIssue = new Issue();
        blockingIssue.setNativeId(installation + 1);
        blockingIssue.setUpdatedAt(Instant.now());
        blockingIssue.setNumber(5);
        blockingIssue.setTitle("Bug: Fix prerequisite");
        blockingIssue.setState(GitHubWork.State.OPEN);
        blockingIssue.setRepository(testRepository);
        blockingIssue.setServerId(Objects.requireNonNull(gitProvider.getId()));
        blockingIssue = issueRepository.save(blockingIssue);
    }

    @Test
    void addingTwiceAndRemovingOneBlockerLeavesTheOtherOne() {
        var third = new Issue();
        third.setRepository(testRepository);
        third.setServerId(Objects.requireNonNull(gitProvider.getId()));
        third.setNativeId(Objects.requireNonNull(blockingIssue.getNativeId()) + 1);
        third.setTitle("Second prerequisite");
        third.setNumber(6);
        third.setUpdatedAt(Instant.now());
        third.setState(GitHubWork.State.OPEN);
        issueRepository.saveAndFlush(third);
        long root = blockedIssue.getId();
        long first = blockingIssue.getId();
        OrganizationJobs.workspace(workspace).run(() -> {
            issueDependencySyncService.processIssueDependencyEvent(workspace, root, first, true);
            issueDependencySyncService.processIssueDependencyEvent(workspace, root, first, true);
            issueDependencySyncService.processIssueDependencyEvent(workspace, root, third.getId(), true);
            assertThat(StoredWorkFixtures.blockers(workspace, root)).containsExactlyInAnyOrder(first, third.getId());
            issueDependencySyncService.processIssueDependencyEvent(workspace, root, first, false);
            issueDependencySyncService.processIssueDependencyEvent(workspace, root, first, false);
            assertThat(StoredWorkFixtures.blockers(workspace, root)).containsExactly(third.getId());
        });
    }

    @Test
    void missingEndpointsDoNotCreateAnEdge() {
        OrganizationJobs.workspace(workspace).run(() -> {
            issueDependencySyncService.processIssueDependencyEvent(workspace, -1, blockingIssue.getId(), true);
            issueDependencySyncService.processIssueDependencyEvent(workspace, blockedIssue.getId(), -1, true);
            assertThat(StoredWorkFixtures.blockers(workspace, blockedIssue.getId()))
                    .isEmpty();
        });
    }
}
