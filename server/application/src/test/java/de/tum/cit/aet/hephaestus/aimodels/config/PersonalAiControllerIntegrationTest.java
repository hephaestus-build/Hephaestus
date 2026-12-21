package de.tum.cit.aet.hephaestus.aimodels.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.PersonalAiScope;
import de.tum.cit.aet.hephaestus.aimodels.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The route answers readiness only, in admission's order, and the scope operations move it both ways. The tier slot
 * and the caps belong to the whole instance, so each test sets both before it runs.
 */
@Tag("integration")
class PersonalAiControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String PERSON = "mock-jwt-token-for-test-user";
    private static final String SCOPE = "/user/personal-ai/scope";

    @Autowired
    private WebTestClient client;

    @Autowired
    private PersonalModelAssignmentRepository assignments;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PersonalAiScope scope;

    @Autowired
    private PersonalAiScopeConfirmation confirmation;

    private long account;

    private User person;

    @BeforeEach
    void setUpTheInstance() {
        assignments.deleteAll();
        assignments.save(new PersonalModelAssignment(DataHandlingTier.CLOUD, cloudModel(), Instant.now()));
        // The test cleanup truncates the seeded singleton, so the test writes the whole row.
        jdbc.update("INSERT INTO instance_llm_settings (id, allow_workspace_connections, personal_monthly_budget_usd,"
                + " personal_account_monthly_budget_usd) VALUES (1, true, 100, 5) ON CONFLICT (id) DO UPDATE SET"
                + " personal_monthly_budget_usd = 100, personal_account_monthly_budget_usd = 5");
        person = persistUser("testuser");
        account = accountId(person);
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = NULL, ai_choice_at = NULL,"
                        + " ai_personal_scope_at = NULL WHERE id = ?",
                account);
    }

    @Test
    void shouldAskToChooseWhenThereIsNoChoice() {
        assertThat(exchange(HttpMethod.GET, "/user/personal-ai")).isEqualTo(Map.of("readiness", "CHOOSE_AI"));
    }

    @Test
    void shouldSayOffWhenThePersonChoseNoAi() {
        choose("NO_AI", true);

        assertThat(exchange(HttpMethod.GET, "/user/personal-ai")).isEqualTo(Map.of("readiness", "AI_OFF"));
    }

    @Test
    void shouldAskToConfirmAnUnconfirmedScope() {
        choose("CLOUD", false);

        assertThat(exchange(HttpMethod.GET, "/user/personal-ai")).isEqualTo(Map.of("readiness", "CONFIRM_SCOPE"));
    }

    @Test
    void shouldReadNotSetUpAndNeverConfirmScopeForAConfirmedScopeWithoutACap() {
        choose("CLOUD", true);
        jdbc.update("UPDATE instance_llm_settings SET personal_account_monthly_budget_usd = NULL");

        assertThat(exchange(HttpMethod.GET, "/user/personal-ai")).isEqualTo(Map.of("readiness", "NOT_SET_UP"));
    }

    @Test
    void shouldReadNotSetUpWithoutAnEligibleModel() {
        choose("IN_HOUSE_ONLY", true);

        assertThat(exchange(HttpMethod.GET, "/user/personal-ai"))
                .as("the only assigned model is a cloud model")
                .isEqualTo(Map.of("readiness", "NOT_SET_UP"));
    }

    @Test
    void shouldBeReadyAndStateNoBudget() {
        choose("CLOUD", true);

        // The whole body is the readiness: no spend, cap, amount or reset time.
        assertThat(exchange(HttpMethod.GET, "/user/personal-ai")).isEqualTo(Map.of("readiness", "READY"));
    }

    @Test
    void shouldRefuseAnAccountThatCannotUsePersonalAi() {
        choose("CLOUD", true);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);

        client.get()
                .uri("/user/personal-ai")
                .headers(headers -> headers.setBearerAuth(PERSON))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldConfirmTheScopeAndWithdrawItAgain() {
        choose("CLOUD", false);

        assertThat(confirm("CLOUD")).isEqualTo(Map.of("readiness", "READY"));
        Instant confirmedAt = Objects.requireNonNull(scopeAt());

        assertThat(confirm("CLOUD"))
                .as("a second confirmation is the same confirmation")
                .isEqualTo(Map.of("readiness", "READY"));
        assertThat(scopeAt()).isEqualTo(confirmedAt);

        assertThat(exchange(HttpMethod.DELETE, SCOPE)).isEqualTo(Map.of("readiness", "CONFIRM_SCOPE"));
        assertThat(scopeAt()).isNull();
        assertThat(exchange(HttpMethod.DELETE, SCOPE)).isEqualTo(Map.of("readiness", "CONFIRM_SCOPE"));

        assertThat(confirm("CLOUD")).isEqualTo(Map.of("readiness", "READY"));
        assertThat(scopeAt()).isNotNull();
    }

    @Test
    void shouldReturnReadyForBothWhenConfirmationsRace() throws Exception {
        choose("CLOUD", false);
        var holder = new CompletableFuture<Integer>();
        var release = new CountDownLatch(1);
        // Pause the first request between the account fence and the scope write.
        MethodInterceptor pauseBeforeWrite = invocation -> {
            if (invocation.getMethod().getName().equals("confirmAiPersonalScope")
                    && Objects.equals(invocation.getArguments()[0], account)
                    && !holder.isDone()) {
                holder.complete(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
            }
            return invocation.proceed();
        };
        var proxy = (Advised) scope;
        proxy.addAdvice(pauseBeforeWrite);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = executor.submit(() -> confirm("CLOUD"));
            try {
                int pid = holder.get(10, TimeUnit.SECONDS);
                var second = executor.submit(() -> confirm("CLOUD"));
                await().atMost(10, TimeUnit.SECONDS)
                        .until(() -> Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                                Boolean.class,
                                pid)));
                release.countDown();

                assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(Map.of("readiness", "READY"));
                assertThat(second.get(20, TimeUnit.SECONDS)).isEqualTo(Map.of("readiness", "READY"));
            } finally {
                release.countDown();
            }
        } finally {
            proxy.removeAdvice(pauseBeforeWrite);
        }
        assertThat(scopeAt()).isNotNull();
    }

    @Test
    void shouldReturnTheConfirmationReadinessWhenTheAccountIsBlockedAfterCommit() {
        choose("CLOUD", false);
        MethodInterceptor blockAfterCommit = invocation -> {
            var result = invocation.proceed();
            if (invocation.getMethod().getName().equals("confirm")
                    && Objects.equals(invocation.getArguments()[0], account)) {
                assertThat(scopeAt()).isNotNull();
                assertThat(jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account))
                        .isOne();
            }
            return result;
        };
        var proxy = (Advised) confirmation;
        // Run outside the transaction advice so the block commits before the controller receives the result.
        proxy.addAdvice(0, blockAfterCommit);
        try {
            assertThat(confirm("CLOUD")).isEqualTo(Map.of("readiness", "READY"));
            assertThat(scopeAt()).isNotNull();
            assertThat(jdbc.queryForObject("SELECT status FROM account WHERE id = ?", String.class, account))
                    .isEqualTo("BLOCKED");
        } finally {
            proxy.removeAdvice(blockAfterCommit);
        }
    }

    @Test
    void shouldConfirmNothingWithoutAChoiceThatAllowsAi() {
        assertChoiceChanged(confirmRefused("CLOUD", HttpStatus.CONFLICT));
        assertThat(scopeAt()).as("there is no choice to confirm").isNull();

        choose("NO_AI", false);
        assertThat(confirm("NO_AI")).isEqualTo(Map.of("readiness", "AI_OFF"));
        assertThat(scopeAt()).isNull();
    }

    /** A page of an older release shows the text that did not name the goal, and sends no version. */
    @Test
    void shouldConfirmNothingForATextThatThePersonReadBeforeItChanged() {
        choose("CLOUD", false);

        for (Object body : List.of(
                Map.of("aiChoice", "CLOUD"),
                Map.of("aiChoice", "CLOUD", "textVersion", PersonalAiScope.TEXT_VERSION - 1))) {
            assertChoiceChanged(confirmRefused(body, HttpStatus.CONFLICT));
        }

        assertThat(scopeAt()).isNull();
    }

    @Test
    void shouldReplaceTheConfirmationOfAnEarlierText() {
        choose("CLOUD", true);
        jdbc.update("UPDATE account SET ai_personal_scope_version = NULL WHERE id = ?", account);
        Instant earlier = Objects.requireNonNull(scopeAt());
        assertThat(exchange(HttpMethod.GET, "/user/personal-ai")).isEqualTo(Map.of("readiness", "CONFIRM_SCOPE"));

        assertThat(confirm("CLOUD")).isEqualTo(Map.of("readiness", "READY"));

        assertThat(scopeAt()).isAfter(earlier);
    }

    /** Another tab saved a new choice after this screen showed the old one. */
    @Test
    void shouldConfirmNothingWhenTheChoiceChangedBeforeTheConfirmationArrived() {
        choose("CLOUD", false);
        chooseInAnotherTab("IN_HOUSE_ONLY");

        assertChoiceChanged(confirmRefused("CLOUD", HttpStatus.CONFLICT));
        assertThat(scopeAt()).isNull();
        assertThat(exchange(HttpMethod.GET, "/user/personal-ai")).isEqualTo(Map.of("readiness", "CONFIRM_SCOPE"));

        // A change back to the choice that the person saw is the same consent.
        chooseInAnotherTab("CLOUD");
        assertThat(confirm("CLOUD")).isEqualTo(Map.of("readiness", "READY"));
        assertThat(scopeAt()).isNotNull();
    }

    @Test
    void shouldRefuseTheConfirmationOfAnInactiveAccount() {
        choose("CLOUD", false);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);

        confirmRefused("CLOUD", HttpStatus.FORBIDDEN);

        assertThat(scopeAt()).isNull();
    }

    /** The confirmation writes nothing; the withdrawal still narrows the consent. */
    @Test
    void shouldRefuseBothWritesOfAProcessingRestrictedPersonButKeepTheWithdrawal() {
        choose("CLOUD", false);
        databaseTestUtils.erase(
                Objects.requireNonNull(person.getProvider().getId()), String.valueOf(person.getNativeId()), "");

        confirmRefused("CLOUD", HttpStatus.FORBIDDEN);
        assertThat(scopeAt()).isNull();

        jdbc.update(
                "UPDATE account SET ai_personal_scope_at = now(), ai_personal_scope_version = "
                        + PersonalAiScope.TEXT_VERSION + " WHERE id = ?",
                account);
        client.delete()
                .uri(SCOPE)
                .headers(headers -> headers.setBearerAuth(PERSON))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(scopeAt()).isNull();
    }

    @Test
    void shouldConfirmAScopeThatReadsNotSetUpWithoutACap() {
        choose("CLOUD", false);
        jdbc.update("UPDATE instance_llm_settings SET personal_monthly_budget_usd = NULL");

        assertThat(confirm("CLOUD")).isEqualTo(Map.of("readiness", "NOT_SET_UP"));
        assertThat(exchange(HttpMethod.DELETE, SCOPE)).isEqualTo(Map.of("readiness", "CONFIRM_SCOPE"));
    }

    @Test
    void shouldClearTheScopeWhenTheChoiceChanges() {
        choose("CLOUD", false);
        confirm("CLOUD");

        chooseInAnotherTab("IN_HOUSE_ONLY");

        assertThat(exchange(HttpMethod.GET, "/user/personal-ai")).isEqualTo(Map.of("readiness", "CONFIRM_SCOPE"));
    }

    private Map<String, Object> confirm(String shown) {
        return Objects.requireNonNull(client.put()
                .uri(SCOPE)
                .headers(headers -> headers.setBearerAuth(PERSON))
                .bodyValue(Map.of("aiChoice", shown, "textVersion", PersonalAiScope.TEXT_VERSION))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody());
    }

    private Map<String, Object> confirmRefused(String shown, HttpStatus status) {
        return confirmRefused(Map.of("aiChoice", shown, "textVersion", PersonalAiScope.TEXT_VERSION), status);
    }

    private Map<String, Object> confirmRefused(Object body, HttpStatus status) {
        return Objects.requireNonNull(client.put()
                .uri(SCOPE)
                .headers(headers -> headers.setBearerAuth(PERSON))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody());
    }

    @SuppressWarnings("unchecked") // The problem's label is a JSON object.
    private static void assertChoiceChanged(Map<String, Object> problem) {
        assertThat(problem).containsEntry("what", "ai-choice");
        assertThat((Map<String, Object>) problem.get("label")).containsEntry("code", "problem.changed-since-shown");
    }

    private void chooseInAnotherTab(String choice) {
        client.put()
                .uri("/user/ai-choice")
                .headers(headers -> headers.setBearerAuth(PERSON))
                .bodyValue(Map.of("choice", choice))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private Map<String, Object> exchange(HttpMethod method, String path) {
        return Objects.requireNonNull(client.method(method)
                .uri(path)
                .headers(headers -> headers.setBearerAuth(PERSON))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody());
    }

    private void choose(String choice, boolean confirmed) {
        jdbc.update(
                "UPDATE account SET ai_choice = ?, ai_choice_at = now(), ai_personal_scope_at = "
                        + (confirmed ? "now()" : "NULL") + ", ai_personal_scope_version = ? WHERE id = ?",
                choice,
                confirmed ? PersonalAiScope.TEXT_VERSION : null,
                account);
    }

    private @Nullable Instant scopeAt() {
        @Nullable
        Timestamp at =
                jdbc.queryForObject("SELECT ai_personal_scope_at FROM account WHERE id = ?", Timestamp.class, account);
        return at == null ? null : at.toInstant();
    }

    private LlmModel cloudModel() {
        var connection = connections.save(LlmCatalogTestFixtures.connection("personal-ai-" + System.nanoTime()));
        LlmModel model = LlmCatalogTestFixtures.model(connection, "personal-ai-" + System.nanoTime(), "personal-test");
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        model.setContextWindow(100_000);
        model.setMaxOutputTokens(4_000);
        model = models.save(model);
        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.PRICED);
        price.setPer1mInputUsd(BigDecimal.ONE);
        price.setPer1mOutputUsd(BigDecimal.ONE);
        price.setPer1mCacheReadUsd(BigDecimal.ONE);
        price.setPer1mCacheWriteUsd(BigDecimal.ONE);
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        return model;
    }
}
