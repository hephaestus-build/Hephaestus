package de.tum.cit.aet.hephaestus.workspaces;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class WorkspaceIdentityAuthorizationIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private AccountIdentityQuery identityQuery;

    @Autowired
    private PeopleRegistry people;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private ItemIndexService index;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitoredRepositories;

    @Test
    void shouldRejectAnUnlinkedCreatorInsteadOfUsingTheirNamesake() {
        var account = accounts.saveAndFlush(new Account("Unlinked creator"));
        var accountId = Objects.requireNonNull(account.getId());
        persistUser("account-" + accountId);
        var request = new CreateWorkspaceRequestDTO(
                "unlinked-creation",
                "Unlinked",
                "unlinked",
                null,
                IntegrationKind.GITHUB,
                "test-token",
                null,
                null,
                null);

        client.post()
                .uri("/workspaces")
                .headers(headers -> headers.setBearerAuth("mock-jwt-sub-" + accountId))
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(workspaces.findByWorkspaceSlug("unlinked-creation")).isEmpty();
    }

    @Test
    void shouldOwnAGitHubWorkspaceThroughTheGitHubActorWhenTheAccountLinkedGitLabFirst() {
        var account = accounts.saveAndFlush(new Account("Linked twice"));
        var gitLabActor =
                userRepository.saveAndFlush(TestUserFactory.createUser(990L, "linked-twice", ensureGitLabProvider()));
        var gitHubActor = persistUser("linked-twice");
        for (var actor : List.of(gitLabActor, gitHubActor)) {
            var link = new Identity();
            link.setAccount(account);
            link.setProviderId(actor.getProviderId());
            link.setProviderUserKey(actor.getNativeId().toString());
            identities.saveAndFlush(link);
        }
        var request = new CreateWorkspaceRequestDTO(
                "github-owner", "GitHub owner", "github-owner", null, IntegrationKind.GITHUB, "t", null, null, null);

        client.post()
                .uri("/workspaces")
                .headers(headers -> headers.setBearerAuth("mock-jwt-sub-" + account.getId()))
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        var workspace = workspaces.findByWorkspaceSlug("github-owner").orElseThrow();
        assertThat(workspaceMembershipRepository.findByWorkspace_Id(workspace.getId()))
                .singleElement()
                .satisfies(membership ->
                        assertThat(membership.getId().getAccountId()).isEqualTo(accountId(gitHubActor)));
    }

    @Test
    void shouldHideAnActiveLinkedProfileInAWorkspaceWithoutItsSource() {
        var owner = persistUser("linked-owner");
        var connected = createWorkspace("identity-source", "Source", "source", AccountType.ORG, owner);
        createWorkspace("identity-hidden", "Hidden", "hidden", AccountType.ORG, owner);
        connectActivitySource(
                connected, gitProviderRepository.findById(owner.getProviderId()).orElseThrow());
        long providerId = owner.getProviderId();
        people.claim(new PersonIdentity(providerId, owner.getNativeId().toString(), null));
        long accountId = accountId(owner);
        String token = "mock-jwt-user-sub-" + accountId;

        client.get()
                .uri("/workspaces/identity-source/members/me")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId))
                .jsonPath("$.account.identities[0].reference.nativeLabel")
                .isEqualTo(owner.getLogin())
                .jsonPath("$.account.avatarUrl")
                .isEqualTo(Objects.requireNonNull(owner.getAvatarUrl()));

        client.get()
                .uri("/workspaces/identity-hidden/members/me")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId))
                .jsonPath("$.account.identities.length()")
                .isEqualTo(0)
                .jsonPath("$.account.avatarUrl")
                .doesNotExist();
        assertThat(identities.findActiveByAccountId(accountId)).hasSize(1);
    }

    @Test
    void shouldKeepTheAccountMembershipWhenLoginsCollideOrItsProviderLinkIsDisabled() {
        persistUser("shared-login");
        var provider = ensureGitLabProvider();
        var providerId = provider.getId();
        assertNotNull(providerId);
        var owner = userRepository.saveAndFlush(TestUserFactory.createUser(987L, "shared-login", provider));
        var workspace = createWorkspace("identity-http", "Identity", "identity", AccountType.ORG, owner);
        workspaces.saveAndFlush(workspace);
        connectActivitySource(workspace, provider);
        people.claim(new PersonIdentity(providerId, owner.getNativeId().toString(), null));
        var account = accounts.findById(accountId(owner)).orElseThrow();
        var accountId = account.getId();
        assertNotNull(accountId);
        var link = identities
                .findActiveByProviderSubject(providerId, owner.getNativeId().toString(), null)
                .orElseThrow();
        String token = "mock-jwt-user-sub-" + accountId;
        String path = "/workspaces/identity-http/members/me";

        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId));

        owner.setLogin("renamed-login");
        userRepository.saveAndFlush(owner);
        userRepository.saveAndFlush(TestUserFactory.createUser(988L, "shared-login", provider));
        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId))
                .jsonPath("$.account.identities[0].reference.nativeLabel")
                .isEqualTo("renamed-login");

        link.setDisabledAt(Instant.now());
        identities.saveAndFlush(link);
        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId))
                .jsonPath("$.account.identities.length()")
                .isEqualTo(0);
        assertThat(identities.findActiveByAccountId(accountId)).isEmpty();
        assertThat(accounts.findById(accountId)).isPresent();
    }

    @Test
    void shouldReadTheSignedInActorsOwnActivityWhenAnEarlierMemberSharesItsLogin() {
        var namesake = persistUser("shared-profile");
        var provider = ensureGitLabProvider();
        var actor = userRepository.saveAndFlush(TestUserFactory.createUser(989L, "shared-profile", provider));
        var workspace = createWorkspace("identity-profile", "Profile", "profile", AccountType.ORG, namesake);
        ensureMembership(workspace, actor, Membership.WorkspaceRole.MEMBER);
        people.claim(new PersonIdentity(
                Objects.requireNonNull(provider.getId()), actor.getNativeId().toString(), null));
        var account = accounts.findById(accountId(actor)).orElseThrow();
        connectActivitySource(workspace, provider);
        openIssue(workspace, provider, namesake, 1, "Issue of the namesake");
        openIssue(workspace, provider, actor, 2, "My issue");

        String week = "/workspaces/identity-profile/work/items?of=activity&tool=gitlab&from=2026-03-01&to=2026-03-08";
        client.get()
                .uri(week)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(2);
        client.get()
                .uri(week + "&person=me")
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].title")
                .isEqualTo("My issue");
    }

    @Test
    void shouldUseOneAccountMembershipWithoutChangingTheFirstLinkedActor() {
        var olderActor = persistUser("older-http-actor");
        var firstActor = userRepository.saveAndFlush(
                TestUserFactory.createUser(991L, "first-http-actor", ensureGitLabProvider()));
        var account = accounts.saveAndFlush(new Account("Multi-identity member"));
        var accountId = account.getId();
        assertNotNull(accountId);
        for (var actor : List.of(firstActor, olderActor)) {
            var link = new Identity();
            link.setAccount(account);
            link.setProviderId(actor.getProviderId());
            link.setProviderUserKey(actor.getNativeId().toString());
            identities.saveAndFlush(link);
        }
        var workspace = createWorkspace("identity-http-roles", "Roles", "roles", AccountType.ORG, olderActor);
        connectActivitySource(
                workspace,
                gitProviderRepository.findById(firstActor.getProviderId()).orElseThrow());
        client.get()
                .uri("/workspaces/identity-http-roles/members/me")
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId))
                .jsonPath("$.account.identities[0].reference.nativeLabel")
                .isEqualTo(firstActor.getLogin())
                .jsonPath("$.role")
                .isEqualTo("OWNER");
    }

    @ParameterizedTest
    @EnumSource(Account.Status.class)
    void shouldAdmitNewInteractionsOnlyWhenTheLinkedAccountIsActive(Account.Status status) {
        var providerId = ensureGitLabProvider().getId();
        assertNotNull(providerId);
        var account = AccountFixtures.withStatus("Lifecycle identity", status);
        account = accounts.saveAndFlush(account);
        var accountId = account.getId();
        assertNotNull(accountId);
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(providerId);
        link.setProviderUserKey("789");
        identities.saveAndFlush(link);

        // Account lifecycle gates new interactions, not attribution of existing work or account
        // exports.
        assertThat(identityQuery.resolveAccountId(providerId, "789", null)).contains(accountId);
        assertThat(identityQuery.resolveActiveAccountId(providerId, "789", null).isPresent())
                .isEqualTo(status == Account.Status.ACTIVE);
    }

    private void openIssue(Workspace workspace, IdentityProvider provider, User author, int number, String title) {
        long nativeId = 77_000 + number;
        Repository repository = new Repository();
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setNativeId(nativeId);
        repository.setName("issues-" + number);
        repository.setNameWithOwner("profile/" + repository.getName());
        repository.setHtmlUrl("https://example.com/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository = repositories.save(repository);
        long repositoryId = Objects.requireNonNull(repository.getId());
        long workspaceId = Objects.requireNonNull(workspace.getId());
        long connectionId = WorkspaceTestFixtures.sourceId(workspaceId);
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setWorkspaceId(workspaceId);
        WorkspaceTestFixtures.bindMonitor(monitor, connectionId);
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(nativeId);
        monitor = monitoredRepositories.save(monitor);
        // The provider confirmed the repository public, so every member may read it in Activity.
        jdbc.update("UPDATE repository SET visibility = 'PUBLIC', is_private = false WHERE id = ?", repositoryId);
        WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, repositoryId);
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at = now(), public_observation_at = now(), "
                        + WITH_CURRENT_ACCESS + " WHERE id = ?",
                monitor.getId());
        var root = index.importRoot(
                new ItemRegistration(workspaceId, ScmItemEvents.REPOSITORY, repositoryId, null, null), connectionId);
        Issue issue = new Issue();
        issue.setNativeId(nativeId);
        issue.setProviderId(repository.getProviderId());
        issue.setRepository(repository);
        issue.setAuthor(author);
        issue.setNumber(number);
        issue.setTitle(title);
        issue.setState(Issue.State.OPEN);
        issue.setCreatedAt(Instant.parse("2026-03-04T12:00:00Z"));
        issue.setUpdatedAt(Instant.parse("2026-03-04T12:00:00Z"));
        long issueId = Objects.requireNonNull(issues.saveAndFlush(issue).getId());
        index.upsert(new ItemRegistration(workspaceId, ScmItemEvents.ISSUE, issueId, root.itemId(), null));
    }
}
