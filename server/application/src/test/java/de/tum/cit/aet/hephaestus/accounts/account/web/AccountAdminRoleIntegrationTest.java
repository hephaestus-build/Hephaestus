package de.tum.cit.aet.hephaestus.accounts.account.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import de.tum.cit.aet.hephaestus.accounts.account.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Admin requests through the real security chain and the transactions that protect the last active admin. */
class AccountAdminRoleIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AccountService accountService;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Autowired
    private IssuedJwtRepository issuedJwtRepository;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Test
    void shouldHideTheDirectoryFromAnInstanceAdminWithoutAnOrganizationRole() {
        Account reader = persistAdmin("Instance only");
        reader.setOrganizationAdmin(false);
        accountRepository.saveAndFlush(reader);
        webTestClient
                .get()
                .uri("/admin/users")
                .headers(h -> h.setBearerAuth(tokenFor(reader)))
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    @Test
    void shouldAppointAndRemoveAnOrganizationAdminOverHttp() {
        var admin = persistAdmin("Instance admin");
        var user = persistUser("Organization admin");
        var id = persistedId(user.getId());
        var adminId = persistedId(admin.getId());
        var token = tokenFor(admin);
        changeOrganizationRole(token, adminId, false).expectStatus().isEqualTo(409);
        changeOrganizationRole(token, id, true).expectStatus().isNoContent();
        var appointed = accountRepository.findById(id).orElseThrow();
        assertThat(appointed.isOrganizationAdmin()).isTrue();
        assertThat(appointed.getAppRole()).isEqualTo(Account.AppRole.USER);

        var userToken = tokenFor(appointed);
        webTestClient
                .get()
                .uri("/admin/users")
                .headers(h -> h.setBearerAuth(userToken))
                .exchange()
                .expectStatus()
                .isOk();
        changeOrganizationRole(userToken, adminId, false).expectStatus().isForbidden();
        changeOrganizationRole(token, id, false).expectStatus().isNoContent();
        assertThat(accountRepository.findById(id).orElseThrow().isOrganizationAdmin())
                .isFalse();
        webTestClient
                .get()
                .uri("/admin/users")
                .headers(h -> h.setBearerAuth(userToken))
                .exchange()
                .expectStatus()
                .isUnauthorized();
        changeOrganizationRole(token, id, true).expectStatus().isNoContent();
        assertThat(accountRepository.findById(id).orElseThrow().isOrganizationAdmin())
                .isTrue();
        assertThat(issuedJwtRepository.findActiveByAccountId(id, Instant.now())).isEmpty();
    }

    private WebTestClient.ResponseSpec changeOrganizationRole(String token, long id, boolean granted) {
        return webTestClient
                .patch()
                .uri("/admin/users/{id}/organization-admin", id)
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("granted", granted))
                .exchange();
    }

    @Test
    void shouldKeepAnOrganizationAdminWhenTwoAreRemovedTogether() {
        long a = persistedId(persistAdmin("Admin A").getId());
        long b = persistedId(persistAdmin("Admin B").getId());
        var result = meetings.meet(
                Tx.stopping(
                        () -> {
                            accountService.setOrganizationAdmin(b, false, a);
                            return true;
                        },
                        "ORDER BY id FOR NO KEY UPDATE"),
                Tx.running(() -> assertThrows(
                        ResponseStatusException.class, () -> accountService.setOrganizationAdmin(a, false, b))));
        assertThat(result.secondWaited()).isTrue();
        assertThat(result.second().getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(accountRepository.findById(a).orElseThrow().isOrganizationAdmin())
                .isTrue();
        assertThat(accountRepository.findById(b).orElseThrow().isOrganizationAdmin())
                .isFalse();
    }

    @Test
    void listsAccountsAsANumberedPageInAStableOrder() {
        Account reader = persistAdmin("Reading Admin");
        persistAdmin("Second Admin");
        long total = accountRepository.count();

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
                .isEqualTo(total)
                .jsonPath("$.totalPages")
                .isEqualTo(total);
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
        assertThat(activeAdminCount()).isEqualTo(1L);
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
    void shouldKeepTheLastActiveAdminWhenTwoAdminsDemoteEachOther() {
        long a = persistedId(persistAdmin("Admin A").getId());
        long b = persistedId(persistAdmin("Admin B").getId());

        var result = meetings.meet(
                Tx.stopping(() -> change(Change.DEMOTE, b, a), "ORDER BY id FOR NO KEY UPDATE"),
                Tx.running(() -> assertThrows(ResponseStatusException.class, () -> change(Change.DEMOTE, a, b))));

        assertThat(result.secondWaited()).isTrue();
        assertThat(result.second().getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(activeAdminCount()).isOne();
        var remaining = accountRepository.findById(a).orElseThrow();
        assertThat(remaining.getAppRole()).isEqualTo(Account.AppRole.APP_ADMIN);
        assertThat(remaining.getStatus()).isEqualTo(Account.Status.ACTIVE);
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

    @Test
    void shouldLetTheOnlyActiveAdminDemoteABlockedAdmin() {
        Account active = persistAdmin("Remaining Admin");
        Account blocked = persistAdmin("Blocked Admin");
        blocked.block();
        accountRepository.saveAndFlush(blocked);
        long blockedId = persistedId(blocked.getId());

        webTestClient
                .patch()
                .uri("/admin/users/{id}", blockedId)
                .headers(h -> h.setBearerAuth(tokenFor(active)))
                .bodyValue(Map.of("appRole", "USER"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(accountRepository.findById(blockedId).orElseThrow().getAppRole())
                .isEqualTo(Account.AppRole.USER);
        assertThat(accountRepository
                        .findById(persistedId(active.getId()))
                        .orElseThrow()
                        .getAppRole())
                .isEqualTo(Account.AppRole.APP_ADMIN);
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void shouldFinishBothTransactionsWhenAResearchReleaseHoldsTheLowerAccount(Change action) {
        Account target = action == Change.BLOCK ? persistUser("Participant") : persistAdmin("Blocked Admin");
        if (action == Change.DEMOTE) {
            target.block();
            accountRepository.saveAndFlush(target);
        }
        long lower = persistedId(target.getId());
        long higher = persistedId(persistAdmin("Admin").getId());
        assertThat(lower).isLessThan(higher);

        // Stop between the two rows of a release. If the writer holds the higher row while it waits for
        // the lower one, the release cannot finish its cohort read.
        var result = meetings.meet(
                Tx.stopping(
                        () -> Objects.requireNonNull(transactions.execute(status -> {
                            accountRepository.lockStatusesForShare(List.of(lower));
                            return accountRepository.lockStatusesForShare(List.of(higher, lower));
                        })),
                        "ORDER BY id FOR SHARE"),
                Tx.running(() -> change(action, lower, higher)));

        assertThat(result.secondWaited()).isTrue();
        assertThat(result.first())
                .extracting(AccountRepository.AccountStatusRow::getId)
                .containsExactly(lower, higher);
        var changed = accountRepository.findById(lower).orElseThrow();
        assertThat(changed.getStatus()).isEqualTo(Account.Status.BLOCKED);
        assertThat(changed.getAppRole()).isEqualTo(Account.AppRole.USER);
    }

    private enum Change {
        BLOCK,
        DEMOTE
    }

    private Account change(Change change, long target, long actor) {
        return switch (change) {
            case BLOCK -> accountService.adminSetStatus(target, Account.Status.BLOCKED, actor);
            case DEMOTE -> accountService.adminSetRole(target, "USER", actor);
        };
    }

    private Account persistAdmin(String displayName) {
        Account account = new Account(displayName);
        account.setAppRole(Account.AppRole.APP_ADMIN);
        account.setOrganizationAdmin(true);
        return accountRepository.save(account);
    }

    private Account persistUser(String displayName) {
        Account account = new Account(displayName);
        account.setAppRole(Account.AppRole.USER);
        return accountRepository.save(account);
    }

    private long activeAdminCount() {
        return accountRepository.findAll().stream()
                .filter(a -> a.getAppRole() == Account.AppRole.APP_ADMIN && a.getStatus() == Account.Status.ACTIVE)
                .count();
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
