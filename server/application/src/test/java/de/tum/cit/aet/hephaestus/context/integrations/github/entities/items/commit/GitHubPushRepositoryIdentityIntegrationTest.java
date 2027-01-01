package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.dto.GitHubRepositoryRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;

class GitHubPushRepositoryIdentityIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubPushEventHandler handler;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private GitRepositoryManager gitRepositoryManager;

    private IdentityProvider github;
    private IdentityProvider gitlab;
    private String path;
    private long nativeId;

    @BeforeEach
    void setUp() {
        assertThat(gitRepositoryManager.isEnabled()).isFalse();
        github = IdentityProviderFixtures.gitHub(providers);
        gitlab = providers.saveAndFlush(new IdentityProvider(
                IdentityProviderType.GITLAB, "https://" + UUID.randomUUID() + ".gitlab.example.test"));
        path = "p-" + UUID.randomUUID() + "/target";
        nativeId = 100_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode()) % 900_000_000L;
    }

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    IssueRepository issues;

    @Autowired
    JsonMapper mapper;

    @Test
    void shouldPersistPushWhenGitHubNativeIdDiffersFromGeneratedRepositoryId() {
        var organization = new Organization();
        organization.setServerId(Objects.requireNonNull(github.getId()));
        organization.setNativeId(nativeId);
        organization.setLogin(path.substring(0, path.indexOf('/')));
        organization.setName("Synthetic organization");
        organization.setAvatarUrl("");
        organization.setHtmlUrl("https://github.com/" + organization.getLogin());
        var correct = repository(github, nativeId);
        correct.setOrganization(organizations.saveAndFlush(organization));
        correct = repositories.saveAndFlush(correct);
        long localId = Objects.requireNonNull(correct.getId());
        assertThat(localId).isNotEqualTo(nativeId);
        assertThat(repositories.findById(nativeId)).isEmpty();
        String sha = commitSha();

        handle(handler, push(nativeId, sha));

        assertThat(persistedRepositoryIds(sha, List.of(correct))).containsExactly(localId);
    }

    @Test
    void shouldNotPersistGitHubPushOnForeignRepositoryWhoseGeneratedIdMatchesNativeId() {
        var foreign = repository(gitlab, nativeId);
        long incomingNativeId = Objects.requireNonNull(foreign.getId());
        assertThat(incomingNativeId).isBetween(1L, (long) Integer.MAX_VALUE);
        assertThat(repositories.findByNativeIdAndServerId(incomingNativeId, Objects.requireNonNull(github.getId())))
                .isEmpty();
        String sha = commitSha();

        handle(handler, push(incomingNativeId, sha));

        assertThat(persistedRepositoryIds(sha, List.of(foreign))).isEmpty();
    }

    @Test
    void shouldPersistOnlyOnGitHubWhenItsNativeIdMatchesForeignGeneratedId() {
        var foreign = repository(gitlab, nativeId);
        long incomingNativeId = Objects.requireNonNull(foreign.getId());
        assertThat(incomingNativeId).isBetween(1L, (long) Integer.MAX_VALUE);
        var correct = repository(github, incomingNativeId);
        long correctLocalId = Objects.requireNonNull(correct.getId());
        assertThat(correctLocalId).isNotEqualTo(incomingNativeId);
        String sha = commitSha();

        handle(handler, push(incomingNativeId, sha));

        assertThat(persistedRepositoryIds(sha, List.of(foreign, correct))).containsExactly(correctLocalId);
    }

    private Repository repository(IdentityProvider provider, long providerNativeId) {
        var repository = new Repository();
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(providerNativeId);
        repository.setName("target");
        repository.setNameWithOwner(path);
        repository.setHtmlUrl(provider.getServerUrl() + "/" + path);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        assertThat(repository.getId()).isNull();
        var saved = repositories.saveAndFlush(repository);
        assertThat(saved.getId()).isPositive();
        return saved;
    }

    private List<Long> persistedRepositoryIds(String sha, List<Repository> candidates) {
        var persisted = new ArrayList<Long>();
        for (var candidate : candidates) {
            Long localId = Objects.requireNonNull(candidate.getId());
            commits.findByShaAndRepositoryId(sha, localId).ifPresent(commit -> {
                assertThat(commit.getMessage()).isEqualTo("Synthetic push identity proof");
                assertThat(commit.getChangedFiles()).isEqualTo(1);
                persisted.add(localId);
            });
        }
        return persisted;
    }

    private String commitSha() {
        return UUID.randomUUID().toString().replace("-", "") + "1234abcd";
    }

    private GitHubPushEventDTO push(long providerNativeId, String sha) {
        var commit = new GitHubPushEventDTO.PushCommit(
                sha,
                "a".repeat(40),
                "Synthetic push identity proof",
                Instant.parse("2026-10-01T09:00:00Z"),
                "https://api.github.com/repos/" + path + "/commits/" + sha,
                new GitHubPushEventDTO.CommitUser("Synthetic author", "author@example.test", null),
                null,
                List.of("README.md"),
                List.of(),
                List.of(),
                true);
        return new GitHubPushEventDTO(
                "refs/heads/main",
                "0".repeat(40),
                sha,
                true,
                false,
                false,
                null,
                List.of(commit),
                commit,
                new GitHubRepositoryRefDTO(
                        providerNativeId,
                        "synthetic-node",
                        "target",
                        path,
                        false,
                        "https://github.com/" + path,
                        "main"),
                new GitHubPushEventDTO.Pusher("Synthetic author", "author@example.test"),
                null,
                null);
    }
}
