package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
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
        var issue = new Fixture(new Repository()).snapshot(101L, UPDATED, 7);
        assertThatThrownBy(() -> writer.write(issue)).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void shouldWriteOneRowForANumberAndKeepTheNewerVersion() {
        var repo = repository();
        assertThat(writer.write(repo.snapshot(101L, UPDATED, 7)).applied()).isTrue();

        var stale = writer.write(repo.snapshot(101L, UPDATED.minusSeconds(1), 3));
        assertThat(stale.applied()).isFalse();
        assertThat(stale.stored().orElseThrow().getCommentsCount()).isEqualTo(7);

        var newer = writer.write(repo.snapshot(101L, UPDATED.plusSeconds(1), 0));
        assertThat(newer.applied()).isTrue();
        var issue = newer.stored().orElseThrow();
        assertThat(issue.getCommentsCount()).isZero();
        assertThat(issue.getUpdatedAt()).isEqualTo(UPDATED.plusSeconds(1));
        assertThat(issue.getLastSyncAt()).isEqualTo(UPDATED.plusSeconds(2));
        assertThat(issues.findStoredIssues(repo.repository().getId())).hasSize(1);
    }

    @Test
    void shouldKeepTheIdOfGitHubWhenALaterWriteHasNone() {
        var repo = repository();
        var first = writer.write(repo.snapshot(null, UPDATED, 0)).stored().orElseThrow();
        assertThat(first.getNativeId()).isNull();

        writer.write(repo.snapshot(101L, UPDATED.plusSeconds(1), 0));
        var later = writer.write(repo.snapshot(null, UPDATED.plusSeconds(2), 0));

        assertThat(later.applied()).isTrue();
        assertThat(later.stored().orElseThrow().getNativeId()).isEqualTo(101L);
    }

    private Fixture repository() {
        var provider = providers.save(
                new IdentityProvider(IdentityProviderType.GITHUB, "https://" + UUID.randomUUID() + ".example.test"));
        var repo = new Repository();
        repo.setServerId(Objects.requireNonNull(provider.getId()));
        repo.setNativeId(2001L);
        repo.setName("repo");
        repo.setNameWithOwner("owner/repo");
        repo.setHtmlUrl("https://scm.example/owner/repo");
        repo.setVisibility(Repository.Visibility.PRIVATE);
        return new Fixture(repositories.save(repo));
    }

    private record Fixture(Repository repository) {
        IssueWriter.Snapshot snapshot(@Nullable Long nativeId, Instant updatedAt, @Nullable Integer comments) {
            return new IssueWriter.Snapshot(
                    nativeId,
                    repository,
                    42,
                    "Issue",
                    null,
                    GitHubWork.State.OPEN,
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
