package de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The backfill reads this count with no bypass open. */
class PullRequestBackfillCountIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldCountStoredPullRequestsWhenNoBypassIsOpen() {
        Repository repository = repository();
        pullRequest(repository);
        pullRequest(repository);

        assertThat(TenancyBypass.isActive()).isFalse();
        assertThat(pullRequests.countStoredByRepositoryId(repository.getId())).isEqualTo(2);
    }

    private Repository repository() {
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        String name = "backfill-" + UUID.randomUUID();
        var created = new Repository();
        created.setNativeId(ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE));
        created.setName(name);
        created.setNameWithOwner("backfill/" + name);
        created.setHtmlUrl("https://github.com/backfill/" + name);
        created.setVisibility(Repository.Visibility.PRIVATE);
        created.setProviderId(Objects.requireNonNull(provider.getId()));
        return repositories.save(created);
    }

    private void pullRequest(Repository repository) {
        // Rows from earlier tests stay: a fixed native id on the shared provider could collide with one of them.
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        jdbc.update("""
                INSERT INTO issue(issue_type,native_id,provider_id,repository_id,number,
                    created_at,state,comments_count,is_locked,is_merged,title,is_draft,additions,deletions,changed_files,commits)
                VALUES ('PULL_REQUEST',?,?,?,?,now(),'OPEN',0,false,false,'Work',false,0,0,0,0)
                """, nativeId, repository.getProviderId(), repository.getId(), nativeId % 1_000_000_000L);
    }
}
