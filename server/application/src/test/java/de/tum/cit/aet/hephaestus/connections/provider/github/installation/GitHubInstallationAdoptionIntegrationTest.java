package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateService;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import de.tum.cit.aet.hephaestus.testconfig.OwnSpy;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Under the default {@code ADMIN_ONLY} policy, a GitHub App installation gets a workspace only when an instance admin
 * adopts it. Every case asserts on the rows that it created.
 */
@ResourceLock("github.connect.attempts") // An open one holds every installation of the instance back.
class GitHubInstallationAdoptionIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** A spy, because the server's start matches the bean to GitHub's declaration. */
    @OwnSpy
    private GitHubAppTokenService appTokens;

    @OwnMock
    private GitHubAppUserAuthorizationClient userAuthorization;

    @Autowired
    private ApplicationContext application;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private InstallationConnections installationConnections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private GitHubInstallationRepository requests;

    @Autowired
    private GitHubInstallations installations;

    @Autowired
    private GitHubInstallationPersonDataCatalog privacy;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private AuthEventRepository authEvents;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OrganizationService organizationService;

    @Autowired
    private GitHubPendingInstallationJob pendingInstallations;

    @Autowired
    private OAuthStateService states;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WebTestClient client;

    /** The person at GitHub who returns from the installation. GitHub's accounts are of the whole instance. */
    private final long githubUserId = Unique.id();

    private long installationId;
    private long accountId;
    private String login;

    @BeforeEach
    void setUp() {
        OwnDoubles.useWith(
                application,
                installations,
                new WorkspaceProperties(false, null, false, null, WorkspaceProperties.CreationPolicy.ADMIN_ONLY));
        ensureGitHubProvider();
        installationId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        accountId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        login = "install-" + accountId;
    }

    @Test
    void shouldRecordANewInstallationWithoutCreatingAWorkspace() {
        installationCreated(WorkspaceSetup.AccountType.USER);
        installationCreated(WorkspaceSetup.AccountType.USER);

        assertThat(installationConnections.findWorkspaceId(installationId)).isEmpty();
        assertThat(workspaces.findByAccountLoginIgnoreCase(login)).isEmpty();
        GitHubInstallation request = request();
        assertThat(request.getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
        assertThat(request.getAccountId()).isEqualTo(accountId);
        assertThat(request.getAccountLogin()).isEqualTo(login);
        assertThat(request.getAccountType()).isEqualTo(WorkspaceSetup.AccountType.USER);
        assertThat(request.getDecidedByAccountId()).isNull();
    }

    /** The organization filter holds back the sync, not the admin's decision. */
    @Test
    void shouldLetTheInstanceAdminDecideOnAnInstallationThatTheOrganizationFilterExcludes() {
        installations.recordFiltered(installationId, accountId, login, WorkspaceSetup.AccountType.ORGANIZATION);

        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
    }

    @Test
    void shouldAskForNoDecisionOnAFilteredInstallationThatHasAWorkspace() {
        Workspace existing = createWorkspace(login, login, login, AccountType.ORG, persistUser("holder-" + accountId));
        connections.save(
                new Connection(existing.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null)));

        installations.recordFiltered(installationId, accountId, login, WorkspaceSetup.AccountType.ORGANIZATION);

        assertThat(requests.findById(installationId)).isEmpty();
    }

    /** No attempt is open, so only the policy holds the installation back. */
    @Test
    @ResourceLock("github.connect.attempts")
    void shouldLeaveTheDecisionToTheInstanceAdminWhenTheScheduledPassRuns() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);

        ScheduledLocks.free(jdbc, GitHubPendingInstallationJob.class, "decidePending");
        pendingInstallations.decidePending();

        assertUnchangedAndWithoutWorkspace();
        verify(appTokens, never()).installation(installationId);
        verify(appTokens, never()).isInstallationSuspended(installationId);
    }

    @Test
    void shouldReopenTheClosedWorkspaceOfAPersonalAccountAfterAConnectAttemptEndedWithoutACallback() {
        Workspace closed = closedWorkspaceOfAPerson(persistInstanceAdmin("Adopting admin"));
        someoneStartsToConnect();
        installationCreated(WorkspaceSetup.AccountType.USER);
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
        assertThat(listed(persistInstanceAdmin("Listing admin"))).satisfies(waiting -> {
            assertThat(waiting.waitsFor()).isEqualTo(GitHubInstallationWait.CONNECTION);
            assertThat(waiting.joinsWorkspace()).isTrue();
        });
        assertThat(workspaces.findById(closed.getId()).orElseThrow().getClosingAt())
                .isNotNull();
        jdbc.update("UPDATE oauth_state_nonce SET issued_at = now() - interval '1 day' WHERE kind = 'GITHUB'");
        givenGitHubConfirms("User");

        ScheduledLocks.free(jdbc, GitHubPendingInstallationJob.class, "decidePending");
        pendingInstallations.decidePending();

        assertReopenedWithTheInstallation(closed);
    }

    @Test
    void shouldReopenTheClosedWorkspaceOfAPersonalAccountWhenAnAdminAdoptsDuringAConnectAttempt() {
        Account admin = persistInstanceAdmin("Adopting admin");
        Workspace closed = closedWorkspaceOfAPerson(admin);
        someoneStartsToConnect();
        installationCreated(WorkspaceSetup.AccountType.USER);
        givenGitHubConfirms("User");

        adopt(admin, HttpStatus.OK);

        assertReopenedWithTheInstallation(closed);
    }

    @Test
    void shouldTellTheInstallerThatTheClosedWorkspaceOfAPersonalAccountReopensWithoutAnApproval() {
        Workspace closed = closedWorkspaceOfAPerson(persistInstanceAdmin("Adopting admin"));
        Account installer = linkedToGitHub("Installer", 4242L);
        givenGitHubConfirms("User");
        givenTheCodeProves(4242L, true);

        assertThat(claim(installer, HttpStatus.OK).outcome()).isEqualTo(GitHubInstallationClaimDTO.Outcome.SETTING_UP);

        assertThat(requests.findById(installationId)).isEmpty();
        assertThat(workspaces.findById(closed.getId()).orElseThrow().getClosingAt())
                .isNotNull();
    }

    @Test
    void shouldTellTheInstallerThatTheClosedWorkspaceOfAnOrganizationReopensWithoutAnApproval() {
        Workspace closed = createWorkspace(login, login, login, AccountType.ORG, persistUser("closed-" + accountId));
        closed.setOrganizationId(organizationService
                .upsertIdentity(accountId, login, githubProviderId())
                .getId());
        closed.close();
        workspaces.saveAndFlush(closed);
        Account installer = linkedToGitHub("Installer", 4242L);
        givenGitHubConfirms("Organization");
        givenTheCodeProves(4242L, true);

        assertThat(claim(installer, HttpStatus.OK).outcome()).isEqualTo(GitHubInstallationClaimDTO.Outcome.SETTING_UP);

        assertThat(requests.findById(installationId)).isEmpty();
        assertThat(workspaces.findById(closed.getId()).orElseThrow().getClosingAt())
                .isNotNull();
    }

    @Test
    void shouldSayThatADeclinedInstallationContinuesTheWorkspaceOfItsAccountWhenAnAdminAdoptsItAfterAll() {
        Account admin = persistInstanceAdmin("Adopting admin");
        Workspace closed = closedWorkspaceOfAPerson(admin);
        someoneStartsToConnect();
        installationCreated(WorkspaceSetup.AccountType.USER);
        client.post()
                .uri("/admin/github-installations/{id}/decline", installationId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(listed(admin)).satisfies(declined -> {
            assertThat(declined.status()).isEqualTo(GitHubInstallationStatus.DECLINED);
            assertThat(declined.waitsFor()).isNull();
            assertThat(declined.joinsWorkspace()).isTrue();
        });

        givenGitHubConfirms("User");
        adopt(admin, HttpStatus.OK);
        assertReopenedWithTheInstallation(closed);
    }

    @Test
    void shouldKeepAnInstallationThatAWorkspaceAlreadyHas() {
        Workspace existing = createWorkspace(login, login, login, AccountType.ORG, persistUser("holder-" + accountId));
        connections.save(
                new Connection(existing.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null)));

        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);

        assertThat(installationConnections.findWorkspaceId(installationId).flatMap(workspaces::findById))
                .map(Workspace::getId)
                .contains(existing.getId());
        assertRecordedWithNothingToDecide(existing);
    }

    @Test
    void shouldJoinOnlyTheWorkspaceOfTheOrganizationWhenWorkspacesShareItsLogin() {
        Workspace unrelated = createWorkspace(
                "shared-a-" + accountId, "Shared A", login, AccountType.ORG, persistUser("a-" + accountId));
        Workspace organizations = createWorkspace(
                "shared-b-" + accountId, "Shared B", login, AccountType.ORG, persistUser("b-" + accountId));
        organizations.setOrganizationId(organizationService
                .upsertIdentity(accountId, login, githubProviderId())
                .getId());
        workspaces.saveAndFlush(organizations);

        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);

        assertThat(installationConnections.findWorkspaceId(installationId).flatMap(workspaces::findById))
                .map(Workspace::getId)
                .contains(organizations.getId());
        assertThat(connections.findActive(unrelated.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        assertRecordedWithNothingToDecide(organizations);
    }

    @Test
    void shouldLetAnAdminAdoptAnInstallationOnlyAfterTheDeletionOfTheOrganizationsWorkspace() {
        Workspace deleted = createWorkspace(login, login, login, AccountType.ORG, persistUser("deleting-" + accountId));
        deleted.setOrganizationId(organizationService
                .upsertIdentity(accountId, login, githubProviderId())
                .getId());
        workspaces.saveAndFlush(deleted);
        jdbc.update("UPDATE workspace SET deletion_requested_at = now() WHERE id = ?", deleted.getId());
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("Organization");
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);

        adopt(admin, HttpStatus.CONFLICT);

        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
        assertThat(installationConnections.findWorkspaceId(installationId)).isEmpty();
        assertThat(listed(admin).waitsFor()).isEqualTo(GitHubInstallationWait.DELETION);
        Account installer = linkedToGitHub("Installer", 4242L);
        givenTheCodeProves(4242L, true);
        assertThat(claim(installer, HttpStatus.OK).outcome())
                .isEqualTo(GitHubInstallationClaimDTO.Outcome.WAITING_FOR_DELETION);

        assertThat(lifecycle.purgeWorkspace(WorkspaceContext.fromWorkspace(
                        workspaces.findById(deleted.getId()).orElseThrow(), Set.of(), null)))
                .isTrue();
        assertThat(listed(admin)).satisfies(freed -> {
            assertThat(freed.waitsFor()).isEqualTo(GitHubInstallationWait.APPROVAL);
            assertThat(freed.joinsWorkspace()).isFalse();
        });
        adopt(admin, HttpStatus.OK);

        assertThat(installationConnections.findWorkspaceId(installationId))
                .isPresent()
                .get()
                .isNotEqualTo(deleted.getId());
    }

    @Test
    void shouldRecordAnInstallationWhoseLoginSeveralUnboundWorkspacesShare() {
        createWorkspace("shared-c-" + accountId, "Shared C", login, AccountType.ORG, persistUser("c-" + accountId));
        createWorkspace("shared-d-" + accountId, "Shared D", login, AccountType.ORG, persistUser("d-" + accountId));

        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);

        assertThat(installationConnections.findWorkspaceId(installationId)).isEmpty();
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
    }

    @Test
    void shouldRefuseToAdoptAnInstallationThatGitHubNoLongerHas() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        doThrow(new InstallationNotFoundException(installationId))
                .when(appTokens)
                .installation(installationId);

        adopt(admin, HttpStatus.CONFLICT);

        assertUnchangedAndWithoutWorkspace();
    }

    @Test
    void shouldRefuseToAdoptASuspendedInstallation() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        doReturn(new AppInstallation(
                        installationId,
                        "Organization",
                        new AppInstallation.Account(accountId, login, null),
                        "selected",
                        Instant.now()))
                .when(appTokens)
                .installation(installationId);

        adopt(admin, HttpStatus.CONFLICT);

        assertUnchangedAndWithoutWorkspace();
    }

    @Test
    void shouldRefuseToAdoptAnInstallationThatMovedToAnotherAccount() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        doReturn(new AppInstallation(
                        installationId,
                        "Organization",
                        new AppInstallation.Account(accountId + 1, login, null),
                        "selected",
                        null))
                .when(appTokens)
                .installation(installationId);

        adopt(admin, HttpStatus.CONFLICT);

        assertUnchangedAndWithoutWorkspace();
    }

    @Test
    void shouldCreateTheWorkspaceWithTheAdoptingAdminAsOwnerAndAuditIt() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("Organization");

        adopt(admin, HttpStatus.OK);

        Workspace workspace = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();
        assertThat(workspace.getAccountLogin()).isEqualTo(login);
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(workspace.getId(), id(admin)))
                .map(Membership::getRole)
                .contains(Membership.WorkspaceRole.OWNER);
        assertThat(workspace.getPracticeCatalogInstalledAt()).isNotNull();
        GitHubInstallation request = request();
        assertThat(request.getStatus()).isEqualTo(GitHubInstallationStatus.ADOPTED);
        assertThat(request.getWorkspaceId()).isEqualTo(workspace.getId());
        assertThat(request.getDecidedByAccountId()).isEqualTo(admin.getId());
        assertThat(request.getDecidedAt()).isNotNull();
        assertThat(decisions(admin, AuthEvent.EventType.GITHUB_INSTALLATION_ADOPTED))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getWorkspaceId()).isEqualTo(workspace.getId());
                    assertThat(event.getDetails()).doesNotContain(login);
                });
    }

    @Test
    void shouldAdoptNothingWhenTheAdminLosesTheInstanceRoleWhileGitHubAnswers() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Former admin");
        givenGitHubConfirms("Organization");
        doAnswer(asked -> {
                    assertThat(jdbc.update("UPDATE account SET app_role = 'USER' WHERE id = ?", id(admin)))
                            .isOne();
                    return confirmed("Organization");
                })
                .when(appTokens)
                .installation(installationId);

        adopt(admin, HttpStatus.FORBIDDEN);

        assertUnchangedAndWithoutWorkspace();
        assertThat(decisions(admin, AuthEvent.EventType.GITHUB_INSTALLATION_ADOPTED))
                .isEmpty();
    }

    @Test
    void shouldNeverLetAReplayedInstallationEventReplaceAnAdoptedWorkspace() {
        installationCreated(WorkspaceSetup.AccountType.USER);
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("User");
        adopt(admin, HttpStatus.OK);
        Workspace adopted = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();

        installationCreated(WorkspaceSetup.AccountType.USER);

        assertThat(installationConnections.findWorkspaceId(installationId).flatMap(workspaces::findById))
                .map(Workspace::getId)
                .contains(adopted.getId());
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(adopted.getId(), id(admin)))
                .map(Membership::getRole)
                .contains(Membership.WorkspaceRole.OWNER);

        lifecycle.purgeWorkspace(adopted.getWorkspaceSlug());
        assertThat(request().getWorkspaceId()).isNull();
        // The record still stops a replay, and a personal account's login and id leave with the workspace.
        assertThat(request().getAccountLogin()).isNull();
        assertThat(request().getAccountId()).isNull();

        installationCreated(WorkspaceSetup.AccountType.USER);

        assertThat(installationConnections
                        .findWorkspaceId(installationId)
                        .flatMap(workspaces::findById)
                        .filter(w -> w.getStatus() != Workspace.WorkspaceStatus.PURGED))
                .isEmpty();
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.ADOPTED);
    }

    @Test
    void shouldFindNoInstallationToAdoptAfterItsUninstall() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Late admin");
        givenGitHubConfirms("Organization");

        installationDeleted();
        adopt(admin, HttpStatus.NOT_FOUND);

        assertThat(requests.findById(installationId)).isEmpty();
        assertThat(installationConnections.findWorkspaceId(installationId)).isEmpty();
    }

    @Test
    void shouldCloseTheAdoptedWorkspaceWhenItsInstallationIsUninstalled() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("Organization");
        adopt(admin, HttpStatus.OK);
        Workspace adopted = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();

        installationDeleted();

        assertThat(workspaces.findById(adopted.getId())).hasValueSatisfying(closed -> {
            assertThat(closed.getStatus()).isEqualTo(Workspace.WorkspaceStatus.SUSPENDED);
            assertThat(closed.getClosingAt()).isNotNull();
        });
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.ADOPTED);
    }

    @Test
    void shouldTellTheInstallerOfADeclinedInstallationThatItWasDeclined() {
        installationCreated(WorkspaceSetup.AccountType.USER);
        Account admin = persistInstanceAdmin("Deciding admin");
        client.post()
                .uri("/admin/github-installations/{id}/decline", installationId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        Account installer = linkedToGitHub("Installer", githubUserId);
        givenGitHubConfirms("User");
        givenTheCodeProves(githubUserId, true);

        assertThat(claim(installer, HttpStatus.OK).outcome()).isEqualTo(GitHubInstallationClaimDTO.Outcome.DECLINED);
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.DECLINED);
    }

    @Test
    void shouldNameTheWorkspaceOnlyToItsMembers() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("Organization");
        adopt(admin, HttpStatus.OK);
        Workspace adopted = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();
        Account outsider = linkedToGitHub("Organization member", githubUserId);
        givenTheCodeProves(githubUserId, true);

        GitHubInstallationClaimDTO notMember = claim(outsider, HttpStatus.OK);
        assertThat(notMember.outcome()).isEqualTo(GitHubInstallationClaimDTO.Outcome.READY);
        assertThat(notMember.workspaceSlug()).isNull();

        Membership membership = new Membership();
        membership.setWorkspace(adopted);
        membership.setId(new Membership.Id(adopted.getId(), id(outsider)));
        membership.setRole(Membership.WorkspaceRole.MEMBER);
        workspaceMembershipRepository.save(membership);

        assertThat(claim(outsider, HttpStatus.OK).workspaceSlug()).isEqualTo(adopted.getWorkspaceSlug());
    }

    @Test
    void shouldAuditADeclineAndStillAllowAnAdoptionLater() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Deciding admin");

        client.post()
                .uri("/admin/github-installations/{id}/decline", installationId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.DECLINED);
        assertThat(decisions(admin, AuthEvent.EventType.GITHUB_INSTALLATION_DECLINED))
                .hasSize(1);
        assertThat(installationConnections.findWorkspaceId(installationId)).isEmpty();

        givenGitHubConfirms("Organization");
        adopt(admin, HttpStatus.OK);

        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.ADOPTED);
        assertThat(installationConnections.findWorkspaceId(installationId)).isPresent();
    }

    @Test
    void shouldListAnInstallationForTheInstanceAdminBeforeAndAfterItsAdoption() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Listing admin");

        assertThat(listed(admin)).satisfies(waiting -> {
            assertThat(waiting.accountLogin()).isEqualTo(login);
            assertThat(waiting.accountType()).isEqualTo(WorkspaceSetup.AccountType.ORGANIZATION);
            assertThat(waiting.status()).isEqualTo(GitHubInstallationStatus.PENDING);
            assertThat(waiting.decidedAt()).isNull();
            assertThat(waiting.waitsFor()).isEqualTo(GitHubInstallationWait.APPROVAL);
            assertThat(waiting.joinsWorkspace()).isFalse();
            assertThat(waiting.workspaceSlug()).isNull();
        });

        givenGitHubConfirms("Organization");
        adopt(admin, HttpStatus.OK);

        Workspace adopted = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();
        assertThat(listed(admin)).satisfies(decided -> {
            assertThat(decided.status()).isEqualTo(GitHubInstallationStatus.ADOPTED);
            assertThat(decided.decidedAt()).isNotNull();
            assertThat(decided.waitsFor()).isNull();
            assertThat(decided.workspaceSlug()).isEqualTo(adopted.getWorkspaceSlug());
        });
    }

    @Test
    void shouldRefuseTheAdminEndpointsToAnyoneButAnInstanceAdmin() {
        installationCreated(WorkspaceSetup.AccountType.ORGANIZATION);
        Account member = persistAccount("Member");

        for (String action : List.of("adopt", "decline")) {
            client.post()
                    .uri("/admin/github-installations/{id}/" + action, installationId)
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member.getId()))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
        client.get()
                .uri("/admin/github-installations")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + member.getId()))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertUnchangedAndWithoutWorkspace();
    }

    @Test
    void shouldRecordTheInstallationOfAVerifiedInstallerAndCreateNoWorkspace() {
        Account installer = linkedToGitHub("Installer", githubUserId);
        givenGitHubConfirms("User");
        givenTheCodeProves(githubUserId, true);

        GitHubInstallationClaimDTO claim = claim(installer, HttpStatus.OK);

        assertThat(claim.outcome()).isEqualTo(GitHubInstallationClaimDTO.Outcome.AWAITING_APPROVAL);
        assertThat(installationConnections.findWorkspaceId(installationId)).isEmpty();
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
    }

    @Test
    void shouldSendTheInstallerToTheWorkspaceWhoseAdminDisconnectedGitHub() {
        Account installer = linkedToGitHub("Installer", githubUserId);
        givenGitHubConfirms("User");
        givenTheCodeProves(githubUserId, true);
        long earlier = installationId + 1;
        Workspace workspace =
                createWorkspace(login, login, login, AccountType.USER, persistUser("holder-" + accountId));
        Connection connection =
                new Connection(workspace.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(earlier, null));
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.save(connection);
        transactions.executeWithoutResult(
                status -> requests.recordBound(earlier, accountId, "USER", workspace.getId()));

        claim(installer, HttpStatus.CONFLICT);

        assertThat(requests.findById(installationId)).isEmpty();
    }

    @Test
    void shouldRefuseAClaimWhoseGitHubUserCannotAccessTheInstallation() {
        Account installer = linkedToGitHub("Outsider", githubUserId);
        givenTheCodeProves(githubUserId, false);

        claim(installer, HttpStatus.FORBIDDEN);

        assertThat(requests.findById(installationId)).isEmpty();
    }

    @Test
    void shouldRefuseAClaimFromAnAccountLinkedToAnotherGitHubUser() {
        Account installer = linkedToGitHub("Someone else", Unique.id());
        givenGitHubConfirms("User");
        givenTheCodeProves(githubUserId, true);

        claim(installer, HttpStatus.FORBIDDEN);

        assertThat(requests.findById(installationId)).isEmpty();
    }

    @Test
    void shouldEraseAPersonsUnadoptedInstallationAndKeepTheDecidersDecision() {
        installationCreated(WorkspaceSetup.AccountType.USER);
        Account admin = persistInstanceAdmin("Deciding admin");
        client.post()
                .uri("/admin/github-installations/{id}/decline", installationId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        long providerId = githubProviderId();
        PersonScope installer = new PersonScope(
                null, List.of(new PersonIdentity(providerId, Long.toString(accountId), null)), List.of());
        PersonScope decider = new PersonScope(admin.getId(), List.of(), List.of());

        erase("github_installation_decider", decider);
        assertThat(request().getDecidedByAccountId()).isNull();
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.DECLINED);

        erase("github_installation", installer);
        assertThat(requests.findById(installationId)).isEmpty();
    }

    private long githubProviderId() {
        return Objects.requireNonNull(ensureGitHubProvider().getId());
    }

    private static long id(Account account) {
        return Objects.requireNonNull(account.getId());
    }

    private void assertRecordedWithNothingToDecide(Workspace workspace) {
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.ADOPTED);
        assertThat(request().getWorkspaceId()).isEqualTo(workspace.getId());
        assertThat(requests.findAllViews())
                .as("the list of the instance admins")
                .extracting(GitHubInstallationRepository.View::installationId)
                .doesNotContain(installationId);
    }

    private void installationCreated(WorkspaceSetup.AccountType type) {
        binding.report(
                new WorkspaceSetup.InstallationData(installationId, accountId, login, type, null, List.of()),
                RepositorySelection.SELECTED);
    }

    private void installationDeleted() {
        binding.end(installationId);
    }

    /** The person uninstalled the app. The next installation of the same account has a new ID. */
    private Workspace closedWorkspaceOfAPerson(Account admin) {
        installationCreated(WorkspaceSetup.AccountType.USER);
        givenGitHubConfirms("User");
        adopt(admin, HttpStatus.OK);
        Workspace workspace = installationConnections
                .findWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();
        installationDeleted();
        installationId--;
        return workspace;
    }

    private void someoneStartsToConnect() {
        String name = "elsewhere-" + accountId;
        User owner = persistUser(name);
        TestUserFactory.ensureAccountForUser(accountRepository, identities, owner);
        Workspace elsewhere = createWorkspace(name, name, name, AccountType.ORG, owner);
        states.issue(elsewhere.getId(), IntegrationKind.GITHUB, ownerOf(elsewhere));
    }

    private void assertReopenedWithTheInstallation(Workspace closed) {
        assertThat(installationConnections.findWorkspaceId(installationId)).contains(closed.getId());
        assertThat(workspaces.findById(closed.getId()).orElseThrow().getClosingAt())
                .isNull();
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.ADOPTED);
    }

    private GitHubInstallation request() {
        return requests.findById(installationId).orElseThrow();
    }

    private void assertUnchangedAndWithoutWorkspace() {
        GitHubInstallation request = request();
        assertThat(request.getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
        assertThat(request.getDecidedByAccountId()).isNull();
        assertThat(request.getWorkspaceId()).isNull();
        assertThat(installationConnections.findWorkspaceId(installationId)).isEmpty();
        assertThat(workspaces.findByAccountLoginIgnoreCase(login)).isEmpty();
    }

    private void givenGitHubConfirms(String targetType) {
        doReturn(confirmed(targetType)).when(appTokens).installation(installationId);
    }

    private AppInstallation confirmed(String targetType) {
        return new AppInstallation(
                installationId, targetType, new AppInstallation.Account(accountId, login, null), "selected", null);
    }

    private void givenTheCodeProves(long userId, boolean accessible) {
        when(userAuthorization.isConfigured()).thenReturn(true);
        when(userAuthorization.exchangeCode("code-1")).thenReturn("ghu_user");
        when(userAuthorization.findAccessibleInstallation("ghu_user", installationId))
                .thenReturn(
                        accessible
                                ? Optional.of(new UserInstallation(
                                        installationId, "User", new UserInstallation.Account(accountId, login)))
                                : Optional.empty());
        when(userAuthorization.userId("ghu_user")).thenReturn(userId);
    }

    private Account linkedToGitHub(String name, long userId) {
        Account account = persistAccount(name);
        Identity link = new Identity();
        link.setAccount(account);
        link.setProviderId(githubProviderId());
        link.setProviderUserKey(Long.toString(userId));
        identities.saveAndFlush(link);
        return account;
    }

    private void adopt(Account admin, HttpStatus status) {
        client.post()
                .uri("/admin/github-installations/{id}/adopt", installationId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }

    /** The entry of this test's installation in the list of the instance admins. */
    private GitHubInstallationDTO listed(Account admin) {
        List<GitHubInstallationDTO> all = client.get()
                .uri("/admin/github-installations")
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(GitHubInstallationDTO.class)
                .returnResult()
                .getResponseBody();
        List<GitHubInstallationDTO> own = Objects.requireNonNull(all).stream()
                .filter(entry -> entry.installationId() == installationId)
                .toList();
        assertThat(own).hasSize(1);
        return own.getFirst();
    }

    private GitHubInstallationClaimDTO claim(Account caller, HttpStatus status) {
        if (status != HttpStatus.OK) {
            client.post()
                    .uri("/github-installations/{id}/claim", installationId)
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + caller.getId()))
                    .bodyValue(Map.of("code", "code-1"))
                    .exchange()
                    .expectStatus()
                    .isEqualTo(status)
                    .expectBody(Void.class);
            return new GitHubInstallationClaimDTO(GitHubInstallationClaimDTO.Outcome.AWAITING_APPROVAL, null);
        }
        GitHubInstallationClaimDTO body = client.post()
                .uri("/github-installations/{id}/claim", installationId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + caller.getId()))
                .bodyValue(Map.of("code", "code-1"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(GitHubInstallationClaimDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(body);
    }

    private List<AuthEvent> decisions(Account admin, AuthEvent.EventType type) {
        return authEvents.findByAccountSince(id(admin), Instant.EPOCH).stream()
                .filter(event -> event.getEventType() == type
                        && ("{\"installationId\":" + installationId + "}").equals(event.getDetails()))
                .toList();
    }

    private void erase(String store, PersonScope scope) {
        PersonDataContributor contributor = privacy.contributors().stream()
                .filter(c -> c.store().equals(store))
                .findFirst()
                .orElseThrow();
        transactions.executeWithoutResult(status -> contributor.erase(contributor.select(scope), scope));
    }
}
