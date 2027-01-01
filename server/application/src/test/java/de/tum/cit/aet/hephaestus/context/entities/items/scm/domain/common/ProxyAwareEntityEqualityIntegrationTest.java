package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.Commit;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.Hibernate;
import org.hibernate.proxy.HibernateProxy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional("fixtureTransactionManager")
class ProxyAwareEntityEqualityIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private CommitRepository commitRepository;

    @Autowired
    private RepositoryRepository repositories;

    private IdentityProvider provider;
    private Repository repository;

    @BeforeEach
    void setUp() {
        provider = new IdentityProvider(
                IdentityProviderType.GITHUB, "https://proxy-equality-" + UUID.randomUUID() + ".example");
        entityManager.persist(provider);
        repository = new Repository();
        repository.setNativeId(randomNativeId());
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setName("proxy-equality");
        repository.setNameWithOwner("owner/proxy-equality-" + UUID.randomUUID());
        repository.setHtmlUrl("https://github.com/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository = repositories.saveAndFlush(repository);
        entityManager.flush();
    }

    @Test
    void shouldEqualTheLoadedIssueWhenComparedWithAnUninitializedReference() {
        long id = persist(new Issue(), 1).getId();

        Issue loaded = loadDetached(Issue.class, id);
        Issue reference = entityManager.getReference(Issue.class, id);

        assertSameRow(loaded, reference);
    }

    @Test
    void shouldEqualTheLoadedPullRequestWhenComparedWithAnUninitializedReference() {
        long id = persist(new PullRequest(), 2).getId();

        PullRequest loaded = loadDetached(PullRequest.class, id);
        PullRequest reference = entityManager.getReference(PullRequest.class, id);

        assertSameRow(loaded, reference);
    }

    @Test
    void shouldEqualTheLoadedCommitWhenComparedWithAnUninitializedReference() {
        String sha = "d".repeat(40);
        Instant now = Instant.now();
        commitRepository.upsertCommit(
                new CommitObservation(
                        repository.getId(),
                        sha,
                        "Proxy equality",
                        null,
                        now,
                        now,
                        new CommitObservation.Actor(null, "author@example.com"),
                        new CommitObservation.Actor(null, "author@example.com")),
                0,
                0,
                0,
                now,
                false,
                false);
        long id = commitRepository
                .findByShaAndRepositoryId(sha, repository.getId())
                .orElseThrow()
                .getId();

        Commit loaded = loadDetached(Commit.class, id);
        Commit reference = entityManager.getReference(Commit.class, id);

        assertSameRow(loaded, reference);
    }

    @Test
    void shouldEqualTheLoadedIdentityProviderWhenComparedWithAnUninitializedReference() {
        long id = Objects.requireNonNull(provider.getId());

        IdentityProvider loaded = loadDetached(IdentityProvider.class, id);
        IdentityProvider reference = entityManager.getReference(IdentityProvider.class, id);

        assertSameRow(loaded, reference);
    }

    /** Loads the row in its own persistence context, so a later reference to it is a fresh proxy. */
    private <T> T loadDetached(Class<T> type, long id) {
        entityManager.flush();
        entityManager.clear();
        T loaded = entityManager.find(type, id);
        entityManager.clear();
        return loaded;
    }

    private static void assertSameRow(Object loaded, Object reference) {
        assertThat(reference).isInstanceOf(HibernateProxy.class);
        assertThat(Hibernate.isInitialized(reference)).isFalse();

        assertThat(loaded.equals(reference)).isTrue();
        assertThat(Hibernate.isInitialized(reference)).isFalse();
        assertThat(reference.equals(loaded)).isTrue();
        assertThat(reference.hashCode()).isEqualTo(loaded.hashCode());
    }

    private <T extends GitHubWork> T persist(T issue, int number) {
        issue.setNativeId(randomNativeId());
        issue.setServerId(Objects.requireNonNull(provider.getId()));
        issue.setRepository(repository);
        issue.setNumber(number);
        issue.setTitle("Proxy equality");
        issue.setState(GitHubWork.State.OPEN);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        entityManager.persist(issue);
        return issue;
    }

    private static long randomNativeId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }
}
