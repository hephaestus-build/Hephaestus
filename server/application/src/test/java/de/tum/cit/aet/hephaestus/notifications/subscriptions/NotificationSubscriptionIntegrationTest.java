package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.notifications.subscriptions.NotificationPreferencesExportAdapter.Preferences;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.ObjectMapper;

class NotificationSubscriptionIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private NotificationSubscriptionService subscriptions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private NotificationAccountErasureAdapter erasure;

    @Autowired
    private NotificationPreferencesExportAdapter export;

    @Autowired
    private WebTestClient web;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private void assertOneOptOut(long account) {
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM privacy_journal WHERE kind = 'CONNECTION_ALERTS_CHANGED' AND refs->>'accountId' = ?",
                        Long.class,
                        Long.toString(account)))
                .isEqualTo(1L);
    }

    @Test
    void shouldReadAndUpdateOnlyTheAuthenticatedAccountsChoicesWithoutExposingTokens() {
        long first = account();
        long second = account();
        update(second, false);
        assertOneOptOut(second);
        String path = "/user/notification-preferences?accountId=" + second;
        var initial = web.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + first))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceAlerts")
                .isEqualTo(true)
                .jsonPath("$.deliveryConfigured")
                .isEqualTo(false)
                .returnResult();
        String etag = Objects.requireNonNull(initial.getResponseHeaders().getETag());

        var updated = web.put()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + first))
                .header(HttpHeaders.IF_MATCH, etag)
                .bodyValue(new UpdateNotificationPreferencesDTO(true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult();

        String token = subscriptions
                .unsubscribeToken(first, NotificationSubscriptionKind.WORKSPACE_ALERTS, Instant.now())
                .orElseThrow();
        assertThat(Objects.requireNonNull(updated.getResponseBody())).doesNotContain(token, "unsubscribe");
        assertThat(mapper.writeValueAsString(export.preferences(first))).doesNotContain(token, "unsubscribe");
        assertThat(updated.getResponseHeaders().getETag()).isNotBlank().isNotEqualTo(etag);
        assertThat(subscriptions.get(first).workspaceAlerts()).isTrue();
        assertThat(subscriptions.get(second).workspaceAlerts()).isFalse();
        web.get()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + second))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceAlerts")
                .isEqualTo(false)
                .jsonPath("$.unsubscribeToken")
                .doesNotExist();
    }

    @Test
    void shouldRequireAuthenticationForReadingAndChangingPreferences() {
        web.get()
                .uri("/user/notification-preferences")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        String csrf = TestAuthUtils.fetchCsrfToken(web);
        web.put()
                .uri("/user/notification-preferences")
                .headers(TestAuthUtils.withCsrf(csrf))
                .header(HttpHeaders.IF_MATCH, "*")
                .bodyValue(new UpdateNotificationPreferencesDTO(true))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldRejectMissingAndStaleHttpPreconditionsWithoutOverwritingChoices() {
        long account = account();
        var enable = new UpdateNotificationPreferencesDTO(true);
        String etag = Objects.requireNonNull(web.get()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseHeaders()
                .getETag());
        web.put()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .bodyValue(enable)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.PRECONDITION_REQUIRED)
                .expectBody(Void.class);
        assertThat(subscriptions.get(account).etag()).isEqualTo(EntityTagPrecondition.format("-1"));
        web.put()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .header(HttpHeaders.IF_MATCH, etag)
                .bodyValue(enable)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        web.put()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .header(HttpHeaders.IF_MATCH, etag)
                .bodyValue(new UpdateNotificationPreferencesDTO(false))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.PRECONDITION_FAILED)
                .expectBody(Void.class);

        assertThat(subscriptions.get(account).workspaceAlerts()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRejectMissingOrNullChoicesWithoutOverwritingSubscriptions(boolean explicitNull) {
        long account = account();
        update(account, true);
        var before = subscriptions.get(account);
        var body = mapper.createObjectNode();
        if (explicitNull) body.putNull("workspaceAlerts");

        web.put()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .header(HttpHeaders.IF_MATCH, before.etag())
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(subscriptions.get(account)).isEqualTo(before);
    }

    @Test
    void shouldRefuseEmailOptInUntilTheCurrentAccountsContactIsVerified() {
        long account = account();
        update(account, false);
        var unverified = accounts.findById(account).orElseThrow();
        unverified.setPrimaryEmailVerifiedAt(null);
        accounts.saveAndFlush(unverified);
        var initial = web.get()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.emailAvailable")
                .isEqualTo(false)
                .returnResult();

        web.put()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .header(
                        HttpHeaders.IF_MATCH,
                        Objects.requireNonNull(initial.getResponseHeaders().getETag()))
                .bodyValue(new UpdateNotificationPreferencesDTO(true))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);

        assertThat(subscriptions.get(account).workspaceAlerts()).isFalse();
    }

    @Test
    void shouldAllowDisablingOneSubscriptionAfterContactLossButRejectReEnablingIt() {
        long account = account();
        update(account, true);
        var unverified = accounts.findById(account).orElseThrow();
        unverified.setPrimaryEmailVerifiedAt(null);
        accounts.saveAndFlush(unverified);

        var saved = web.put()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .header(HttpHeaders.IF_MATCH, subscriptions.get(account).etag())
                .bodyValue(new UpdateNotificationPreferencesDTO(false))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.emailAvailable")
                .isEqualTo(false)
                .jsonPath("$.workspaceAlerts")
                .isEqualTo(false)
                .returnResult();

        web.put()
                .uri("/user/notification-preferences")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .header(
                        HttpHeaders.IF_MATCH,
                        Objects.requireNonNull(saved.getResponseHeaders().getETag()))
                .bodyValue(new UpdateNotificationPreferencesDTO(true))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);
        assertThat(subscriptions.get(account).workspaceAlerts()).isFalse();
    }

    @Test
    void shouldRequireExplicitAnonymousPost() {
        long account = account();
        update(account, true);
        String token = subscriptions
                .unsubscribeToken(account, NotificationSubscriptionKind.WORKSPACE_ALERTS, Instant.now())
                .orElseThrow();
        String path = "/notifications/unsubscribe/" + token;
        assertOpensTheConfirmation(token);
        assertThat(subscriptions.get(account).workspaceAlerts()).isTrue();
        web.post()
                .uri(path)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .bodyValue("List-Unsubscribe=invalid")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(subscriptions.get(account).workspaceAlerts()).isTrue();
        boolean active = true;
        for (String candidate : List.of(token, token, UUID.randomUUID().toString(), "invalid")) {
            web.post()
                    .uri("/notifications/unsubscribe/" + candidate)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .bodyValue("List-Unsubscribe=One-Click")
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectHeader()
                    .valueEquals("Cache-Control", "no-store")
                    .expectBody(EmailUnsubscribeResultDTO.class)
                    .isEqualTo(new EmailUnsubscribeResultDTO(active));
            active = false;
            // A used, an unknown and a malformed token open the same page, so the link tells nobody which is valid.
            assertOpensTheConfirmation(candidate);
        }
        assertOneOptOut(account);
        assertThat(subscriptions.get(account).workspaceAlerts()).isFalse();
    }

    private void assertOpensTheConfirmation(String token) {
        web.get()
                .uri("/notifications/unsubscribe/" + token)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.SEE_OTHER)
                .expectHeader()
                .value("Location", url -> assertThat(url).endsWith("/unsubscribe?token=" + token))
                .expectHeader()
                .valueEquals("Cache-Control", "no-store")
                .expectBody(Void.class);
    }

    @Test
    void shouldStartWithWorkspaceAlertsWithoutCreatingRows() {
        long account = account();
        Account unverified = accounts.findById(account).orElseThrow();
        unverified.setPrimaryEmailVerifiedAt(null);
        accounts.saveAndFlush(unverified);
        var preferences = subscriptions.get(account);
        assertThat(preferences.workspaceAlerts()).isTrue();
        assertThat(preferences.emailAvailable()).isFalse();
        assertThat(subscriptions.get(account).etag()).isEqualTo(EntityTagPrecondition.format("-1"));
    }

    @Test
    void laterOptInSurvivesOlderAndRepeatedRecoveryFacts() {
        long account = account();
        Instant optedOut = Instant.parse("2026-11-02T09:00:00.123456789Z");
        Instant optedIn = optedOut.plusSeconds(5);
        subscriptions.restoreConnectionAlerts(account, false, optedOut);
        assertThat(subscriptions.get(account).workspaceAlerts()).isFalse();
        subscriptions.restoreConnectionAlerts(account, true, optedIn);
        var restored = subscriptions.get(account);
        assertThat(restored.workspaceAlerts()).isTrue();
        subscriptions.restoreConnectionAlerts(account, false, optedOut);
        subscriptions.restoreConnectionAlerts(account, true, optedIn);
        assertThat(subscriptions.get(account)).isEqualTo(restored);
        assertThat(subscriptions.unsubscribeToken(account, NotificationSubscriptionKind.WORKSPACE_ALERTS, optedOut))
                .isEmpty();
    }

    @Test
    void shouldKeepAStoredChoiceWhenAWorkspaceAlertIsPrepared() {
        long account = account();
        update(account, false);

        assertThat(subscriptions.prepareWorkspaceAlerts(account)).isFalse();

        assertThat(subscriptions.get(account).workspaceAlerts()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = Account.Status.class,
            names = {"DELETING", "DELETED"})
    void shouldStoreNoChoiceForAnAccountInErasure(Account.Status status) {
        var erased = accounts.save(AccountFixtures.withStatus("Erased administrator", status));
        long account = Objects.requireNonNull(erased.getId());

        assertThat(subscriptions.prepareWorkspaceAlerts(account)).isFalse();
        subscriptions.restoreConnectionAlerts(account, false, Instant.now());

        assertThat(subscriptions.get(account).etag()).isEqualTo(EntityTagPrecondition.format("-1"));
    }

    @ParameterizedTest
    @EnumSource(NotificationSubscriptionKind.class)
    void shouldKeepOldRequestsCancelledAfterReSubscribingToAnyOptionalKind(NotificationSubscriptionKind kind) {
        long account = account();
        var choices = new UpdateNotificationPreferencesDTO(true);
        subscriptions.update(
                account,
                choices,
                EntityTagPrecondition.parse(subscriptions.get(account).etag()));
        var originalRequest = Instant.now();
        String token =
                subscriptions.unsubscribeToken(account, kind, originalRequest).orElseThrow();
        subscriptions.unsubscribe(token);
        subscriptions.update(
                account,
                choices,
                EntityTagPrecondition.parse(subscriptions.get(account).etag()));
        assertThat(subscriptions.unsubscribeToken(account, kind, originalRequest))
                .isEmpty();
        assertThat(subscriptions.unsubscribeToken(account, kind, Instant.now()).orElseThrow())
                .isNotEqualTo(token);
        subscriptions.unsubscribe(token);
        assertThat(subscriptions.get(account).workspaceAlerts()).isTrue();
        assertThat(fixtureRows.queryForList("""
                SELECT (refs->>'enabled')::boolean FROM privacy_journal
                WHERE kind = 'CONNECTION_ALERTS_CHANGED' AND refs->>'accountId' = ? ORDER BY id
                """, Boolean.class, Long.toString(account)))
                .containsExactly(false, true);
    }

    @Test
    void shouldUnsubscribeOnceAndIgnoreAWrongOrUsedToken() {
        long account = account();
        update(account, true);
        String token = subscriptions
                .unsubscribeToken(account, NotificationSubscriptionKind.WORKSPACE_ALERTS, Instant.now())
                .orElseThrow();
        subscriptions.unsubscribe("invalid");
        subscriptions.unsubscribe(UUID.randomUUID().toString());
        assertThat(subscriptions.get(account).workspaceAlerts()).isTrue();
        subscriptions.unsubscribe(token);
        var disabled = subscriptions.get(account);
        subscriptions.unsubscribe(token);
        assertThat(subscriptions.get(account)).isEqualTo(disabled);
        assertThat(subscriptions.get(account).workspaceAlerts()).isFalse();
    }

    @Test
    void shouldExportOnlyChoicesAndEraseOnlyTheTargetAccountsSubscriptions() {
        long first = account();
        long second = account();
        update(first, true);
        update(second, false);
        assertThat(export.preferences(first)).isEqualTo(new Preferences(true));
        String token = subscriptions
                .unsubscribeToken(first, NotificationSubscriptionKind.WORKSPACE_ALERTS, Instant.now())
                .orElseThrow();
        erasure.eraseAccount(first);
        subscriptions.unsubscribe(token);
        assertThat(subscriptions.get(first).etag()).isEqualTo(EntityTagPrecondition.format("-1"));
        assertThat(export.preferences(second)).isEqualTo(new Preferences(false));
    }

    private void update(long account, boolean alerts) {
        subscriptions.update(
                account,
                new UpdateNotificationPreferencesDTO(alerts),
                EntityTagPrecondition.parse(subscriptions.get(account).etag()));
    }

    private long account() {
        var row = new Account("Subscription " + UUID.randomUUID());
        row.setPrimaryEmail(UUID.randomUUID() + "@example.org");
        row.setPrimaryEmailVerifiedAt(Instant.now());
        return Objects.requireNonNull(accounts.save(row).getId());
    }
}
