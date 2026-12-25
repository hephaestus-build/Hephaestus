package de.tum.cit.aet.hephaestus.accounts.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * {@code PATCH /admin/users/{id}} — the super-admin role change against the <b>real</b> security
 * chain (genuine cookie-JWT, no mock decoder), mirroring {@code AccountUnlinkIdentityIntegrationTest}.
 *
 * <p>{@link LastAdministratorIntegrationTest} has the cases of an instance with no other administrator.
 */
class AccountAdminRoleIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Autowired
    private IssuedJwtRepository issuedJwtRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void listsAccountsAsANumberedPageInAStableOrder() {
        Account reader = persistAdmin("Reading Admin");
        persistAdmin("Second Admin");
        // The accounts of other tests count too.
        var total = new AtomicInteger();

        webTestClient
                .get()
                .uri("/admin/users?page=0&size=1")
                .headers(h -> h.setBearerAuth(tokenFor(reader)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.page")
                .isEqualTo(0)
                .jsonPath("$.size")
                .isEqualTo(1)
                .jsonPath("$.totalElements")
                .value(Integer.class, total::set)
                .jsonPath("$.totalPages")
                .value(Integer.class, pages -> assertThat(pages).isEqualTo(total.get()));
        assertThat(total.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void demotingOneAdminWhileAnotherRemainsPersistsToTheDatabase() {
        Account keeper = persistAdmin("Keeper Admin");
        Account victim = persistAdmin("Demote Me");

        webTestClient
                .patch()
                .uri("/admin/users/{id}", persistedId(victim.getId()))
                .headers(h -> h.setBearerAuth(tokenFor(keeper)))
                .bodyValue(Map.of("appRole", "USER"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(accountRepository.findById(persistedId(victim.getId())))
                .get()
                .extracting(Account::getAppRole)
                .isEqualTo(Account.AppRole.USER);
        assertThat(accountRepository.findById(persistedId(keeper.getId())))
                .get()
                .extracting(Account::getAppRole)
                .isEqualTo(Account.AppRole.APP_ADMIN);
    }

    @Test
    void cannotRevokeYourOwnAdminEvenWhenAnotherAdminExists() {
        Account self = persistAdmin("Self Admin");
        persistAdmin("Backup Admin"); // another admin exists, yet self-demotion is still refused

        webTestClient
                .patch()
                .uri("/admin/users/{id}", persistedId(self.getId()))
                .headers(h -> h.setBearerAuth(tokenFor(self)))
                .bodyValue(Map.of("appRole", "USER"))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("You cannot revoke your own admin access. Ask another admin to do it.");

        assertThat(accountRepository.findById(persistedId(self.getId())))
                .get()
                .extracting(Account::getAppRole)
                .isEqualTo(Account.AppRole.APP_ADMIN);
    }

    @Test
    void adminForceSignOutRevokesTargetSessions() {
        Account admin = persistAdmin("Admin");
        Account user = persistUser("Plain User");
        tokenFor(user); // mints + records an active issued_jwt for the user
        assertThat(issuedJwtRepository.findActiveByAccountId(persistedId(user.getId()), Instant.now()))
                .hasSize(1);

        // Admin force sign-out revokes the user's active session(s).
        webTestClient
                .delete()
                .uri("/admin/users/{id}/sessions", persistedId(user.getId()))
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.revoked")
                .isEqualTo(1);

        // The account now has no active sessions — RevocationAwareJwtDecoder rejects the token on its
        // next request (enforced per-request via the issued_jwt revocation row).
        assertThat(issuedJwtRepository.findActiveByAccountId(persistedId(user.getId()), Instant.now()))
                .isEmpty();
    }

    @Test
    void forceSignOutRequiresAdmin() {
        Account user = persistUser("Plain User");

        webTestClient
                .delete()
                .uri("/admin/users/{id}/sessions", persistedId(user.getId()))
                .headers(h -> h.setBearerAuth(tokenFor(user)))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(403);
    }

    @Test
    void shouldEndSessionsAndRefuseTheOldTokenWhenAnAdminBlocksAnAccount() {
        Account admin = persistAdmin("Blocking Admin");
        Account user = persistUser("Blocked User");
        String userToken = tokenFor(user);
        long userId = persistedId(user.getId());

        webTestClient
                .patch()
                .uri("/admin/users/{id}/status", userId)
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .bodyValue(Map.of("status", "BLOCKED"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("BLOCKED");

        assertThat(accountRepository.findById(userId))
                .get()
                .extracting(Account::getStatus)
                .isEqualTo(Account.Status.BLOCKED);
        assertThat(issuedJwtRepository.findActiveByAccountId(userId, Instant.now()))
                .isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT details FROM auth_event WHERE account_id = ? AND acting_account_id = ?"
                                + " AND event_type = 'ACCOUNT_STATUS_CHANGED'",
                        String.class,
                        userId,
                        persistedId(admin.getId())))
                .contains("\"to\":\"BLOCKED\"");
        webTestClient
                .get()
                .uri("/user")
                .headers(h -> h.setBearerAuth(userToken))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldLetABlockedAccountBackInWhenAnAdminUnblocksIt() {
        Account admin = persistAdmin("Unblocking Admin");
        Account user = persistUser("Returning User");
        user.block();
        accountRepository.save(user);
        long userId = persistedId(user.getId());

        webTestClient
                .patch()
                .uri("/admin/users/{id}/status", userId)
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .bodyValue(Map.of("status", "ACTIVE"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(accountRepository.findById(userId))
                .get()
                .extracting(Account::getStatus)
                .isEqualTo(Account.Status.ACTIVE);
    }

    @Test
    void shouldRefuseBlockingFromAPlainUser() {
        Account user = persistUser("Plain Blocker");
        Account target = persistUser("Target");

        webTestClient
                .patch()
                .uri("/admin/users/{id}/status", persistedId(target.getId()))
                .headers(h -> h.setBearerAuth(tokenFor(user)))
                .bodyValue(Map.of("status", "BLOCKED"))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(accountRepository.findById(persistedId(target.getId())))
                .get()
                .extracting(Account::getStatus)
                .isEqualTo(Account.Status.ACTIVE);
    }

    @Test
    void shouldRejectANullAccountStatusBeforeChangingTheAccount() {
        Account admin = persistAdmin("Validating Admin");
        Account target = persistUser("Unchanged Account");
        long targetId = persistedId(target.getId());

        webTestClient
                .patch()
                .uri("/admin/users/{id}/status", targetId)
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"status\":null}")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(accountRepository.findById(targetId).orElseThrow().getStatus())
                .isEqualTo(Account.Status.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"UNCLAIMED", "DELETING", "DELETED"})
    void shouldRejectAStatusOutsideTheAdminRequestContract(String status) {
        Account admin = persistAdmin("Validating Admin");
        Account target = persistUser("Unchanged Account");
        long targetId = persistedId(target.getId());

        webTestClient
                .patch()
                .uri("/admin/users/{id}/status", targetId)
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .bodyValue(Map.of("status", status))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(accountRepository.findById(targetId).orElseThrow().getStatus())
                .isEqualTo(Account.Status.ACTIVE);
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

    private String tokenFor(Account account) {
        return jwtIssuer
                .issue(Objects.requireNonNull(account.getId()), TokenConstraints.session(null, Instant.now()), null)
                .value();
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
