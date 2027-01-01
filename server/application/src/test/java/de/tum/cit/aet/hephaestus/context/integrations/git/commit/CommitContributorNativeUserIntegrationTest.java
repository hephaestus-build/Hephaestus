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
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A provider's user id and a local user id share a number range, so the id resolves on the commit's provider. */
class CommitContributorNativeUserIntegrationTest extends BaseIntegrationTest {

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

    private IdentityProvider github;
    private IdentityProvider gitlab;
    private String email;

    @BeforeEach
    void providers() {
        // A provider id here equals a local id, so a row left by an earlier test could match it.
        databaseTestUtils.cleanDatabase();
        github = provider(IdentityProviderType.GITHUB, "https://github.com");
        gitlab = provider(IdentityProviderType.GITLAB, "https://gitlab.com");
        email = UUID.randomUUID() + "@example.com";
    }

    @Test
    void shouldLinkTheUserWhenItsLocalIdDiffersFromItsProviderId() {
        long nativeId = nativeId();
        ProviderUser user = user(github, nativeId);
        assertThat(user.getId()).isNotEqualTo(nativeId);
        long commit = commit(repository(github));

        contributors.upsertContributorByNativeUserId(commit, nativeId, "AUTHOR", "A", email, 0);

        assertThat(linkedUser(commit)).isEqualTo(user.getId());
    }

    @Test
    void shouldLinkNobodyWhenTheProviderIdEqualsAnotherProvidersLocalId() {
        ProviderUser otherProvider = user(gitlab, nativeId());
        long commit = commit(repository(github));

        contributors.upsertContributorByNativeUserId(commit, otherProvider.getId(), "AUTHOR", "A", email, 0);

        assertThat(linkedUser(commit)).isNull();
    }

    @Test
    void shouldLinkNobodyWhenTheUserIsOnlyKnownOnAnotherProvider() {
        long nativeId = nativeId();
        user(gitlab, nativeId);
        long commit = commit(repository(github));

        contributors.upsertContributorByNativeUserId(commit, nativeId, "AUTHOR", "A", email, 0);

        assertThat(linkedUser(commit)).isNull();
    }

    @Test
    void shouldStoreTheContributorUnlinkedWhenTheActorHasNoProviderId() {
        long commit = commit(repository(github));

        contributors.upsertContributorByNativeUserId(commit, null, "AUTHOR", "A", email, 0);

        assertThat(linkedUser(commit)).isNull();
    }

    @Test
    void shouldKeepTheLinkWhenTheContributorIsStoredAgainWithNoProviderId() {
        long nativeId = nativeId();
        ProviderUser user = user(github, nativeId);
        long commit = commit(repository(github));
        contributors.upsertContributorByNativeUserId(commit, nativeId, "AUTHOR", "A", email, 0);

        contributors.upsertContributorByNativeUserId(commit, null, "AUTHOR", "A", email, 0);

        assertThat(linkedUser(commit)).isEqualTo(user.getId());
    }

    private @Nullable Long linkedUser(long commit) {
        return fixtureRows.queryForObject(
                "SELECT l.user_id FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id LEFT JOIN git.actor_account l ON l.actor_id=a.id AND l.until IS NULL WHERE ca.commit_id = ? AND a.email = ? AND ca.role='AUTHOR'",
                Long.class,
                commit,
                email);
    }

    private IdentityProvider provider(IdentityProviderType type, String serverUrl) {
        return providers
                .findByTypeAndServerUrl(type, serverUrl)
                .orElseGet(() -> providers.save(new IdentityProvider(type, serverUrl)));
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
    }

    private ProviderUser user(IdentityProvider provider, long nativeId) {
        String login = "native-" + UUID.randomUUID();
        var user = new ProviderUser();
        user.setNativeId(nativeId);
        user.setLogin(login);
        user.setName(login);
        user.setAvatarUrl("https://example.com/" + login + ".png");
        user.setHtmlUrl("https://example.com/" + login);
        user.setType(ProviderUser.Type.USER);
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        user.setServerId(Objects.requireNonNull(provider.getId()));
        return users.save(user);
    }

    private Place repository(IdentityProvider provider) {
        return StoredWorkFixtures.place(jdbc, provider, "native/" + UUID.randomUUID(), nativeId(), "PRIVATE");
    }

    private long commit(Place repository) {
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
        return Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, repository.id())
                .orElseThrow()
                .getId());
    }
}
