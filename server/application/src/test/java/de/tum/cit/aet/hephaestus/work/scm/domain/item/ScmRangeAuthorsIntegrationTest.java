package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer.PreparedReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAddressRules;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmRangeAuthors.People;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.CommitSignature;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The real rows decide who is known; only the mirror's commits are given. */
class ScmRangeAuthorsIntegrationTest extends BaseIntegrationTest {
    private static final String BASE = "0".repeat(40);

    @Autowired
    private ScmContributorQueryRepository queries;

    @Autowired
    private CommitAuthorResolver resolver;

    @Autowired
    private IdentityProviderLookup providerLookup;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private UserRepository users;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private CommitContributorRepository contributors;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private List<CommitAddressRules> rules;

    private final GitRepositoryManager git = mock(GitRepositoryManager.class);

    private ScmRangeAuthors authors;
    private IdentityProvider gitHub;
    private IdentityProvider gitLab;
    private Repository repository;
    private String address;
    private String sha;

    @BeforeEach
    void setUp() {
        authors = new ScmRangeAuthors(git, queries, resolver, providerLookup, rules);
        gitHub = provider(IdentityProviderType.GITHUB, "https://github.com");
        gitLab = provider(IdentityProviderType.GITLAB, "https://gitlab.com");
        repository = repository(gitHub);
        address = UUID.randomUUID() + "@example.com";
        sha = sha();
    }

    @Test
    void shouldKnowNobodyWhileNoCommitIsStoredAndTheAddressBelongsToNobody() {
        assertThat(read(signed(address, address))).isEqualTo(new People(Set.of(), false));
    }

    @Test
    void shouldKnowTheAuthorAsSoonAsASyncLinksTheCommit() {
        store(repository, sha, address, null);
        assertThat(read(signed(address, address)).complete()).isFalse();

        long person = person(gitHub, null);
        jdbc.update(
                "UPDATE git_commit SET author_id=? WHERE repository_id=? AND sha=?", person, repository.getId(), sha);

        assertThat(read(signed(address, address))).isEqualTo(new People(Set.of(person), true));
    }

    @Test
    void shouldKnowAPersonWhoIsLinkedOnlyOnTheContributorRow() {
        store(repository, sha, address, null);
        long person = person(gitHub, null);
        contributors.upsertContributor(commitId(repository, sha), person, "AUTHOR", "A", address, 0);

        assertThat(read(signed(address, address))).isEqualTo(new People(Set.of(person), true));
    }

    @Test
    void shouldIgnoreTheCaseOfAnAddress() {
        long person = person(gitHub, address);

        assertThat(read(signed(address.toUpperCase(Locale.ROOT), address))).isEqualTo(new People(Set.of(person), true));
    }

    /** The commit's own link is a fact of the provider, so another owner of the same address does not change it. */
    @Test
    void shouldPreferTheLinkOfTheCommitItselfToAnyOtherOwnerOfTheAddress() {
        long linked = person(gitHub, null);
        person(gitHub, address);
        store(repository, sha, address, linked);

        assertThat(read(signed(address, address))).isEqualTo(new People(Set.of(linked), true));
    }

    @Test
    void shouldKnowAPersonWhomAnotherCommitOfTheProviderLinksToTheAddress() {
        long person = person(gitHub, null);
        store(repository(gitHub), sha(), address, person);

        assertThat(read(signed(address, address))).isEqualTo(new People(Set.of(person), true));
    }

    @Test
    void shouldKnowNobodyWhenTwoCommitsLinkTheAddressToTwoPeople() {
        store(repository(gitHub), sha(), address, person(gitHub, null));
        store(repository(gitHub), sha(), address, person(gitHub, null));

        assertThat(read(signed(address, address))).isEqualTo(new People(Set.of(), false));
    }

    @Test
    void shouldKnowNobodyWhenAnotherCommitAndAProfileNameTwoPeople() {
        store(repository(gitHub), sha(), address, person(gitHub, null));
        person(gitHub, address);

        assertThat(read(signed(address, address))).isEqualTo(new People(Set.of(), false));
    }

    @Test
    void shouldNotKnowAPersonOfAnotherProvider() {
        store(repository(gitLab), sha(), address, person(gitLab, null));
        person(gitLab, address);

        assertThat(read(signed(address, address))).isEqualTo(new People(Set.of(), false));
    }

    @Test
    void shouldKnowTheAccountThatAPrivateGitHubAddressHolds() {
        long person = person(gitHub, null);
        String noreply = users.findById(person).orElseThrow().getNativeId() + "+any@users.noreply.github.com";

        assertThat(read(signed(noreply, noreply))).isEqualTo(new People(Set.of(person), true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"noreply@github.com", "noreply@gitlab.com"})
    void shouldNotAskWhoTheServerIsThatCommitted(String server) {
        long person = person(gitHub, address);

        assertThat(read(signed(address, server))).isEqualTo(new People(Set.of(person), true));
    }

    @Test
    void shouldNotKnowAnAuthorWhoTypedTheAddressOfTheServer() {
        assertThat(read(signed("noreply@github.com", "noreply@github.com")).complete())
                .isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "noreply@anthropic.com, true",
        "Cursoragent@cursor.com, true",
        "198982749+Copilot@users.noreply.github.com, true",
        "41898282+github-actions[bot]@users.noreply.github.com, true",
        "renovate[bot]@users.noreply.github.com, true",
        "claude@example.com, false",
        "renovate[bot]@users.noreply.github.com.example.com, false",
        "41898282+github-actions-bot@users.noreply.github.com, false"
    })
    void shouldSkipOnlyTheAddressOfAToolOrOfAGitHubApp(String tool, boolean complete) {
        long person = person(gitHub, address);

        assertThat(read(new CommitSignature(
                        sha, address, address, "Change\n\nCo-authored-by: Claude Code <" + tool + ">\n")))
                .isEqualTo(new People(Set.of(person), complete));
    }

    @Test
    void shouldKnowEveryoneWhenAToolIsTheOnlyAuthorOfTheCommit() {
        assertThat(read(signed("noreply@anthropic.com", "noreply@github.com"))).isEqualTo(People.NONE);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Change\n\nCo-authored-by: Ada <%s>\n",
                "Change\n\nco-AUTHORED-by: Ada <%s>",
                "Change\r\n\r\nCo-authored-by: Ada < %s >\r\n",
                "Change\n\nCo-authored-by: Ada <%s>\n\nSigned-off-by: Someone\n",
            })
    void shouldAskWhoEachCoAuthorIs(String message) {
        long person = person(gitHub, address);
        String second = UUID.randomUUID() + "@example.com";
        var commit = new CommitSignature(sha, address, address, message.replace("%s", second));

        assertThat(read(commit)).isEqualTo(new People(Set.of(person), false));

        long coAuthor = person(gitHub, second);

        assertThat(read(commit)).isEqualTo(new People(Set.of(person, coAuthor), true));
    }

    @Test
    void shouldNotKnowTheAuthorOfACommitWithoutAnAddress() {
        // A profile with an empty address is nobody's address either.
        jdbc.update("UPDATE \"user\" SET email='' WHERE id=?", person(gitHub, null));

        assertThat(read(signed("", ""))).isEqualTo(new People(Set.of(), false));
    }

    @Test
    void shouldReadALongDamagedTrailerInTime() {
        long person = person(gitHub, address);
        var commit = new CommitSignature(
                sha, address, address, "Change\n\nCo-authored-by: Ada <" + "@".repeat(500_000) + "\n");

        assertThat(assertTimeoutPreemptively(Duration.ofSeconds(20), () -> read(commit)))
                .isEqualTo(new People(Set.of(person), true));
    }

    @Test
    void shouldAskForEveryCommitOfTheRange() {
        long person = person(gitHub, address);

        assertThat(read(
                        signed(address, address),
                        new CommitSignature(sha(), address, UUID.randomUUID() + "@example.com", "Another")))
                .isEqualTo(new People(Set.of(person), false));
    }

    private CommitSignature signed(String author, String committer) {
        return new CommitSignature(sha, author, committer, "Change");
    }

    private People read(CommitSignature... range) {
        doAnswer(call -> {
                    List.of(range).forEach(call.<Consumer<CommitSignature>>getArgument(3));
                    return null;
                })
                .when(git)
                .forEachCommitSignature(any(), anyString(), anyString(), any());
        return authors.of(new PreparedReview(new RepositoryKey(1L, repository.getId()), sha, BASE));
    }

    private static String sha() {
        return UUID.randomUUID().toString().replace("-", "") + "00000000";
    }

    private IdentityProvider provider(IdentityProviderType type, String serverUrl) {
        return providers
                .findByTypeAndServerUrl(type, serverUrl)
                .orElseGet(() -> providers.save(new IdentityProvider(type, serverUrl)));
    }

    private long person(IdentityProvider provider, @Nullable String email) {
        User user = TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1_000_000_000L, 1_000_000_000_000_000L),
                "range-" + UUID.randomUUID(),
                provider);
        if (email != null) user.setEmail(email);
        return Objects.requireNonNull(users.save(user).getId());
    }

    private Repository repository(IdentityProvider provider) {
        String name = "range-" + UUID.randomUUID();
        var created = new Repository();
        created.setNativeId(ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE));
        created.setName(name);
        created.setNameWithOwner("range/" + name);
        created.setHtmlUrl(provider.getServerUrl() + "/range/" + name);
        created.setVisibility(Repository.Visibility.PRIVATE);
        created.setProviderId(Objects.requireNonNull(provider.getId()));
        return repositories.save(created);
    }

    private long commitId(Repository in, String commit) {
        return Objects.requireNonNull(commits.findByShaAndRepositoryId(commit, in.getId())
                .orElseThrow()
                .getId());
    }

    private void store(Repository in, String commit, String email, @Nullable Long author) {
        Instant now = Instant.now();
        commits.upsertCommit(
                commit,
                "Work",
                null,
                in.getHtmlUrl() + "/commit/" + commit,
                now,
                now,
                0,
                0,
                0,
                now,
                in.getId(),
                author,
                null,
                email,
                email,
                null,
                false);
    }
}
