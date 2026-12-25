package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventRepository;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.ActivityTargetType;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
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
    private ActivityEventRepository activityEvents;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitoredRepositories;

    @Test
    void shouldRejectAnUnlinkedCreatorInsteadOfUsingTheirNamesake() {
        var account = accounts.saveAndFlush(new Account("Unlinked creator"));
        var accountId = Objects.requireNonNull(account.getId());
        // The account must not be taken for the user of the provider that has this login.
        userRepository.saveAndFlush(
                TestUserFactory.createUser(Unique.id(), "account-" + accountId, ensureGitHubProvider()));
        String slug = Unique.slug("unlinked-creation");
        var request = new CreateWorkspaceRequestDTO(
                slug, "Unlinked", "unlinked", null, IntegrationKind.GITHUB, "test-token", null, null, null);

        client.post()
                .uri("/workspaces")
                .headers(headers -> headers.setBearerAuth("mock-jwt-sub-" + accountId))
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(workspaces.findByWorkspaceSlug(slug)).isEmpty();
    }

    @Test
    void shouldOwnAGitHubWorkspaceThroughTheGitHubActorWhenTheAccountLinkedGitLabFirst() {
        var account = accounts.saveAndFlush(new Account("Linked twice"));
        var gitHubActor = persistUser("linked-twice");
        var gitLabActor = userRepository.saveAndFlush(
                TestUserFactory.createUser(Unique.id(), gitHubActor.getLogin(), ensureGitLabProvider()));
        String slug = Unique.slug("github-owner");
        for (var actor : List.of(gitLabActor, gitHubActor)) {
            var link = new Identity();
            link.setAccount(account);
            link.setProviderId(actor.getProviderId());
            link.setProviderUserKey(actor.getNativeId().toString());
            identities.saveAndFlush(link);
        }
        var request = new CreateWorkspaceRequestDTO(
                slug, "GitHub owner", slug, null, IntegrationKind.GITHUB, "t", null, null, null);

        client.post()
                .uri("/workspaces")
                .headers(headers -> headers.setBearerAuth("mock-jwt-sub-" + account.getId()))
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        var workspace = workspaces.findByWorkspaceSlug(slug).orElseThrow();
        assertThat(workspaceMembershipRepository.findByWorkspace_Id(workspace.getId()))
                .singleElement()
                .satisfies(membership ->
                        assertThat(membership.getId().getAccountId()).isEqualTo(accountId(gitHubActor)));
    }

    @Test
    void shouldHideAnActiveLinkedProfileInAWorkspaceWithoutItsSource() {
        var owner = persistUser("linked-owner");
        var connected = createWorkspace("identity-source", "Source", "source", AccountType.ORG, owner);
        var hidden = createWorkspace("identity-hidden", "Hidden", "hidden", AccountType.ORG, owner);
        connectActivitySource(
                connected, gitProviderRepository.findById(owner.getProviderId()).orElseThrow());
        long providerId = owner.getProviderId();
        people.claim(new PersonIdentity(providerId, owner.getNativeId().toString(), null));
        long accountId = accountId(owner);
        String token = "mock-jwt-user-sub-" + accountId;

        client.get()
                .uri("/workspaces/{slug}/members/me", connected.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId))
                .jsonPath("$.account.identities[0].login")
                .isEqualTo(owner.getLogin())
                .jsonPath("$.account.avatarUrl")
                .isEqualTo(Objects.requireNonNull(owner.getAvatarUrl()));

        client.get()
                .uri("/workspaces/{slug}/members/me", hidden.getWorkspaceSlug())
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
        String login = persistUser("shared-login").getLogin();
        var provider = ensureGitLabProvider();
        var providerId = provider.getId();
        assertNotNull(providerId);
        var owner = userRepository.saveAndFlush(TestUserFactory.createUser(Unique.id(), login, provider));
        var workspace = createWorkspace("identity-http", "Identity", "identity", AccountType.ORG, owner);
        workspace.setPublicActivityEnabled(false);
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
        String path = "/workspaces/" + workspace.getWorkspaceSlug() + "/members/me";

        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId));

        String renamed = Unique.name("renamed-login");
        owner.setLogin(renamed);
        userRepository.saveAndFlush(owner);
        userRepository.saveAndFlush(TestUserFactory.createUser(Unique.id(), login, provider));
        client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId))
                .jsonPath("$.account.identities[0].login")
                .isEqualTo(renamed);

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
        var actor = userRepository.saveAndFlush(TestUserFactory.createUser(Unique.id(), namesake.getLogin(), provider));
        var workspace = createWorkspace("identity-profile", "Profile", "profile", AccountType.ORG, namesake);
        ensureMembership(workspace, actor, Membership.WorkspaceRole.MEMBER);
        people.claim(new PersonIdentity(
                Objects.requireNonNull(provider.getId()), actor.getNativeId().toString(), null));
        var account = accounts.findById(accountId(actor)).orElseThrow();
        connectActivitySource(workspace, provider);
        recordIssueOpened(workspace, namesake);
        recordIssueOpened(workspace, actor);

        client.get()
                .uri(
                        "/workspaces/{slug}/activity/work?login={login}",
                        workspace.getWorkspaceSlug(),
                        namesake.getLogin())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + account.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].people[0].id")
                .isEqualTo(actor.getId());
    }

    @Test
    void shouldUseOneAccountMembershipWithoutChangingTheFirstLinkedActor() {
        var olderActor = persistUser("older-http-actor");
        var firstActor = userRepository.saveAndFlush(
                TestUserFactory.createUser(Unique.id(), Unique.name("first-http-actor"), ensureGitLabProvider()));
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
                .uri("/workspaces/{slug}/members/me", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.account.id")
                .isEqualTo(Long.toString(accountId))
                .jsonPath("$.account.identities[0].login")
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
        String subject = Long.toString(Unique.id());
        var link = new Identity();
        link.setAccount(account);
        link.setProviderId(providerId);
        link.setProviderUserKey(subject);
        identities.saveAndFlush(link);

        // Account lifecycle gates new interactions, not attribution of existing work or account
        // exports.
        assertThat(identityQuery.resolveAccountId(providerId, subject, null)).contains(accountId);
        assertThat(identityQuery
                        .resolveActiveAccountId(providerId, subject, null)
                        .isPresent())
                .isEqualTo(status == Account.Status.ACTIVE);
    }

    private void recordIssueOpened(Workspace workspace, User actor) {
        UUID id = UUID.randomUUID();
        long nativeId = Unique.id();
        Repository repository = new Repository();
        repository.setProviderId(actor.getProviderId());
        repository.setNativeId(nativeId);
        repository.setName("issues-" + id);
        repository.setNameWithOwner("profile/" + repository.getName());
        repository.setHtmlUrl("https://example.com/" + repository.getNameWithOwner());
        repository.setDefaultBranch("main");
        repository = repositories.save(repository);
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setWorkspace(workspace);
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(repository.getNativeId());
        monitor = monitoredRepositories.save(monitor);
        // The provider confirmed the repository public, so every member may read it in Activity.
        jdbc.update("UPDATE repository SET visibility = 'PUBLIC', is_private = false WHERE id = ?", repository.getId());
        jdbc.update(
                "UPDATE repository_to_monitor SET repository_visibility_confirmed_at = now(), public_observation_at = now()"
                        + " WHERE id = ?",
                monitor.getId());
        activityEvents.insertIfAbsent(
                id,
                "issue-" + id,
                ActivityEventType.ISSUE_CREATED.name(),
                Instant.now().minusSeconds(60),
                actor.getId(),
                workspace.getId(),
                repository.getId(),
                ActivityTargetType.ISSUE.getValue(),
                nativeId);
    }
}
