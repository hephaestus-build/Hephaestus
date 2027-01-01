package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A commit's email is unverified, so linking it to a user stays inside the repository being synced. */
class CommitContributorLinkIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private CommitRepository commits;

    @Autowired
    private CommitContributorRepository contributors;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private IdentityProvider provider;
    private String email;

    @BeforeEach
    void provider() {
        provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.com")));
        email = UUID.randomUUID() + "@example.com";
    }

    @Test
    void shouldLinkOnlyTheSyncedRepositoryWhenAnotherRepositoryHasTheSameEmail() {
        Place synced = repository();
        Place other = repository();
        long syncedContributor = contributor(synced);
        long otherContributor = contributor(other);
        long userId = Objects.requireNonNull(user().getId());

        int linked = contributors.backfillUserIdByEmail(email.toUpperCase(Locale.ROOT), synced.id(), userId);

        assertThat(linked).isEqualTo(1);
        assertThat(linkedUser(syncedContributor)).isEqualTo(userId);
        assertThat(linkedUser(otherContributor)).isNull();
    }

    @Test
    void shouldKeepAnExistingLinkWhenTheRepositoryIsSyncedAgain() {
        Place synced = repository();
        long contributor = contributor(synced);
        long first = Objects.requireNonNull(user().getId());
        long second = Objects.requireNonNull(user().getId());
        contributors.backfillUserIdByEmail(email, synced.id(), first);

        int linked = contributors.backfillUserIdByEmail(email, synced.id(), second);

        assertThat(linked).isZero();
        assertThat(linkedUser(contributor)).isEqualTo(first);
    }

    private @Nullable Long linkedUser(long contributor) {
        return fixtureRows.queryForObject(
                "SELECT l.user_id FROM git.actor a LEFT JOIN git.actor_account l ON l.actor_id=a.id AND l.until IS NULL WHERE a.id = ?",
                Long.class,
                contributor);
    }

    private ProviderUser user() {
        String login = "linked-" + UUID.randomUUID();
        var user = new ProviderUser();
        user.setNativeId(ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE));
        user.setLogin(login);
        user.setName(login);
        user.setAvatarUrl("https://gitlab.com/" + login + ".png");
        user.setHtmlUrl("https://gitlab.com/" + login);
        user.setType(ProviderUser.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user.setServerId(Objects.requireNonNull(provider.getId()));
        return users.save(user);
    }

    private Place repository() {
        String path = "link/" + UUID.randomUUID();
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        return StoredWorkFixtures.place(jdbc, provider, path, nativeId, "PRIVATE");
    }

    private long contributor(Place repository) {
        String sha = UUID.randomUUID().toString().replace("-", "") + "00000000";
        Instant now = Instant.now();
        commits.upsertCommit(
                new CommitObservation(
                        repository.id(),
                        sha,
                        "Work",
                        null,
                        now,
                        now,
                        new CommitObservation.Actor(null, email),
                        new CommitObservation.Actor(null, email)),
                0,
                0,
                0,
                now,
                false,
                false);
        long commitId = Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, repository.id())
                .orElseThrow()
                .getId());
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT actor_id FROM git.commit_actor WHERE commit_id=? AND role='AUTHOR'", Long.class, commitId));
    }
}
