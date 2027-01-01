package de.tum.cit.aet.hephaestus.connections.integrations.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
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
import de.tum.cit.aet.hephaestus.connections.connection.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateService;
import de.tum.cit.aet.hephaestus.connections.integrations.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.integrations.github.credential.GitHubAppTokenService.AppInstallation;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.github.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Under the default {@code ADMIN_ONLY} policy, a GitHub App installation gets a workspace only when an instance admin
 * adopts it. Every case asserts on the rows that it created.
 */
@TestPropertySource(properties = "hephaestus.workspace.creation-policy=ADMIN_ONLY")
class GitHubInstallationAdoptionIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /** A spy, because the server's start matches the bean to GitHub's declaration. */
    @MockitoSpyBean
    private GitHubAppTokenService appTokens;

    @Autowired
    private GitHubAppUserAuthorizationClient userAuthorization;

    @Autowired
    private GitHubInstallationBinding binding;

    @Autowired
    private RecordedConnections recordedConnections;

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
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private WebTestClient client;

    private long installationId;
    private long accountId;
    private String login;

    @BeforeEach
    void setUp() {
        ensureGitHubProvider();
        installationId = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        accountId = ThreadLocalRandom.current().nextLong(1_000_000, 1_000_000_000);
        login = "install-" + accountId;
    }

    @AfterEach
    void tearDown() {
        reset(userAuthorization);
    }

    @Test
    void shouldRefuseWorkspaceCreationBeforeAskingANonAdminToSignInAgain() {
        long member = accountId(persistUser("member"));
        var request = new CreateWorkspaceRequestDTO("test-workspace", "Test Workspace");

        client.post()
                .uri("/workspaces")
                .headers(headers -> headers.setBearerAuth("mock-jwt-stale-member-" + member))
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("An instance admin must create workspaces on this deployment.");

        assertThat(authEvents.findByAccountSince(member, Instant.EPOCH))
                .noneMatch(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_CREATION_WITH_TOKEN);
        assertThat(workspaces.findByWorkspaceSlug("test-workspace")).isEmpty();
    }

    @Test
    void shouldRecordANewInstallationWithoutCreatingAWorkspace() {
        installationCreated(GitHubAccountType.USER);
        installationCreated(GitHubAccountType.USER);

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).isEmpty();
        GitHubInstallation request = request();
        assertThat(request.getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
        assertThat(request.getAccountId()).isEqualTo(accountId);
        assertThat(request.getAccountLogin()).isEqualTo(login);
        assertThat(request.getAccountType()).isEqualTo(GitHubAccountType.USER);
        assertThat(request.getDecidedByAccountId()).isNull();
    }

    /** The organization filter holds back the sync, not the admin's decision. */
    @Test
    void shouldLetTheInstanceAdminDecideOnAnInstallationThatTheOrganizationFilterExcludes() {
        installations.recordFiltered(installationId, accountId, login, GitHubAccountType.ORGANIZATION);

        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
    }

    @Test
    void shouldAskForNoDecisionOnAFilteredInstallationThatHasAWorkspace() {
        Workspace existing = createWorkspace(login, login, login, AccountType.ORG, persistUser("holder-" + accountId));
        connections.save(
                new Connection(existing.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(installationId, null)));

        installations.recordFiltered(installationId, accountId, login, GitHubAccountType.ORGANIZATION);

        assertThat(requests.findById(installationId)).isEmpty();
    }

    /** No attempt is open, so only the policy holds the installation back. */
    @UnboundEntryPoint
    @Test
    void shouldLeaveTheDecisionToTheInstanceAdminWhenTheScheduledPassRuns() {
        installationCreated(GitHubAccountType.ORGANIZATION);

        ScheduledLocks.free(jdbc, GitHubPendingInstallationJob.class, "decidePending");
        pendingInstallations.decidePending();

        assertUnchangedAndWithoutWorkspace();
        verify(appTokens, never()).installation(installationId);
    }

    @UnboundEntryPoint
    @Test
    void shouldReopenTheClosedWorkspaceOfAPersonalAccountAfterAConnectAttemptEndedWithoutACallback() {
        Workspace closed = closedWorkspaceOfAPerson(persistInstanceAdmin("Adopting admin"));
        someoneStartsToConnect();
        installationCreated(GitHubAccountType.USER);
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
        assertThat(listed(persistInstanceAdmin("Listing admin"))).satisfies(waiting -> {
            assertThat(waiting.waitsFor()).isEqualTo(GitHubInstallationWait.CONNECTION);
            assertThat(waiting.joinsWorkspace()).isTrue();
        });
        assertThat(workspaces.findById(closed.getId()).orElseThrow().getClosingAt())
                .isNotNull();
        fixtureRows.update("UPDATE oauth_state_nonce SET issued_at = now() - interval '1 day'");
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
        installationCreated(GitHubAccountType.USER);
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
        closed.close();
        workspaces.saveAndFlush(closed);
        WorkspaceTestFixtures.linkOrganization(
                closed,
                organizationService
                        .upsertIdentity(accountId, login, githubProviderId())
                        .getId());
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
        installationCreated(GitHubAccountType.USER);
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

        installationCreated(GitHubAccountType.ORGANIZATION);

        assertThat(recordedConnections
                        .findInstallationWorkspaceId(installationId)
                        .flatMap(workspaces::findById))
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
        workspaces.saveAndFlush(organizations);
        WorkspaceTestFixtures.linkOrganization(
                organizations,
                organizationService
                        .upsertIdentity(accountId, login, githubProviderId())
                        .getId());

        installationCreated(GitHubAccountType.ORGANIZATION);

        assertThat(recordedConnections
                        .findInstallationWorkspaceId(installationId)
                        .flatMap(workspaces::findById))
                .map(Workspace::getId)
                .contains(organizations.getId());
        assertThat(connections.findActive(unrelated.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        assertRecordedWithNothingToDecide(organizations);
    }

    @Test
    void shouldLetAnAdminAdoptAnInstallationOnlyAfterTheDeletionOfTheOrganizationsWorkspace() {
        Workspace deleted = createWorkspace(login, login, login, AccountType.ORG, persistUser("deleting-" + accountId));
        workspaces.saveAndFlush(deleted);
        WorkspaceTestFixtures.linkOrganization(
                deleted,
                organizationService
                        .upsertIdentity(accountId, login, githubProviderId())
                        .getId());
        fixtureRows.update("UPDATE workspace SET deletion_requested_at = now() WHERE id = ?", deleted.getId());
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("Organization");
        installationCreated(GitHubAccountType.ORGANIZATION);

        adopt(admin, HttpStatus.CONFLICT);

        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
        assertThat(listed(admin).waitsFor()).isEqualTo(GitHubInstallationWait.DELETION);
        Account installer = linkedToGitHub("Installer", 4242L);
        givenTheCodeProves(4242L, true);
        assertThat(claim(installer, HttpStatus.OK).outcome())
                .isEqualTo(GitHubInstallationClaimDTO.Outcome.WAITING_FOR_DELETION);

        assertThat(lifecycle.purgeWorkspace(
                        WorkspaceContext.fromWorkspace(
                                workspaces.findById(deleted.getId()).orElseThrow(), Set.of(), null),
                        ownerOf(deleted)))
                .isTrue();
        assertThat(listed(admin)).satisfies(freed -> {
            assertThat(freed.waitsFor()).isEqualTo(GitHubInstallationWait.APPROVAL);
            assertThat(freed.joinsWorkspace()).isFalse();
        });
        adopt(admin, HttpStatus.OK);

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isPresent()
                .get()
                .isNotEqualTo(deleted.getId());
    }

    @Test
    void shouldRecordAnInstallationWhoseLoginSeveralUnboundWorkspacesShare() {
        createWorkspace("shared-c-" + accountId, "Shared C", login, AccountType.ORG, persistUser("c-" + accountId));
        createWorkspace("shared-d-" + accountId, "Shared D", login, AccountType.ORG, persistUser("d-" + accountId));

        installationCreated(GitHubAccountType.ORGANIZATION);

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
    }

    @Test
    void shouldRefuseToAdoptAnInstallationThatGitHubNoLongerHas() {
        installationCreated(GitHubAccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        doThrow(new InstallationNotFoundException(installationId))
                .when(appTokens)
                .installation(installationId);

        adopt(admin, HttpStatus.CONFLICT);

        assertUnchangedAndWithoutWorkspace();
    }

    @Test
    void shouldRefuseToAdoptASuspendedInstallation() {
        installationCreated(GitHubAccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        doReturn(new AppInstallation(
                        installationId,
                        "Organization",
                        new AppInstallation.Account(accountId, login, null),
                        Instant.now(),
                        null))
                .when(appTokens)
                .installation(installationId);

        adopt(admin, HttpStatus.CONFLICT);

        assertUnchangedAndWithoutWorkspace();
    }

    @Test
    void shouldRefuseToAdoptAnInstallationThatMovedToAnotherAccount() {
        installationCreated(GitHubAccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        doReturn(new AppInstallation(
                        installationId,
                        "Organization",
                        new AppInstallation.Account(accountId + 1, login, null),
                        null,
                        null))
                .when(appTokens)
                .installation(installationId);

        adopt(admin, HttpStatus.CONFLICT);

        assertUnchangedAndWithoutWorkspace();
    }

    @Test
    void shouldCreateTheWorkspaceWithTheAdoptingAdminAsOwnerAndAuditIt() {
        installationCreated(GitHubAccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("Organization");

        adopt(admin, HttpStatus.OK);

        Workspace workspace = recordedConnections
                .findInstallationWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();
        assertThat(workspace.getAccountLogin()).isEqualTo(login);
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(workspace.getId(), id(admin)))
                .map(Membership::getRole)
                .contains(Membership.WorkspaceRole.OWNER);
        assertThat(PracticeSettingsFixtures.catalogInstallations(workspace.getId()))
                .singleElement()
                .isNotNull();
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
        installationCreated(GitHubAccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Former admin");
        givenGitHubConfirms("Organization");
        doAnswer(asked -> {
                    assertThat(fixtureRows.update("UPDATE account SET app_role = 'USER' WHERE id = ?", id(admin)))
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
        installationCreated(GitHubAccountType.USER);
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("User");
        adopt(admin, HttpStatus.OK);
        Workspace adopted = recordedConnections
                .findInstallationWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();

        installationCreated(GitHubAccountType.USER);

        assertThat(recordedConnections
                        .findInstallationWorkspaceId(installationId)
                        .flatMap(workspaces::findById))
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

        installationCreated(GitHubAccountType.USER);

        assertThat(recordedConnections
                        .findInstallationWorkspaceId(installationId)
                        .flatMap(workspaces::findById)
                        .filter(w -> w.getStatus() != Workspace.WorkspaceStatus.PURGED))
                .isEmpty();
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.ADOPTED);
    }

    @Test
    void shouldFindNoInstallationToAdoptAfterItsUninstall() {
        installationCreated(GitHubAccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Late admin");
        givenGitHubConfirms("Organization");

        installationDeleted();
        adopt(admin, HttpStatus.NOT_FOUND);

        assertThat(requests.findById(installationId)).isEmpty();
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
    }

    @Test
    void shouldCloseTheAdoptedWorkspaceWhenItsInstallationIsUninstalled() {
        installationCreated(GitHubAccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("Organization");
        adopt(admin, HttpStatus.OK);
        Workspace adopted = recordedConnections
                .findInstallationWorkspaceId(installationId)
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
        installationCreated(GitHubAccountType.USER);
        Account admin = persistInstanceAdmin("Deciding admin");
        client.post()
                .uri("/admin/github-installations/{id}/decline", installationId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-admin-" + admin.getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        Account installer = linkedToGitHub("Installer", 4242L);
        givenGitHubConfirms("User");
        givenTheCodeProves(4242L, true);

        assertThat(claim(installer, HttpStatus.OK).outcome()).isEqualTo(GitHubInstallationClaimDTO.Outcome.DECLINED);
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.DECLINED);
    }

    @Test
    void shouldNameTheWorkspaceOnlyToItsMembers() {
        installationCreated(GitHubAccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Adopting admin");
        givenGitHubConfirms("Organization");
        adopt(admin, HttpStatus.OK);
        Workspace adopted = recordedConnections
                .findInstallationWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();
        Account outsider = linkedToGitHub("Organization member", 4242L);
        givenTheCodeProves(4242L, true);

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
        installationCreated(GitHubAccountType.ORGANIZATION);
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
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();

        givenGitHubConfirms("Organization");
        adopt(admin, HttpStatus.OK);

        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.ADOPTED);
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isPresent();
    }

    @Test
    void shouldListAnInstallationForTheInstanceAdminBeforeAndAfterItsAdoption() {
        installationCreated(GitHubAccountType.ORGANIZATION);
        Account admin = persistInstanceAdmin("Listing admin");

        assertThat(listed(admin)).satisfies(waiting -> {
            assertThat(waiting.accountLogin()).isEqualTo(login);
            assertThat(waiting.accountType()).isEqualTo(GitHubAccountType.ORGANIZATION);
            assertThat(waiting.status()).isEqualTo(GitHubInstallationStatus.PENDING);
            assertThat(waiting.decidedAt()).isNull();
            assertThat(waiting.waitsFor()).isEqualTo(GitHubInstallationWait.APPROVAL);
            assertThat(waiting.joinsWorkspace()).isFalse();
            assertThat(waiting.workspaceSlug()).isNull();
        });

        givenGitHubConfirms("Organization");
        adopt(admin, HttpStatus.OK);

        Workspace adopted = recordedConnections
                .findInstallationWorkspaceId(installationId)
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
        installationCreated(GitHubAccountType.ORGANIZATION);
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
        Account installer = linkedToGitHub("Installer", 4242L);
        givenGitHubConfirms("User");
        givenTheCodeProves(4242L, true);

        GitHubInstallationClaimDTO claim = claim(installer, HttpStatus.OK);

        assertThat(claim.outcome()).isEqualTo(GitHubInstallationClaimDTO.Outcome.AWAITING_APPROVAL);
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
        assertThat(request().getStatus()).isEqualTo(GitHubInstallationStatus.PENDING);
    }

    @Test
    void shouldSendTheInstallerToTheWorkspaceWhoseAdminDisconnectedGitHub() {
        Account installer = linkedToGitHub("Installer", 4242L);
        givenGitHubConfirms("User");
        givenTheCodeProves(4242L, true);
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
        Account installer = linkedToGitHub("Outsider", 4242L);
        givenTheCodeProves(4242L, false);

        claim(installer, HttpStatus.FORBIDDEN);

        assertThat(requests.findById(installationId)).isEmpty();
    }

    @Test
    void shouldRefuseAClaimFromAnAccountLinkedToAnotherGitHubUser() {
        Account installer = linkedToGitHub("Someone else", 4343L);
        givenGitHubConfirms("User");
        givenTheCodeProves(4242L, true);

        claim(installer, HttpStatus.FORBIDDEN);

        assertThat(requests.findById(installationId)).isEmpty();
    }

    @Test
    void shouldConnectTheNamedWorkspaceWhenItsAdminOwnsTheAccount() {
        Account admin = linkedToGitHub("Admin", 4242L);
        Workspace workspace = administeredBy(admin, "named-" + accountId);
        givenGitHubConfirms("Organization");
        givenTheCodeProvesOwnership(4242L, true);

        var claimed = claimFor(workspace.getWorkspaceSlug(), admin, HttpStatus.OK);
        var repeated = claimFor(workspace.getWorkspaceSlug(), admin, HttpStatus.OK);

        assertThat(claimed)
                .isEqualTo(new GitHubInstallationClaimDTO(
                        GitHubInstallationClaimDTO.Outcome.READY, workspace.getWorkspaceSlug()));
        assertThat(repeated).isEqualTo(claimed);
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .contains(workspace.getId());
        assertThat(connections.findByWorkspaceIdAndKind(workspace.getId(), IntegrationKind.GITHUB))
                .singleElement()
                .extracting(Connection::getState)
                .isEqualTo(ConnectionState.ACTIVE);
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).isEmpty();
    }

    @Test
    void shouldRefuseANamedWorkspaceThatTheCallerDoesNotAdminister() {
        Account installer = linkedToGitHub("Installer", 4242L);
        Workspace foreign = administeredBy(persistAccount("Other admin"), "foreign-" + accountId);
        Workspace joined = administeredBy(persistAccount("Joined admin"), "joined-" + accountId);
        workspaceMembershipService.createMembership(joined, id(installer), Membership.WorkspaceRole.MEMBER);
        givenGitHubConfirms("Organization");
        givenTheCodeProvesOwnership(4242L, true);

        for (String slug : List.of(foreign.getWorkspaceSlug(), joined.getWorkspaceSlug(), "no-such-workspace")) {
            claimFor(slug, installer, HttpStatus.FORBIDDEN);
        }

        // Refused before the one-time code is used.
        verify(userAuthorization, never()).exchangeCode(anyString());
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
    }

    /** Access to an installation can be less than its account gives, so it does not connect a workspace. */
    @Test
    void shouldRefuseANamedWorkspaceWhenTheCallerDoesNotOwnTheAccount() {
        Account admin = linkedToGitHub("Admin", 4242L);
        Workspace workspace = administeredBy(admin, "named-" + accountId);
        givenGitHubConfirms("Organization");
        givenTheCodeProvesOwnership(4242L, false);

        claimFor(workspace.getWorkspaceSlug(), admin, HttpStatus.FORBIDDEN);

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
    }

    @Test
    void shouldRefuseANamedWorkspaceWhenTheAdminLosesTheRoleWhileGitHubAnswers() {
        Account admin = linkedToGitHub("Admin", 4242L);
        Workspace workspace = administeredBy(admin, "named-" + accountId);
        givenTheCodeProvesOwnership(4242L, true);
        doAnswer(call -> {
                    fixtureRows.update(
                            "UPDATE membership SET role = 'MEMBER' WHERE workspace_id = ? AND account_id = ?",
                            workspace.getId(),
                            admin.getId());
                    return confirmed("Organization");
                })
                .when(appTokens)
                .installation(installationId);

        claimFor(workspace.getWorkspaceSlug(), admin, HttpStatus.FORBIDDEN);

        assertThat(connections.findByWorkspaceIdAndKind(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
    }

    @Test
    void shouldRefuseANamedWorkspaceWhenAnotherOneHasTheInstallation() {
        Account admin = linkedToGitHub("Admin", 4242L);
        Workspace holder = administeredBy(admin, "holder-" + accountId);
        Workspace named = administeredBy(admin, "named-" + accountId);
        givenGitHubConfirms("Organization");
        givenTheCodeProvesOwnership(4242L, true);
        claimFor(holder.getWorkspaceSlug(), admin, HttpStatus.OK);

        claimFor(named.getWorkspaceSlug(), admin, HttpStatus.CONFLICT);

        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .contains(holder.getId());
        assertThat(connections.findByWorkspaceIdAndKind(named.getId(), IntegrationKind.GITHUB))
                .isEmpty();
    }

    @Test
    void shouldEraseAPersonsUnadoptedInstallationAndKeepTheDecidersDecision() {
        installationCreated(GitHubAccountType.USER);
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

    private void installationCreated(GitHubAccountType type) {
        binding.report(new InstallationData(installationId, accountId, login, type, null, List.of(), null));
    }

    private void installationDeleted() {
        binding.end(installationId);
    }

    /** The person uninstalled the app. The next installation of the same account has a new ID. */
    private Workspace closedWorkspaceOfAPerson(Account admin) {
        installationCreated(GitHubAccountType.USER);
        givenGitHubConfirms("User");
        adopt(admin, HttpStatus.OK);
        Workspace workspace = recordedConnections
                .findInstallationWorkspaceId(installationId)
                .flatMap(workspaces::findById)
                .orElseThrow();
        installationDeleted();
        installationId--;
        return workspace;
    }

    private void someoneStartsToConnect() {
        String name = "elsewhere-" + accountId;
        User owner = persistUser(name);
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, owner);
        Workspace elsewhere = createWorkspace(name, name, name, AccountType.ORG, owner);
        states.issue(elsewhere.getId(), IntegrationKind.GITHUB, ownerOf(elsewhere));
    }

    private void assertReopenedWithTheInstallation(Workspace closed) {
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .contains(closed.getId());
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
        assertThat(recordedConnections.findInstallationWorkspaceId(installationId))
                .isEmpty();
        assertThat(workspaces.findAllByAccountLoginIgnoreCase(login)).isEmpty();
    }

    private void givenGitHubConfirms(String targetType) {
        doReturn(confirmed(targetType)).when(appTokens).installation(installationId);
    }

    private AppInstallation confirmed(String targetType) {
        return new AppInstallation(
                installationId, targetType, new AppInstallation.Account(accountId, login, null), null, null);
    }

    private void givenTheCodeProves(long githubUserId, boolean accessible) {
        when(userAuthorization.isConfigured()).thenReturn(true);
        when(userAuthorization.exchangeCode("code-1")).thenReturn("ghu_user");
        when(userAuthorization.findAccessibleInstallation("ghu_user", installationId))
                .thenReturn(
                        accessible
                                ? Optional.of(new UserInstallation(
                                        installationId, "User", new UserInstallation.Account(accountId, login)))
                                : Optional.empty());
        when(userAuthorization.userId("ghu_user")).thenReturn(githubUserId);
    }

    private Account linkedToGitHub(String name, long githubUserId) {
        Account account = persistAccount(name);
        Identity link = new Identity();
        link.setAccount(account);
        link.setProviderId(githubProviderId());
        link.setProviderUserKey(Long.toString(githubUserId));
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

    private Workspace administeredBy(Account admin, String name) {
        Workspace workspace = createWorkspace(name, name, name, AccountType.ORG, persistUser("owner-" + name));
        workspaceMembershipService.createMembership(workspace, id(admin), Membership.WorkspaceRole.ADMIN);
        return workspace;
    }

    private void givenTheCodeProvesOwnership(long githubUserId, boolean owner) {
        givenTheCodeProves(githubUserId, true);
        when(userAuthorization.findAccessibleInstallation("ghu_user", installationId))
                .thenReturn(Optional.of(new UserInstallation(
                        installationId, "Organization", new UserInstallation.Account(accountId, login))));
        when(userAuthorization.ownsOrganization("ghu_user", login)).thenReturn(owner);
    }

    private GitHubInstallationClaimDTO claimFor(String slug, Account caller, HttpStatus status) {
        var answer = client.post()
                .uri("/github-installations/{id}/claim", installationId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + caller.getId()))
                .bodyValue(Map.of("code", "code-1", "workspaceSlug", slug))
                .exchange()
                .expectStatus()
                .isEqualTo(status);
        if (status != HttpStatus.OK) {
            answer.expectBody(Void.class);
            return new GitHubInstallationClaimDTO(GitHubInstallationClaimDTO.Outcome.AWAITING_APPROVAL, null);
        }
        return Objects.requireNonNull(answer.expectBody(GitHubInstallationClaimDTO.class)
                .returnResult()
                .getResponseBody());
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
