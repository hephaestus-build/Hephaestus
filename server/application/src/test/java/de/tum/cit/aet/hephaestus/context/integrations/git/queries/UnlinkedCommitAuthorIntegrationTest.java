package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.access.scm.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.Commit;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitDetails;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityResolutionService;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitAccountQuestionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActors;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** A commit whose author has no account: what the host answered decides who wrote it, and No AI applies at once. */
class UnlinkedCommitAuthorIntegrationTest extends BaseIntegrationTest {
    private static final String AUTHOR_EMAIL = "writer@example.test";

    @Autowired
    private GitAccountQuestionRepository gitQuestions;

    @Autowired
    private CommitIdentityResolutionService gitAnswers;

    @Autowired
    private GitCommitAuthors gitAuthors;

    @Autowired
    private ScmItemSourceAccess sourceAccess;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private GitActors contributors;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ProviderUserRepository users;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldWithholdAnUnlinkedAuthorsChangeWhenACoAuthorChoseNoAi(IdentityProviderType type) {
        var fixture = fixture(type);
        var commit = commitWithoutAccount(fixture);
        answerForAuthor(fixture, new Answer.NoAccount());
        var other = personWithNoAi(fixture);
        contributors.upsertContributor(commit.getId(), other.getId(), "CO_AUTHOR", "Bea", "other@example.test", 1);

        assertThat(readAuthors(fixture, commit))
                .containsEntry(commit.getSha(), new GitCommitAuthors.Authors(null, Set.of(identityOf(fixture, other))));
        assertThat(partlyWithheld(fixture)).containsExactly(fixture.pull());
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldLeaveACommitIncompleteWhenTheHostDoesNotAnswer(IdentityProviderType type) {
        var fixture = fixture(type);
        var commit = commitWithoutAccount(fixture);
        assertThat(readAuthors(fixture, commit)).isEmpty();
        answerForAuthor(fixture, new Answer.NoAccount());
        assertThat(readAuthors(fixture, commit)).containsKey(commit.getSha());

        long question = askForAuthor(fixture);
        assertThat(readAuthors(fixture, commit)).isEmpty();
        gitAnswers.miss(question, 0, 1);
        assertThat(readAuthors(fixture, commit)).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldApplyNoAiOnTheFirstReadAfterTheHostLinksAnAuthor(IdentityProviderType type) {
        var fixture = fixture(type);
        var refusing = personWithNoAi(fixture);
        var commit = commitWithoutAccount(fixture);
        answerForAuthor(fixture, new Answer.NoAccount());
        assertThat(readAuthors(fixture, commit))
                .containsEntry(commit.getSha(), new GitCommitAuthors.Authors(null, Set.of()));
        assertThat(partlyWithheld(fixture)).isEmpty();

        answerForAuthor(fixture, new Answer.Account(refusing.getId(), refusing.getNativeId()));
        var writer = identityOf(fixture, refusing);
        assertThat(readAuthors(fixture, commit))
                .containsEntry(commit.getSha(), new GitCommitAuthors.Authors(writer, Set.of(writer)));
        assertThat(partlyWithheld(fixture)).containsExactly(fixture.pull());
    }

    private long askForAuthor(Fixture fixture) {
        long repository = fixture.repository().id();
        gitQuestions.queueUnlinkedPeople(
                List.of(repository), true, Instant.now().plusSeconds(86400));
        return gitQuestions.findPendingEmails(repository, 1, true).getFirst().getId();
    }

    private void answerForAuthor(Fixture fixture, Answer answer) {
        gitAnswers.apply(
                askForAuthor(fixture),
                fixture.repository().id(),
                fixture.repository().serverId(),
                AUTHOR_EMAIL,
                answer);
    }

    private Map<String, GitCommitAuthors.Authors> readAuthors(Fixture fixture, Commit commit) {
        var key = new RepositoryKey(
                fixture.workspace().getId(), fixture.repository().id());
        var details = new CommitDetails(
                commit.getSha(),
                "Subject",
                null,
                "Name in clone",
                AUTHOR_EMAIL,
                Instant.EPOCH,
                "Committer",
                "",
                Instant.EPOCH,
                0,
                0,
                0,
                List.of(),
                List.of(),
                "Subject");
        return OrganizationJobs.workspace(key.workspaceId()).call(() -> gitAuthors.authors(key, List.of(details)));
    }

    private Set<ItemRef> partlyWithheld(Fixture fixture) {
        var pull = fixture.pull();
        return OrganizationJobs.workspace(pull.workspaceId())
                .call(() -> sourceAccess.partlyWithheld(List.of(pull), SourceReadAudience.PROCESSING));
    }

    private record Fixture(Workspace workspace, IdentityProvider provider, Place repository, ItemRef pull) {}

    /** A workspace with one pull request. */
    private Fixture fixture(IdentityProviderType type) {
        boolean gitHub = type == IdentityProviderType.GITHUB;
        String slug = "commit-author-" + UUID.randomUUID();
        String url = gitHub ? "https://github.com" : "https://gitlab.example.test";
        var provider = providers
                .findByTypeAndServerUrl(type, url)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(type, url)));
        Workspace workspace = gitHub
                ? WorkspaceTestFixtures.persistInstallationWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.installationWorkspace(nativeId(), slug),
                        nativeId())
                : WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                        url);
        long space = Objects.requireNonNull(workspace.getId());
        long source = WorkspaceTestFixtures.sourceId(space);
        var repository = StoredWorkFixtures.place(jdbc, provider, slug + "/source", nativeId(), "PUBLIC");
        if (!gitHub) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, repository.id());
        StoredWorkFixtures.connect(jdbc, space, source, repository);
        var author = user(provider, "author");
        var pull = StoredWorkFixtures.work(
                jdbc, repository, true, 41, "A change", "Why it changes.", author.getId(), Instant.now());
        jdbc.update(
                "UPDATE " + pull.table() + " SET base_sha=?, head_sha=? WHERE id=?",
                "f".repeat(40),
                "e".repeat(40),
                pull.id());
        return new Fixture(workspace, provider, repository, pull.select(space, source));
    }

    private Commit commitWithoutAccount(Fixture fixture) {
        var commit = new Commit();
        commit.setSha("c".repeat(40));
        commit.setMessage("Work on the repository");
        commit.setAuthoredAt(Instant.now());
        commit.setCommittedAt(Instant.now());
        commit.setRepositoryId(fixture.repository().id());
        commits.saveAndFlush(commit);
        contributors.upsertContributor(commit.getId(), null, "AUTHOR", "Ada", AUTHOR_EMAIL, 0);
        boolean gitHub = fixture.repository().gitHub();
        jdbc.update(
                "INSERT INTO " + StoredWorkFixtures.workTable(gitHub, true) + "_commit ("
                        + (gitHub ? "pull_request_id" : "merge_request_id") + ", commit_id) VALUES (?,?)",
                StoredWorkFixtures.mirrorId(fixture.pull()),
                commit.getId());
        return commit;
    }

    private ProviderUser user(IdentityProvider provider, String name) {
        return users.saveAndFlush(TestUserFactory.createUser(nativeId(), name + "-" + UUID.randomUUID(), provider));
    }

    private ProviderUser personWithNoAi(Fixture fixture) {
        var user = user(fixture.provider(), "refuser");
        var account = accounts.saveAndFlush(new Account("Another developer"));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setServerId(Objects.requireNonNull(fixture.provider().getId()));
        identity.setProviderUserKey(String.valueOf(user.getNativeId()));
        identities.saveAndFlush(identity);
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", account.getId());
        return user;
    }

    private static PersonIdentity identityOf(Fixture fixture, ProviderUser person) {
        return new PersonIdentity(
                Objects.requireNonNull(fixture.provider().getId()), Long.toString(person.getNativeId()), null);
    }

    private static long nativeId() {
        return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
    }
}
