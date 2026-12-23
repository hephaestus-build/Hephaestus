package de.tum.cit.aet.hephaestus.accounts.auth.stepup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;

// Bearer clients must pass the same recent-sign-in gate as the SPA.
class StepUpGateIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Autowired
    private AuthEventRepository authEventRepository;

    @Autowired
    private AuthProperties authProperties;

    @Autowired
    private InstallationConnections installationConnections;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private MembershipRepository membershipRepository;

    @Autowired
    private IssuedJwtRepository issuedJwtRepository;

    @Autowired
    private WorkspaceLlmConnectionRepository connectionRepository;

    @Test
    void shouldAskAStaleSessionToConfirmAccessBeforeItSignsOutEveryOtherSession() {
        Account owner = persistUser("Cautious Cora");
        long ownerId = persistedId(owner.getId());
        tokenFor(owner, Instant.now());
        String stale = tokenFor(owner, staleSignIn());

        webTestClient
                .delete()
                .uri("/user/sessions")
                .headers(h -> h.setBearerAuth(stale))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(issuedJwtRepository.findActiveByAccountId(ownerId, Instant.now()))
                .hasSize(2);
    }

    @Test
    void shouldAskAStaleSessionToConfirmAccessBeforeItEndsOneOtherSession() {
        Account owner = persistUser("Quick Quinn");
        long ownerId = persistedId(owner.getId());
        HephaestusJwtIssuer.Token other = jwtIssuer.issue(ownerId, TokenConstraints.session(null, Instant.now()), null);
        String stale = tokenFor(owner, staleSignIn());

        webTestClient
                .delete()
                .uri("/user/sessions/{sessionId}", other.jti())
                .headers(h -> h.setBearerAuth(stale))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(issuedJwtRepository.findActiveByAccountId(ownerId, Instant.now()))
                .hasSize(2);
    }

    @Test
    void shouldKeepTheAccountMenuSignOutAvailableWithAStaleSignIn() {
        Account owner = persistUser("Signing Out Sam");
        long ownerId = persistedId(owner.getId());
        String stale = tokenFor(owner, staleSignIn());

        webTestClient
                .post()
                .uri("/auth/logout")
                .headers(h -> h.setBearerAuth(stale))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(issuedJwtRepository.findActiveByAccountId(ownerId, Instant.now()))
                .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndOtherSessionsAfterARecentSignIn(boolean allOthers) {
        Account owner = persistUser("Confirmed Cora");
        long ownerId = persistedId(owner.getId());
        HephaestusJwtIssuer.Token other = jwtIssuer.issue(ownerId, TokenConstraints.session(null, Instant.now()), null);
        String fresh = tokenFor(owner, Instant.now());

        webTestClient
                .delete()
                .uri(allOthers ? "/user/sessions" : "/user/sessions/" + other.jti())
                .headers(h -> h.setBearerAuth(fresh))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(issuedJwtRepository.findActiveByAccountId(ownerId, Instant.now()))
                .hasSize(1);
        assertThat(issuedJwtRepository.findById(other.jti()).orElseThrow().getRevokedAt())
                .isNotNull();
        assertThat(authEventRepository.findByAccountSince(ownerId, Instant.now().minusSeconds(60)))
                .anySatisfy(event -> {
                    assertThat(event.getEventType()).isEqualTo(AuthEvent.EventType.JWT_REVOKED);
                    assertThat(event.getResult()).isEqualTo(AuthEvent.Result.SUCCESS);
                });
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void aStaleAdminIsAskedToConfirmAccessAndTheRoleIsUnchanged() {
        Account admin = persistAdmin("Stale Sam");
        Account victim = persistUser("Unchanged Ursula");
        long victimId = persistedId(victim.getId());

        webTestClient
                .patch()
                .uri("/admin/users/{id}", victimId)
                .headers(h -> h.setBearerAuth(tokenFor(admin, staleSignIn())))
                .bodyValue(Map.of("appRole", "APP_ADMIN"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString())
                .jsonPath("$.maxAgeSeconds")
                .isEqualTo(authProperties.stepUpMaxAge().toSeconds());

        assertThat(accountRepository.findById(victimId))
                .get()
                .extracting(Account::getAppRole)
                .isEqualTo(Account.AppRole.USER);
    }

    @Test
    void aRefusalIsRecordedAgainstTheAdminWhoAttemptedIt() {
        Account admin = persistAdmin("Audited Ada");
        Account victim = persistUser("Untouched Uma");
        long adminId = persistedId(admin.getId());

        webTestClient
                .patch()
                .uri("/admin/users/{id}", persistedId(victim.getId()))
                .headers(h -> h.setBearerAuth(tokenFor(admin, staleSignIn())))
                .bodyValue(Map.of("appRole", "APP_ADMIN"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(authEventRepository.findByAccountSince(adminId, Instant.now().minus(Duration.ofMinutes(5))))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getEventType()).isEqualTo(AuthEvent.EventType.APP_ROLE_CHANGED);
                    assertThat(event.getResult()).isEqualTo(AuthEvent.Result.FAILURE);
                    assertThat(event.getAccountId()).isEqualTo(adminId);
                    assertThat(event.getFailureReason()).isEqualTo(StepUpRequiredException.CODE);
                });
    }

    /** A session with no {@code auth_time} at all is not a session that signed in a moment ago. */
    @Test
    void aSessionWithoutARecordedSignInIsRefused() {
        Account admin = persistAdmin("Claimless Cleo");
        Account victim = persistUser("Safe Sofia");

        webTestClient
                .patch()
                .uri("/admin/users/{id}", persistedId(victim.getId()))
                .headers(h -> h.setBearerAuth(tokenFor(admin, null)))
                .bodyValue(Map.of("appRole", "APP_ADMIN"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());
    }

    @Test
    void aFreshAdminChangesTheRole() {
        Account admin = persistAdmin("Fresh Fran");
        Account victim = persistUser("Promoted Pia");
        long victimId = persistedId(victim.getId());

        webTestClient
                .patch()
                .uri("/admin/users/{id}", victimId)
                .headers(h -> h.setBearerAuth(tokenFor(admin, Instant.now())))
                .bodyValue(Map.of("appRole", "APP_ADMIN"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(accountRepository.findById(victimId))
                .get()
                .extracting(Account::getAppRole)
                .isEqualTo(Account.AppRole.APP_ADMIN);
    }

    /** An admin surface with a recorded exemption stays reachable on the same stale session. */
    @Test
    void anExemptAdminReadIsUnaffectedByAStaleSignIn() {
        Account admin = persistAdmin("Reading Rita");

        webTestClient
                .get()
                .uri("/admin/users")
                .headers(h -> h.setBearerAuth(tokenFor(admin, staleSignIn())))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    /** View as user is removed. A tab still open on it is refused and records no view. */
    @Test
    void shouldRefuseARequestThatStillCarriesTheRemovedUserViewHeaders() {
        Account admin = persistAdmin("Viewing Vera");
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug("stale-user-view");
        workspace.setDisplayName("User view step-up");
        workspace.setAccountLogin("support");
        workspace.setAccountType(AccountType.USER);
        workspace.setRepositorySelection(RepositorySelection.ALL);
        workspaceRepository.save(workspace);

        webTestClient
                .get()
                .uri("/workspaces/stale-user-view/practices/standings")
                .headers(h -> h.setBearerAuth(tokenFor(admin, Instant.now())))
                .header("X-User-View-Workspace", "stale-user-view")
                .header("X-User-View-Account", "99")
                .header("X-User-View-Reason", "Support")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.title")
                .isEqualTo("Removed request headers");
        webTestClient
                .get()
                .uri("/workspaces/stale-user-view/practices/standings")
                .header("X-User-View-Account", "99")
                .exchange()
                .expectStatus()
                .isBadRequest();

        assertThat(authEventRepository.findByAccountSince(
                        persistedId(admin.getId()), Instant.now().minusSeconds(60)))
                .noneMatch(event -> event.getEventType() == AuthEvent.EventType.USER_VIEW);
    }

    /**
     * A stale session must not change where practices come from: pointed at a repository that its holder can merge into,
     * the practice repository would supply the criteria and scripts of every review (ADR 0118).
     */
    @Test
    void aStaleAdminIsAskedToConfirmAccessBeforeChangingThePracticeRepository() {
        Workspace workspace = workspace("stale-practice-repository");
        Account admin = persistUser("Stale Admin Ada");
        join(workspace, admin, Membership.WorkspaceRole.ADMIN);
        String stale = tokenFor(admin, staleSignIn());
        String root = "/workspaces/stale-practice-repository/practice-repository";

        webTestClient
                .put()
                .uri(root)
                .headers(h -> h.setBearerAuth(stale))
                .bodyValue(Map.of("repositoryItemId", "1"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri(root)
                .headers(h -> h.setBearerAuth(stale))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        webTestClient
                .put()
                .uri(root + "/practices/any-practice/edited-in")
                .headers(h -> h.setBearerAuth(stale))
                .bodyValue(Map.of("editedIn", "REPOSITORY"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        assertThat(authEventRepository.findByAccountSince(
                        persistedId(admin.getId()), Instant.now().minusSeconds(60)))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.PRACTICE_REPOSITORY_CHANGE)
                .hasSize(3)
                .allSatisfy(event -> assertThat(event.getResult()).isEqualTo(AuthEvent.Result.FAILURE));
    }

    /**
     * A stale session must not store or replace a workspace's own provider key: the connection decides where the
     * workspace's code and questions are sent. The same admin, signed in recently, connects the provider.
     */
    @Test
    void aStaleAdminIsAskedToConfirmAccessBeforeStoringOrReplacingTheWorkspaceProviderKey() {
        Workspace workspace = workspace("stale-provider-key");
        Account admin = persistUser("Stale Admin Kai");
        join(workspace, admin, Membership.WorkspaceRole.ADMIN);
        String root = "/workspaces/stale-provider-key/llm/connections";
        Map<String, String> connect = Map.of(
                "slug", "own-provider",
                "displayName", "Own provider",
                "baseUrl", LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                "apiProtocol", "openai-completions",
                "apiKey", "sk-first-key-1111");

        webTestClient
                .post()
                .uri(root)
                .headers(h -> h.setBearerAuth(tokenFor(admin, staleSignIn())))
                .bodyValue(connect)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());
        assertThat(connectionRepository.findByWorkspaceId(workspace.getId())).isEmpty();

        webTestClient
                .post()
                .uri(root)
                .headers(h -> h.setBearerAuth(tokenFor(admin, Instant.now())))
                .bodyValue(connect)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
        long connectionId = persistedId(connectionRepository
                .findByWorkspaceIdAndSlug(workspace.getId(), "own-provider")
                .orElseThrow()
                .getId());
        String storedKey = sealedKey(connectionId);
        assertThat(storedKey).isNotNull();

        webTestClient
                .patch()
                .uri(root + "/{id}", connectionId)
                .headers(h -> h.setBearerAuth(tokenFor(admin, staleSignIn())))
                .bodyValue(Map.of("displayName", "Replaced provider", "apiKey", "sk-other-key-2222"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(connectionRepository.findById(connectionId))
                .get()
                .extracting(WorkspaceLlmConnection::getDisplayName)
                .isEqualTo("Own provider");
        assertThat(sealedKey(connectionId)).isEqualTo(storedKey);
        assertThat(authEventRepository.findByAccountSince(
                        persistedId(admin.getId()), Instant.now().minusSeconds(60)))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_LLM_CONNECTION_CHANGE)
                .hasSize(2)
                .allSatisfy(event -> {
                    assertThat(event.getResult()).isEqualTo(AuthEvent.Result.FAILURE);
                    assertThat(event.getFailureReason()).isEqualTo(StepUpRequiredException.CODE);
                });
    }

    @Test
    void aStaleOwnerIsAskedToConfirmAccessBeforeGrantingOwnerAndNothingChanges() {
        Workspace workspace = workspace("stale-owner-grant");
        Account owner = persistUser("Stale Owner Olga");
        Account member = persistUser("Member Mia");
        join(workspace, owner, Membership.WorkspaceRole.OWNER);
        join(workspace, member, Membership.WorkspaceRole.MEMBER);

        webTestClient
                .post()
                .uri("/workspaces/stale-owner-grant/members/assign")
                .headers(h -> h.setBearerAuth(tokenFor(owner, staleSignIn())))
                .bodyValue(Map.of("accountId", String.valueOf(member.getId()), "role", "OWNER"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(role(workspace, member)).isEqualTo(Membership.WorkspaceRole.MEMBER);
        assertThat(authEventRepository.findByAccountSince(
                        persistedId(owner.getId()), Instant.now().minusSeconds(60)))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_OWNER_CHANGE)
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getResult()).isEqualTo(AuthEvent.Result.FAILURE);
                    assertThat(event.getFailureReason()).isEqualTo(StepUpRequiredException.CODE);
                    assertThat(event.getWorkspaceId()).isEqualTo(workspace.getId());
                });
    }

    @Test
    void aStaleInstanceAdminIsAskedToConfirmAccessBeforeAppointingAnOwnerAndNothingChanges() {
        Workspace workspace = workspace("stale-owner-appointment");
        Account admin = persistAdmin("Stale Admin Abe");
        Account member = persistUser("Member Max");
        join(workspace, member, Membership.WorkspaceRole.MEMBER);

        webTestClient
                .post()
                .uri("/workspaces/stale-owner-appointment/members/owner")
                .headers(h -> h.setBearerAuth(tokenFor(admin, staleSignIn())))
                .bodyValue(Map.of("accountId", String.valueOf(member.getId())))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(role(workspace, member)).isEqualTo(Membership.WorkspaceRole.MEMBER);
        assertThat(authEventRepository.findByAccountSince(
                        persistedId(admin.getId()), Instant.now().minusSeconds(60)))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_OWNER_CHANGE)
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getResult()).isEqualTo(AuthEvent.Result.FAILURE);
                    assertThat(event.getFailureReason()).isEqualTo(StepUpRequiredException.CODE);
                });
    }

    @Test
    void aStaleOwnerCanNeitherDemoteNorRemoveAnotherOwner() {
        Workspace workspace = workspace("stale-owner-demote");
        Account owner = persistUser("Stale Owner Otto");
        Account other = persistUser("Other Owner Oona");
        join(workspace, owner, Membership.WorkspaceRole.OWNER);
        join(workspace, other, Membership.WorkspaceRole.OWNER);

        webTestClient
                .post()
                .uri("/workspaces/stale-owner-demote/members/assign")
                .headers(h -> h.setBearerAuth(tokenFor(owner, staleSignIn())))
                .bodyValue(Map.of("accountId", String.valueOf(other.getId()), "role", "ADMIN"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri("/workspaces/stale-owner-demote/members/{id}", persistedId(other.getId()))
                .headers(h -> h.setBearerAuth(tokenFor(owner, staleSignIn())))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        Membership kept = membershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), persistedId(other.getId()))
                .orElseThrow();
        assertThat(kept.getRole()).isEqualTo(Membership.WorkspaceRole.OWNER);
        assertThat(kept.getLeftAt()).isNull();
    }

    /** An ordinary role change, and an owner lowering their own role, stay one step on the same stale session. */
    @Test
    void aStaleOwnerStillMakesAnAdminAndLowersTheirOwnRole() {
        Workspace workspace = workspace("stale-owner-ordinary");
        Account owner = persistUser("Stale Owner Oskar");
        Account other = persistUser("Second Owner Odile");
        Account member = persistUser("Member Mo");
        join(workspace, owner, Membership.WorkspaceRole.OWNER);
        join(workspace, other, Membership.WorkspaceRole.OWNER);
        join(workspace, member, Membership.WorkspaceRole.MEMBER);

        webTestClient
                .post()
                .uri("/workspaces/stale-owner-ordinary/members/assign")
                .headers(h -> h.setBearerAuth(tokenFor(owner, staleSignIn())))
                .bodyValue(Map.of("accountId", String.valueOf(member.getId()), "role", "ADMIN"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        webTestClient
                .post()
                .uri("/workspaces/stale-owner-ordinary/members/assign")
                .headers(h -> h.setBearerAuth(tokenFor(owner, staleSignIn())))
                .bodyValue(Map.of("accountId", String.valueOf(owner.getId()), "role", "ADMIN"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(role(workspace, member)).isEqualTo(Membership.WorkspaceRole.ADMIN);
        assertThat(role(workspace, owner)).isEqualTo(Membership.WorkspaceRole.ADMIN);
    }

    @Test
    void aStaleOwnerIsNotAskedToConfirmAccessForAnAccountWithoutAMembershipRecord() {
        Workspace workspace = workspace("stale-owner-no-member");
        Account owner = persistUser("Stale Owner Oda");
        Account elsewhere = persistUser("Elsewhere Eli");
        join(workspace, owner, Membership.WorkspaceRole.OWNER);

        for (long account : List.of(persistedId(elsewhere.getId()), Long.MAX_VALUE)) {
            webTestClient
                    .post()
                    .uri("/workspaces/stale-owner-no-member/members/assign")
                    .headers(h -> h.setBearerAuth(tokenFor(owner, staleSignIn())))
                    .bodyValue(Map.of("accountId", String.valueOf(account), "role", "OWNER"))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }

        assertThat(authEventRepository.findByAccountSince(
                        persistedId(owner.getId()), Instant.now().minusSeconds(60)))
                .noneMatch(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_OWNER_CHANGE);
    }

    @Test
    void aFreshOwnerGrantsOwner() {
        Workspace workspace = workspace("fresh-owner-grant");
        Account owner = persistUser("Fresh Owner Flora");
        Account member = persistUser("Member Max");
        join(workspace, owner, Membership.WorkspaceRole.OWNER);
        join(workspace, member, Membership.WorkspaceRole.MEMBER);

        webTestClient
                .post()
                .uri("/workspaces/fresh-owner-grant/members/assign")
                .headers(h -> h.setBearerAuth(tokenFor(owner, Instant.now())))
                .bodyValue(Map.of("accountId", String.valueOf(member.getId()), "role", "OWNER"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(role(workspace, member)).isEqualTo(Membership.WorkspaceRole.OWNER);
    }

    @Test
    void aStaleSessionCannotDeleteItsOwnAccount() {
        Account person = persistUser("Stale Deleter Dana");
        long personId = persistedId(person.getId());

        webTestClient
                .delete()
                .uri("/user")
                .headers(h -> h.setBearerAuth(tokenFor(person, staleSignIn())))
                .header("X-Confirm-Delete", String.valueOf(personId))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(accountRepository.findById(personId))
                .get()
                .extracting(Account::getStatus)
                .isEqualTo(Account.Status.ACTIVE);
        assertThat(authEventRepository.findByAccountSince(
                        personId, Instant.now().minusSeconds(60)))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.ACCOUNT_DELETED)
                .singleElement()
                .extracting(AuthEvent::getResult)
                .isEqualTo(AuthEvent.Result.FAILURE);
    }

    @Test
    void aStaleOwnerCannotDeleteTheWorkspace() {
        Workspace workspace = workspace("stale-owner-delete");
        Account owner = persistUser("Stale Owner Pia");
        join(workspace, owner, Membership.WorkspaceRole.OWNER);

        webTestClient
                .delete()
                .uri("/workspaces/stale-owner-delete")
                .headers(h -> h.setBearerAuth(tokenFor(owner, staleSignIn())))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(workspaceRepository.findById(workspace.getId()))
                .get()
                .extracting(Workspace::getStatus)
                .isEqualTo(Workspace.WorkspaceStatus.ACTIVE);
        assertThat(authEventRepository.findByAccountSince(
                        persistedId(owner.getId()), Instant.now().minusSeconds(60)))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_DELETION)
                .singleElement()
                .extracting(AuthEvent::getResult)
                .isEqualTo(AuthEvent.Result.FAILURE);
    }

    @Test
    void onlyAnOwnerWhoSignedInRecentlySetsTheErasureDateOfAClosedWorkspace() {
        Workspace workspace = workspace("closed-erasure-date");
        workspace.close();
        workspaceRepository.save(workspace);
        Account owner = persistUser("Closing Owner Ola");
        Account admin = persistUser("Closing Admin Ari");
        join(workspace, owner, Membership.WorkspaceRole.OWNER);
        join(workspace, admin, Membership.WorkspaceRole.ADMIN);

        erasureDate(workspace, HttpMethod.PUT, admin, Instant.now())
                .isForbidden()
                .expectBody(Void.class);
        erasureDate(workspace, HttpMethod.PUT, owner, staleSignIn())
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());
        assertThat(eraseAfter(workspace)).isNull();

        erasureDate(workspace, HttpMethod.PUT, owner, Instant.now())
                .isOk()
                .expectBody()
                .jsonPath("$.eraseAfter")
                .isNotEmpty();
        assertThat(eraseAfter(workspace)).isNotNull();

        erasureDate(workspace, HttpMethod.DELETE, admin, Instant.now())
                .isForbidden()
                .expectBody(Void.class);
        assertThat(eraseAfter(workspace)).isNotNull();
        erasureDate(workspace, HttpMethod.DELETE, owner, staleSignIn()).isOk().expectBody(Void.class);
        assertThat(eraseAfter(workspace)).isNull();
    }

    @Test
    void anOwnerCannotSetAnErasureDateForAWorkspaceThatIsNotClosed() {
        Workspace workspace = workspace("open-erasure-date");
        Account owner = persistUser("Open Owner Oda");
        join(workspace, owner, Membership.WorkspaceRole.OWNER);

        erasureDate(workspace, HttpMethod.PUT, owner, Instant.now())
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);

        assertThat(eraseAfter(workspace)).isNull();
    }

    private StatusAssertions erasureDate(Workspace workspace, HttpMethod method, Account account, Instant signIn) {
        return webTestClient
                .method(method)
                .uri("/workspaces/{slug}/status/erasure", workspace.getWorkspaceSlug())
                .headers(h -> h.setBearerAuth(tokenFor(account, signIn)))
                .exchange()
                .expectStatus();
    }

    private @Nullable Object eraseAfter(Workspace workspace) {
        return jdbc.queryForObject("SELECT erase_after FROM workspace WHERE id = ?", Object.class, workspace.getId());
    }

    /** Adopting an installation creates a workspace with the admin as owner, so a stale session cannot. */
    @Test
    void aStaleAdminCannotAdoptAGitHubInstallation() {
        Account admin = persistAdmin("Stale Adopter Ada");
        long installationId = 7_700_001L;
        jdbc.update(
                "INSERT INTO github_installation (installation_id, account_id, account_login, account_type,"
                        + " status, received_at) VALUES (?, 7700002, 'stale-adoption', 'ORGANIZATION', 'PENDING', now())",
                installationId);

        webTestClient
                .post()
                .uri("/admin/github-installations/{id}/adopt", installationId)
                .headers(h -> h.setBearerAuth(tokenFor(admin, staleSignIn())))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        assertThat(jdbc.queryForObject(
                        "SELECT status FROM github_installation WHERE installation_id = ?",
                        String.class,
                        installationId))
                .isEqualTo("PENDING");
        assertThat(installationConnections.findWorkspaceId(installationId)).isEmpty();
    }

    /** Who runs the server is a promise to everyone who uses it, so a stale session cannot change it. */
    @Test
    void aStaleAdminCannotChangeTheOperatorStatement() {
        Account admin = persistAdmin("Stale Operator Olga");
        long adminId = persistedId(admin.getId());

        webTestClient
                .put()
                .uri("/admin/settings/operator")
                .headers(h -> h.setBearerAuth(tokenFor(admin, staleSignIn())))
                .header("If-Match", "\"0\"")
                .bodyValue(Map.of(
                        "name", "Example University", "statementUrl", "", "notEmployer", true, "supportResources", ""))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

        // The refusal is the only event: no change was recorded, so none was made.
        assertThat(authEventRepository.findByAccountSince(adminId, Instant.now().minusSeconds(60)))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.OPERATOR_STATEMENT_CHANGED)
                .singleElement()
                .extracting(AuthEvent::getResult)
                .isEqualTo(AuthEvent.Result.FAILURE);
    }

    /** A confirmed address lets the server replace webhooks and tokens, so a stale session confirms and holds nothing. */
    @Test
    void aStaleAdminCannotConfirmTheAddressOrHoldProviderChanges() {
        Account admin = persistAdmin("Stale Mover Mona");
        long adminId = persistedId(admin.getId());
        String token = tokenFor(admin, staleSignIn());
        var before = jdbc.queryForList(
                "SELECT public_address, provider_changes_held, version FROM instance_settings WHERE id = 1");

        for (var request : List.of(
                webTestClient
                        .put()
                        .uri("/admin/settings/public-address")
                        .header("If-Match", "\"0\"")
                        .headers(h -> h.setBearerAuth(token))
                        .bodyValue(Map.of("address", "https://example.org")),
                webTestClient.post().uri("/admin/settings/public-address/hold").headers(h -> h.setBearerAuth(token)))) {
            request.exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody()
                    .jsonPath("$.type")
                    .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());
        }

        assertThat(jdbc.queryForList(
                        "SELECT public_address, provider_changes_held, version FROM instance_settings WHERE id = 1"))
                .isEqualTo(before);
        assertThat(authEventRepository.findByAccountSince(adminId, Instant.now().minusSeconds(60)))
                .filteredOn(event -> event.getEventType() == AuthEvent.EventType.PUBLIC_ADDRESS_CONFIRMED
                        || event.getEventType() == AuthEvent.EventType.PROVIDER_CHANGES_HELD)
                .extracting(AuthEvent::getResult)
                .containsExactly(AuthEvent.Result.FAILURE, AuthEvent.Result.FAILURE);
    }

    /** Stopping the restore checks is final, so a stale session cannot stop them. */
    @Test
    void aStaleAdminCannotStopTheRestoreChecks() {
        Account admin = persistAdmin("Stale Restorer Rhea");
        long adminId = persistedId(admin.getId());
        Instant heldSince = Objects.requireNonNull(jdbc.queryForObject(
                        "INSERT INTO restore_barrier (id, held_since) VALUES (1, now()) RETURNING held_since",
                        Timestamp.class))
                .toInstant();
        try {
            webTestClient
                    .post()
                    .uri("/admin/restore-barrier/stop-checks")
                    .headers(h -> h.setBearerAuth(tokenFor(admin, staleSignIn())))
                    .bodyValue(Map.of("heldSince", heldSince.toString()))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody()
                    .jsonPath("$.type")
                    .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());

            // With nothing pending, a stop would have lifted the barrier.
            assertThat(jdbc.queryForObject("SELECT lifted_at IS NULL FROM restore_barrier", Boolean.class))
                    .isTrue();
            assertThat(authEventRepository.findByAccountSince(
                            adminId, Instant.now().minusSeconds(60)))
                    .filteredOn(event -> event.getEventType() == AuthEvent.EventType.RESTORE_CHECKS_STOPPED)
                    .singleElement()
                    .extracting(AuthEvent::getResult)
                    .isEqualTo(AuthEvent.Result.FAILURE);
        } finally {
            jdbc.update("DELETE FROM restore_barrier");
        }
    }

    private Workspace workspace(String slug) {
        Workspace workspace = new Workspace();
        workspace.setWorkspaceSlug(slug);
        workspace.setDisplayName(slug);
        workspace.setAccountLogin(slug);
        workspace.setAccountType(AccountType.ORG);
        workspace.setRepositorySelection(RepositorySelection.ALL);
        return workspaceRepository.save(workspace);
    }

    private void join(Workspace workspace, Account account, Membership.WorkspaceRole role) {
        Membership membership = new Membership();
        membership.setWorkspace(workspace);
        membership.setId(new Membership.Id(workspace.getId(), persistedId(account.getId())));
        membership.setRole(role);
        membershipRepository.save(membership);
    }

    private Membership.WorkspaceRole role(Workspace workspace, Account account) {
        return membershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), persistedId(account.getId()))
                .orElseThrow()
                .getRole();
    }

    private @Nullable String sealedKey(long connectionId) {
        return jdbc.queryForObject(
                "SELECT api_key FROM workspace_llm_connection WHERE id = ?", String.class, connectionId);
    }

    private Instant staleSignIn() {
        return Instant.now().minus(authProperties.stepUpMaxAge()).minus(Duration.ofMinutes(1));
    }

    private String tokenFor(Account account, @Nullable Instant authTime) {
        return jwtIssuer
                .issue(Objects.requireNonNull(account.getId()), TokenConstraints.session(null, authTime), null)
                .value();
    }

    private Account persistAdmin(String displayName) {
        Account account = new Account(displayName);
        account.setAppRole(Account.AppRole.APP_ADMIN);
        return accountRepository.save(account);
    }

    private Account persistUser(String displayName) {
        Account account = new Account(displayName);
        account.setAppRole(Account.AppRole.USER);
        return accountRepository.save(account);
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
