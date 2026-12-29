package de.tum.cit.aet.hephaestus.work.scm.domain.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class IssueWriterIntegrationTest extends BaseIntegrationTest {
    private static final Instant UPDATED = Instant.parse("2025-01-02T00:00:00Z");

    @Autowired
    private IssueWriter writer;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void shouldRequireTheSameTransactionForWritingAndReloading() {
        var issue = new Fixture(1L, 2L).snapshot(101, UPDATED, 7);
        assertThatThrownBy(() -> writer.writeStableNumber(issue)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> writer.writeReusableNumber(issue))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void shouldKeepTheGitLabTombstoneWhenAnotherIssueReusesTheNumber() {
        var repo = repository(IdentityProviderType.GITLAB);
        var original = repo.snapshot(101, UPDATED, 7);
        assertThat(writer.writeReusableNumber(original).applied()).isTrue();
        assertThat(issues.tombstoneConfidentialIssue(repo.repositoryId(), 42, repo.providerId(), 101, UPDATED, UPDATED))
                .isOne();

        var refused = writer.writeReusableNumber(repo.snapshot(102, UPDATED.plusSeconds(1), 0));
        assertThat(refused.applied()).isFalse();
        var stored = refused.stored().orElseThrow();
        assertThat(stored.getNativeId()).isEqualTo(101L);
        assertThat(stored.getDeletedAt()).isEqualTo(UPDATED);

        assertThat(stored.isHiddenAsConfidential()).isTrue();
        assertThat(writer.writeReusableNumber(original).applied()).isFalse();
        var restored = writer.writeReusableNumber(repo.snapshot(101, UPDATED.plusSeconds(1), null));
        assertThat(restored.applied()).isTrue();
        var issue = restored.stored().orElseThrow();
        assertThat(issue.getDeletedAt()).isNull();
        assertThat(issue.isHiddenAsConfidential()).isFalse();
        assertThat(issue.getCommentsCount()).isEqualTo(7);
    }

    @Test
    void shouldUseTheGitHubNumberButKeepTheNewerVersionWhenPayloadIdsDiffer() {
        var repo = repository(IdentityProviderType.GITHUB);
        assertThat(writer.writeStableNumber(repo.snapshot(101, UPDATED, 7)).applied())
                .isTrue();

        var stale = writer.writeStableNumber(repo.snapshot(102, UPDATED.minusSeconds(1), 3));
        assertThat(stale.applied()).isFalse();
        assertThat(stale.stored().orElseThrow().getCommentsCount()).isEqualTo(7);

        var newer = writer.writeStableNumber(repo.snapshot(102, UPDATED.plusSeconds(1), 0));
        assertThat(newer.applied()).isTrue();
        var issue = newer.stored().orElseThrow();
        assertThat(issue.getNativeId()).isEqualTo(101L);
        assertThat(issue.getCommentsCount()).isZero();
        assertThat(issue.getUpdatedAt()).isEqualTo(UPDATED.plusSeconds(1));
        assertThat(issue.getLastSyncAt()).isEqualTo(UPDATED.plusSeconds(2));
    }

    @Test
    void shouldKeepTheObservedCodeOnItsServerWhenAnOlderEventArrives() {
        var first = repository(IdentityProviderType.GITLAB);
        var peer = repository(IdentityProviderType.GITLAB);
        var wrongServer = new Fixture(peer.providerId(), first.repositoryId());
        assertThat(writer.writeReusableNumber(wrongServer.snapshot(101, UPDATED, 0))
                        .applied())
                .isFalse();
        writer.writeReusableNumber(first.snapshot(101, UPDATED, 0));
        var missing = writer.writeReusableNumber(peer.snapshot(101, UPDATED, 0, null))
                .stored()
                .orElseThrow();
        assertThat(missing.getNativeState()).isNull();
        assertThat(missing.getNativeStateObservedAt()).isNull();
        writer.writeReusableNumber(first.snapshot(101, UPDATED.plusSeconds(1), 0, "queued_for_review"));
        var stale = writer.writeReusableNumber(first.snapshot(101, UPDATED, 0));
        assertThat(stale.applied()).isFalse();
        var current = stale.stored().orElseThrow();
        assertThat(current.getNativeState()).isEqualTo("queued_for_review");
        assertThat(current.getNativeStateObservedAt()).isEqualTo(UPDATED.plusSeconds(2));
        assertThat(issues.findById(missing.getId()).orElseThrow().getNativeState())
                .isNull();
    }

    private Fixture repository(IdentityProviderType type) {
        var provider = providers.save(new IdentityProvider(type, "https://" + UUID.randomUUID() + ".example.test"));
        var repo = new Repository();
        repo.setProviderId(Objects.requireNonNull(provider.getId()));
        repo.setNativeId(2001L);
        repo.setName("repo");
        repo.setNameWithOwner("owner/repo");
        repo.setHtmlUrl("https://scm.example/owner/repo");
        repo.setVisibility(Repository.Visibility.PRIVATE);
        repo.setPushedAt(UPDATED);
        return new Fixture(
                Objects.requireNonNull(provider.getId()),
                repositories.save(repo).getId());
    }

    private record Fixture(long providerId, long repositoryId) {
        IssueWriter.Snapshot snapshot(long nativeId, Instant updatedAt, @Nullable Integer comments) {
            return snapshot(nativeId, updatedAt, comments, "opened");
        }

        IssueWriter.Snapshot snapshot(
                long nativeId, Instant updatedAt, @Nullable Integer comments, @Nullable String nativeState) {
            return new IssueWriter.Snapshot(
                    nativeId,
                    providerId,
                    repositoryId,
                    42,
                    "Issue",
                    null,
                    Issue.State.OPEN,
                    nativeState,
                    null,
                    null,
                    null,
                    null,
                    comments,
                    UPDATED.plusSeconds(2),
                    UPDATED.minusSeconds(10),
                    updatedAt,
                    null,
                    null,
                    null);
        }
    }
}
