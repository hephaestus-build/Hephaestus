package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional("fixtureTransactionManager")
class PullRequestWriterIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private PullRequestWriter writer;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ProviderUserRepository users;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private record Fixture(Repository repository, long authorId) {}

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldRejectAWriteOutsideTheCallersTransaction() {
        var fixture = new Fixture(new Repository(), 2L);
        Instant now = Instant.now();
        var change = change(fixture, 4001L, now, new PullRequestWriter.Revision("feature", "main", "head", "base"));

        assertThatThrownBy(() -> writer.write(change)).isInstanceOf(IllegalTransactionStateException.class);
    }

    // Exercise the SQL guard directly, as when another transaction inserts after an empty lookup.
    @Test
    void shouldReturnTheStoredPairWhenTheVersionIsOlder() {
        Fixture fixture = createFixture();
        PullRequest before = read(fixture);
        Instant version = Objects.requireNonNull(before.getUpdatedAt()).minusSeconds(1);
        var change = change(
                fixture, 4001L, version, new PullRequestWriter.Revision("feature", "main", "new-head", "new-base"));

        var result = writer.write(change);

        assertThat(result.applied()).isFalse();
        assertThat(result.stored().getId()).isEqualTo(before.getId());
        assertThat(result.stored().getHeadRefOid()).isEqualTo("old-head");
        assertThat(result.stored().getBaseRefOid()).isEqualTo("old-base");
    }

    @Test
    void shouldInvalidateThePreviousPairWhenHeadChangesWithoutBase() {
        Fixture fixture = createFixture();

        upsert(fixture, "new-head", null);

        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getHeadRefOid()).isEqualTo("new-head");
        assertThat(pullRequest.getBaseRefOid()).isNull();
    }

    @Test
    void shouldPreserveTheKnownPairWhenHeadIsUnchangedOrOmitted() {
        Fixture fixture = createFixture();

        upsert(fixture, "old-head", null);
        assertThat(read(fixture).getBaseRefOid()).isEqualTo("old-base");

        upsert(fixture, null, null);
        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getHeadRefOid()).isEqualTo("old-head");
        assertThat(pullRequest.getBaseRefOid()).isEqualTo("old-base");
    }

    @Test
    void shouldRestoreThePairWhenTheProviderSuppliesItsBase() {
        Fixture fixture = createFixture();
        upsert(fixture, "new-head", null);
        assertThat(read(fixture).getBaseRefOid()).isNull();

        upsert(fixture, "new-head", "new-base");

        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getHeadRefOid()).isEqualTo("new-head");
        assertThat(pullRequest.getBaseRefOid()).isEqualTo("new-base");

        upsert(fixture, "later-head", "later-base");
        PullRequest updated = read(fixture);
        assertThat(updated.getHeadRefOid()).isEqualTo("later-head");
        assertThat(updated.getBaseRefOid()).isEqualTo("later-base");
    }

    // A diff base belongs to its target too: a retargeted pull request at the same head has another range.
    @Test
    void shouldInvalidateThePreviousPairWhenTheTargetChangesWithoutBase() {
        Fixture fixture = createFixture();

        upsert(fixture, "old-head", null, "release");

        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getHeadRefOid()).isEqualTo("old-head");
        assertThat(pullRequest.getBaseRefName()).isEqualTo("release");
        assertThat(pullRequest.getBaseRefOid()).isNull();
    }

    @Test
    void shouldPreserveThePairWhenTheTargetIsOmittedOrUnchanged() {
        Fixture fixture = createFixture();

        upsert(fixture, "old-head", null, null);
        assertThat(read(fixture).getBaseRefOid()).isEqualTo("old-base");
        upsert(fixture, "old-head", null, "main");

        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getBaseRefName()).isEqualTo("main");
        assertThat(pullRequest.getBaseRefOid()).isEqualTo("old-base");
    }

    @Test
    void shouldKeepTheNewPairWhenTheTargetChangesWithItsBase() {
        Fixture fixture = createFixture();

        upsert(fixture, "old-head", "release-base", "release");

        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getBaseRefName()).isEqualTo("release");
        assertThat(pullRequest.getBaseRefOid()).isEqualTo("release-base");
    }

    private Fixture createFixture() {
        IdentityProvider provider = providers.save(new IdentityProvider(
                IdentityProviderType.GITHUB, "https://scm-" + UUID.randomUUID() + ".example.test"));
        var author = users.save(TestUserFactory.createUser(1001L, "developer", provider));
        Repository repository = new Repository();
        repository.setNativeId(2001L);
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setName("repo");
        repository.setNameWithOwner("owner/repo");
        repository.setHtmlUrl("https://scm.example/owner/repo");
        repository.setDefaultBranch("main");
        repository = repositories.save(repository);
        Fixture fixture = new Fixture(repository, Objects.requireNonNull(author.getId()));
        upsert(fixture, "old-head", "old-base");
        return fixture;
    }

    private void upsert(Fixture fixture, @Nullable String head, @Nullable String base) {
        upsert(fixture, head, base, "main");
    }

    private void upsert(Fixture fixture, @Nullable String head, @Nullable String base, @Nullable String target) {
        Instant now = Instant.now();
        var change = change(fixture, 4001L, now, new PullRequestWriter.Revision("feature", target, head, base));
        var result = writer.write(change);
        assertThat(result.applied()).isTrue();
    }

    private PullRequestWriter.Snapshot change(
            Fixture fixture, long nativeId, Instant version, PullRequestWriter.Revision revision) {
        return new PullRequestWriter.Snapshot(
                new PullRequestWriter.Identity(fixture.repository(), nativeId, 42),
                "Pull request",
                "body",
                GitHubWork.State.OPEN,
                "https://scm.example/owner/repo/pull/42",
                false,
                version,
                version,
                null,
                fixture.authorId(),
                null,
                false,
                new PullRequestWriter.Merge(false, null, null, null),
                revision,
                new PullRequestWriter.Counts(0, 1, 2, 1, 1),
                PullRequestWriter.Readiness.OMITTED,
                Instant.now());
    }

    private PullRequest read(Fixture fixture) {
        EntityManager manager = Objects.requireNonNull(entityManager);
        manager.flush();
        manager.clear();
        return pullRequests
                .findByRepositoryIdAndNumber(fixture.repository().getId(), 42)
                .orElseThrow();
    }
}
