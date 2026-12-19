package de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class PullRequestRevisionPairIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private PullRequestWriter writer;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private UserRepository users;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private record Fixture(long providerId, long authorId, long repositoryId, IdentityProviderType providerType) {}

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldRejectAWriteOutsideTheCallersTransaction() {
        var fixture = new Fixture(1L, 2L, 3L, IdentityProviderType.GITHUB);
        Instant now = Instant.now();
        var change = change(fixture, 4001L, now, new PullRequestWriter.Revision("feature", "main", "head", "base"));

        assertThatThrownBy(() -> writer.writeStableNumber(change)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> writer.writeReusableNumber(change))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    // Exercise the SQL guard directly, as when another transaction inserts after an empty lookup.
    @ParameterizedTest
    @CsvSource({"4001, -1", "4002, 1"})
    void shouldReturnTheStoredPairWhenTheVersionIsOlderOrTheNumberBelongsToAnotherItem(
            long nativeId, long secondsNewer) {
        Fixture fixture = createFixture(IdentityProviderType.GITLAB);
        PullRequest before = read(fixture);
        Instant version = Objects.requireNonNull(before.getUpdatedAt()).plusSeconds(secondsNewer);
        var change = change(
                fixture, nativeId, version, new PullRequestWriter.Revision("feature", "main", "new-head", "new-base"));

        var result = writer.writeReusableNumber(change);

        assertThat(result.applied()).isFalse();
        assertThat(result.stored().getId()).isEqualTo(before.getId());
        assertThat(result.stored().getNativeId()).isEqualTo(4001L);
        assertThat(result.stored().getHeadRefOid()).isEqualTo("old-head");
        assertThat(result.stored().getBaseRefOid()).isEqualTo("old-base");
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldInvalidateThePreviousPairWhenHeadChangesWithoutBase(IdentityProviderType providerType) {
        Fixture fixture = createFixture(providerType);

        upsert(fixture, "new-head", null);

        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getHeadRefOid()).isEqualTo("new-head");
        assertThat(pullRequest.getBaseRefOid()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldPreserveTheKnownPairWhenHeadIsUnchangedOrOmitted(IdentityProviderType providerType) {
        Fixture fixture = createFixture(providerType);

        upsert(fixture, "old-head", null);
        assertThat(read(fixture).getBaseRefOid()).isEqualTo("old-base");

        upsert(fixture, null, null);
        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getHeadRefOid()).isEqualTo("old-head");
        assertThat(pullRequest.getBaseRefOid()).isEqualTo("old-base");
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldRestoreThePairWhenTheProviderSuppliesItsBase(IdentityProviderType providerType) {
        Fixture fixture = createFixture(providerType);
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
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldInvalidateThePreviousPairWhenTheTargetChangesWithoutBase(IdentityProviderType providerType) {
        Fixture fixture = createFixture(providerType);

        upsert(fixture, "old-head", null, "release");

        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getHeadRefOid()).isEqualTo("old-head");
        assertThat(pullRequest.getBaseRefName()).isEqualTo("release");
        assertThat(pullRequest.getBaseRefOid()).isNull();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldPreserveThePairWhenTheTargetIsOmittedOrUnchanged(IdentityProviderType providerType) {
        Fixture fixture = createFixture(providerType);

        upsert(fixture, "old-head", null, null);
        assertThat(read(fixture).getBaseRefOid()).isEqualTo("old-base");
        upsert(fixture, "old-head", null, "main");

        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getBaseRefName()).isEqualTo("main");
        assertThat(pullRequest.getBaseRefOid()).isEqualTo("old-base");
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldKeepTheNewPairWhenTheTargetChangesWithItsBase(IdentityProviderType providerType) {
        Fixture fixture = createFixture(providerType);

        upsert(fixture, "old-head", "release-base", "release");

        PullRequest pullRequest = read(fixture);
        assertThat(pullRequest.getBaseRefName()).isEqualTo("release");
        assertThat(pullRequest.getBaseRefOid()).isEqualTo("release-base");
    }

    private Fixture createFixture(IdentityProviderType providerType) {
        IdentityProvider provider = providers.save(
                new IdentityProvider(providerType, "https://scm-" + UUID.randomUUID() + ".example.test"));
        var author = users.save(TestUserFactory.createUser(1001L, "developer", provider));
        Repository repository = new Repository();
        repository.setNativeId(2001L);
        repository.setProvider(provider);
        repository.setName("repo");
        repository.setNameWithOwner("owner/repo");
        repository.setHtmlUrl("https://scm.example/owner/repo");
        repository.setDefaultBranch("main");
        repository = repositories.save(repository);
        Fixture fixture = new Fixture(
                Objects.requireNonNull(provider.getId()),
                Objects.requireNonNull(author.getId()),
                Objects.requireNonNull(repository.getId()),
                providerType);
        upsert(fixture, "old-head", "old-base");
        return fixture;
    }

    private void upsert(Fixture fixture, @Nullable String head, @Nullable String base) {
        upsert(fixture, head, base, "main");
    }

    private void upsert(Fixture fixture, @Nullable String head, @Nullable String base, @Nullable String target) {
        Instant now = Instant.now();
        var change = change(fixture, 4001L, now, new PullRequestWriter.Revision("feature", target, head, base));
        var result = fixture.providerType() == IdentityProviderType.GITLAB
                ? writer.writeReusableNumber(change)
                : writer.writeStableNumber(change);
        assertThat(result.applied()).isTrue();
    }

    private PullRequestWriter.Snapshot change(
            Fixture fixture, long nativeId, Instant version, PullRequestWriter.Revision revision) {
        return new PullRequestWriter.Snapshot(
                new PullRequestWriter.Identity(fixture.providerId(), nativeId, fixture.repositoryId(), 42),
                "Pull request",
                "body",
                Issue.State.OPEN,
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
                .findByRepositoryIdAndNumber(fixture.repositoryId(), 42)
                .orElseThrow();
    }
}
