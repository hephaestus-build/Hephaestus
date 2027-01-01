package de.tum.cit.aet.hephaestus.ai.models.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.ai.models.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmDataOperator;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelInUseException;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPrice;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelService;
import de.tum.cit.aet.hephaestus.ai.models.ModelVisibility;
import de.tum.cit.aet.hephaestus.ai.models.PricingMode;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.ai.models.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** An admin's settings decide whether a person who allowed personal conversations can start one. */
@Tag("integration")
class PersonalAiSettingsControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String INSTANCE = "mock-jwt-token-for-admin-user";
    private static final String PERSON = "mock-jwt-token-for-test-user";
    private static final String SETTINGS = "/admin/llm/personal";
    private static final BigDecimal SHARED = new BigDecimal("100.00");
    private static final BigDecimal EACH = new BigDecimal("5.00");

    @Autowired
    private WebTestClient client;

    @Autowired
    private PersonalModelAdmission admission;

    @Autowired
    private PersonalModelAssignmentRepository assignments;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PersonalAiSettingsService settings;

    @Autowired
    private LlmModelService modelService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private long admin;
    private long account;

    @BeforeEach
    void setUpAnAdminAndAPersonWhoAllowedIt() {
        assignments.deleteAll();
        // Cleanup removes the singleton that the migration supplies for the settings lock.
        jdbc.update(
                "INSERT INTO instance_llm_settings (id, allow_workspace_connections) VALUES (1,true) ON CONFLICT (id) DO NOTHING");
        jdbc.update("UPDATE llm_budget SET monthly_usd = NULL," + " account_limit_usd = NULL WHERE purse = 'PERSONAL'");
        admin = accountId(persistUser("admin"));
        account = accountId(persistUser("testuser"));
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " ai_personal_scope_at = now() WHERE id = ?",
                account);
    }

    private String organizationAdmin() {
        return "mock-jwt-organization-admin-" + admin;
    }

    @Test
    void shouldHideWorkspaceOnlyModelsAndRejectTheirIds() {
        LlmModel restricted = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        restricted.setVisibility(ModelVisibility.GRANTED);
        models.save(restricted);
        assertThat(read().models())
                .extracting(PersonalAiSettingsDTO.ModelDTO::id)
                .doesNotContain(restricted.getId());
        var problem = refused(new UpdatePersonalAiSettingsRequestDTO(null, restricted.getId(), SHARED, EACH));
        assertThat(problem.getDetail())
                .isEqualTo(PersonalModelUnusableException.gone().getMessage());
        assertThat(read().cloudModelId()).isNull();
    }

    @Test
    void shouldTurnPersonalConversationsOnAndOffAgain() {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.NOT_SET_UP);

        PersonalAiSettingsDTO on = saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, EACH));

        assertThat(on.cloudModelId()).isEqualTo(cloud.getId());
        assertThat(on.inHouseModelId()).isNull();
        assertThat(on.monthlyBudgetUsd()).isEqualByComparingTo(SHARED);
        assertThat(on.personMonthlyBudgetUsd()).isEqualByComparingTo(EACH);
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.READY);

        PersonalAiSettingsDTO off = saved(new UpdatePersonalAiSettingsRequestDTO(null, null, SHARED, EACH));

        assertThat(off.cloudModelId()).isNull();
        assertThat(assignments.findAll()).isEmpty();
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.NOT_SET_UP);
    }

    @Test
    void shouldLeaveItOffUntilBothBudgetsAreSet() {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);

        saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, null));
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.NOT_SET_UP);

        saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), null, EACH));
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.NOT_SET_UP);
    }

    @Test
    void shouldRefuseAModelOfAnotherTierAndChangeNothing() {
        LlmModel inHouse = model(LlmDataOperator.OWN_ORGANISATION, PricingMode.NO_CHARGE);

        ProblemDetail problem = refused(new UpdatePersonalAiSettingsRequestDTO(null, inHouse.getId(), SHARED, EACH));

        assertThat(problem.getType()).isEqualTo(ProblemType.PERSONAL_MODEL_UNUSABLE.uri());
        assertThat(problem.getProperties()).containsEntry("declaredTier", "IN_HOUSE");
        PersonalAiSettingsDTO now = read();
        assertThat(now.cloudModelId()).isNull();
        assertThat(now.monthlyBudgetUsd())
                .as("the budgets of the refused change")
                .isNull();
    }

    @Test
    void shouldAnswerAPersonWhoAllowsOnlyInHouseModelsWithTheInHouseModel() {
        jdbc.update("UPDATE account SET ai_choice = 'IN_HOUSE_ONLY' WHERE id = ?", account);
        LlmModel inHouse = model(LlmDataOperator.OWN_ORGANISATION, PricingMode.NO_CHARGE);

        saved(new UpdatePersonalAiSettingsRequestDTO(inHouse.getId(), null, SHARED, EACH));

        PersonalAiSettingsDTO now = read();
        assertThat(now.inHouseModelId()).isEqualTo(inHouse.getId());
        assertThat(now.cloudModelId()).isNull();
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.READY);
    }

    @Test
    void shouldRefuseACloudModelAsTheInHouseModelAndChangeNothing() {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);

        ProblemDetail problem = refused(new UpdatePersonalAiSettingsRequestDTO(cloud.getId(), null, SHARED, EACH));

        assertThat(problem.getProperties()).containsEntry("declaredTier", "CLOUD");
        assertThat(read().inHouseModelId()).isNull();
    }

    @Test
    void shouldSetBothModelsAtOnceAndReplaceOneWithoutTheOther() {
        LlmModel inHouse = model(LlmDataOperator.OWN_ORGANISATION, PricingMode.NO_CHARGE);
        LlmModel first = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        LlmModel second = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);

        saved(new UpdatePersonalAiSettingsRequestDTO(inHouse.getId(), first.getId(), SHARED, EACH));
        assertThat(read())
                .extracting(PersonalAiSettingsDTO::inHouseModelId, PersonalAiSettingsDTO::cloudModelId)
                .containsExactly(inHouse.getId(), first.getId());

        saved(new UpdatePersonalAiSettingsRequestDTO(inHouse.getId(), second.getId(), SHARED, EACH));
        assertThat(read())
                .extracting(PersonalAiSettingsDTO::inHouseModelId, PersonalAiSettingsDTO::cloudModelId)
                .containsExactly(inHouse.getId(), second.getId());
    }

    @Test
    void shouldNotLetAStaleFormUndoAnotherAdminsPause() {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        String loaded = saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, EACH))
                .etag();
        saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), BigDecimal.ZERO, EACH));

        put(
                        organizationAdmin(),
                        loaded,
                        new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, BigDecimal.TEN))
                .expectStatus()
                .isEqualTo(HttpStatus.PRECONDITION_FAILED)
                .expectBody(Void.class);

        assertThat(read().monthlyBudgetUsd()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(read().personMonthlyBudgetUsd()).isEqualByComparingTo(EACH);
    }

    @Test
    void shouldRefuseAStaleFormAfterAModelChangeAndKeepItOutOfTheAuditLog() {
        LlmModel first = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        LlmModel second = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        String loaded = saved(new UpdatePersonalAiSettingsRequestDTO(null, first.getId(), SHARED, EACH))
                .etag();
        saved(new UpdatePersonalAiSettingsRequestDTO(null, second.getId(), SHARED, EACH));

        put(organizationAdmin(), loaded, new UpdatePersonalAiSettingsRequestDTO(null, first.getId(), SHARED, EACH))
                .expectStatus()
                .isEqualTo(HttpStatus.PRECONDITION_FAILED)
                .expectBody(Void.class);

        assertThat(read().cloudModelId()).isEqualTo(second.getId());
        assertThat(jdbc.queryForList(
                        "SELECT (details::jsonb ->> 'personalCloudModelId')::bigint FROM auth_event"
                                + " WHERE event_type = 'LLM_SETTINGS_CHANGED'"
                                + " AND (details::jsonb ->> 'personalCloudModelId')::bigint IN (?, ?)",
                        Long.class,
                        first.getId(),
                        second.getId()))
                .containsExactlyInAnyOrder(first.getId(), second.getId());
    }

    @Test
    void shouldNameOneRevisionInTheHeaderTheBodyAndTheNextRead() {
        PersonalAiSettingsDTO written = saved(new UpdatePersonalAiSettingsRequestDTO(null, null, SHARED, EACH));

        client.get()
                .uri(SETTINGS)
                .headers(headers -> headers.setBearerAuth(organizationAdmin()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals(HttpHeaders.ETAG, written.etag())
                .expectBody(PersonalAiSettingsDTO.class)
                .value(now -> assertThat(now.etag()).isEqualTo(written.etag()));
    }

    @Test
    void shouldRefuseAChangeThatNamesNoRevisionOrLeavesAFieldOut() {
        put(organizationAdmin(), null, new UpdatePersonalAiSettingsRequestDTO(null, null, SHARED, EACH))
                .expectStatus()
                .isEqualTo(HttpStatus.PRECONDITION_REQUIRED)
                .expectBody(Void.class);
        for (String left : List.of("inHouseModelId", "cloudModelId", "monthlyBudgetUsd", "personMonthlyBudgetUsd")) {
            Map<String, @Nullable Object> body = new HashMap<>();
            body.put("inHouseModelId", null);
            body.put("cloudModelId", null);
            body.put("monthlyBudgetUsd", SHARED);
            body.put("personMonthlyBudgetUsd", EACH);
            body.remove(left);
            put(organizationAdmin(), read().etag(), body)
                    .expectStatus()
                    .value(status -> assertThat(status).as("without %s", left).isEqualTo(400))
                    .expectBody(Void.class);
        }

        assertThat(read().monthlyBudgetUsd()).isNull();
    }

    @Test
    void shouldRefuseABudgetThatIsNegativeOrHasPartsOfACent() {
        for (BigDecimal budget : List.of(new BigDecimal("-1"), new BigDecimal("10.005"))) {
            for (var request : List.of(
                    new UpdatePersonalAiSettingsRequestDTO(null, null, budget, EACH),
                    new UpdatePersonalAiSettingsRequestDTO(null, null, SHARED, budget))) {
                put(organizationAdmin(), read().etag(), request)
                        .expectStatus()
                        .value(status -> assertThat(status).as("%s", request).isEqualTo(400))
                        .expectBody(Void.class);
            }
        }

        assertThat(read().monthlyBudgetUsd()).isNull();
    }

    @Test
    void shouldGiveEachOfTheFourValuesItsOwnRevision() {
        LlmModel inHouse = model(LlmDataOperator.OWN_ORGANISATION, PricingMode.NO_CHARGE);
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);

        assertThat(List.of(
                        read().etag(),
                        saved(new UpdatePersonalAiSettingsRequestDTO(inHouse.getId(), null, null, null))
                                .etag(),
                        saved(new UpdatePersonalAiSettingsRequestDTO(inHouse.getId(), cloud.getId(), null, null))
                                .etag(),
                        saved(new UpdatePersonalAiSettingsRequestDTO(inHouse.getId(), cloud.getId(), SHARED, null))
                                .etag(),
                        saved(new UpdatePersonalAiSettingsRequestDTO(inHouse.getId(), cloud.getId(), SHARED, EACH))
                                .etag()))
                .doesNotHaveDuplicates();
    }

    @Test
    void shouldRefuseAModelWithoutACompletePrice() {
        LlmModel unpriced = model(LlmDataOperator.PROVIDER, PricingMode.UNPRICED);

        ProblemDetail problem = refused(new UpdatePersonalAiSettingsRequestDTO(null, unpriced.getId(), SHARED, EACH));

        assertThat(problem.getProperties()).containsEntry("reason", "PRICE_INCOMPLETE");
        assertThat(assignments.findAll()).isEmpty();
    }

    @Test
    void shouldKeepAChosenModelThatStoppedAnsweringAndSayWhyWhileABudgetChanges() {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, EACH));
        jdbc.update("UPDATE llm_model SET enabled = false WHERE id = ?", cloud.getId());

        PersonalAiSettingsDTO now =
                saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, BigDecimal.ZERO));

        assertThat(now.cloudModelId()).isEqualTo(cloud.getId());
        assertThat(now.personMonthlyBudgetUsd()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(now.models())
                .filteredOn(model -> model.id().equals(cloud.getId()))
                .singleElement()
                .satisfies(model -> {
                    assertThat(model.tier()).isEqualTo(DataHandlingTier.CLOUD);
                    assertThat(model.problem()).isEqualTo(PersonalModelProblem.DISABLED);
                });
    }

    @Test
    void shouldRefuseToDeleteAModelThatAnswersPersonalConversations() {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, EACH));

        client.delete()
                .uri("/admin/llm/models/{id}", cloud.getId())
                .headers(headers -> headers.setBearerAuth(INSTANCE))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(ProblemDetail.class)
                .value(problem -> assertThat(problem.getDetail()).contains("Questions outside a workspace"));
        assertThat(models.existsById(cloud.getId())).isTrue();
    }

    @Test
    void shouldRefuseToDeleteAModelWhileAnAdminIsChoosingIt() throws Exception {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        EntityTagPrecondition current = EntityTagPrecondition.parse(read().etag());
        var commit = new CountDownLatch(1);
        var deletingSession = new CompletableFuture<Integer>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var choosing = savedButNotCommitted(
                    executor,
                    new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, EACH),
                    current,
                    commit);
            Future<?> deleting = inTransaction(executor, deletingSession, () -> modelService.delete(cloud.getId()));
            try {
                awaitWaitingOn(choosing.session(), deletingSession.get(30, TimeUnit.SECONDS), deleting);
            } finally {
                commit.countDown();
            }
            choosing.done().get(30, TimeUnit.SECONDS);
            assertThatThrownBy(() -> deleting.get(30, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(LlmModelInUseException.class);
        }

        assertThat(models.existsById(cloud.getId())).isTrue();
        assertThat(read().cloudModelId()).isEqualTo(cloud.getId());
    }

    @Test
    void shouldRefuseASecondAdminWhoStartedFromTheSameSettingsWhileTheFirstSaves() throws Exception {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);
        EntityTagPrecondition loaded = EntityTagPrecondition.parse(
                saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, EACH))
                        .etag());
        var commit = new CountDownLatch(1);
        var secondSession = new CompletableFuture<Integer>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var pausing = savedButNotCommitted(
                    executor,
                    new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), BigDecimal.ZERO, EACH),
                    loaded,
                    commit);
            Future<?> second = inTransaction(
                    executor,
                    secondSession,
                    () -> settings.update(
                            new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, BigDecimal.TEN),
                            loaded));
            try {
                awaitWaitingOn(pausing.session(), secondSession.get(30, TimeUnit.SECONDS), second);
            } finally {
                commit.countDown();
            }
            pausing.done().get(30, TimeUnit.SECONDS);
            assertThatThrownBy(() -> second.get(30, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreconditionFailedException.class);
        }

        PersonalAiSettingsDTO now = read();
        assertThat(now.monthlyBudgetUsd()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(now.personMonthlyBudgetUsd()).isEqualByComparingTo(EACH);
    }

    @Test
    void shouldRecordWhoChangedWhatInTheAuditLog() {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);

        saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, EACH));

        assertThat(jdbc.queryForList(
                        "SELECT acting_account_id, (details::jsonb ->> 'personalMonthlyBudgetUsd')::numeric AS everyone,"
                                + " (details::jsonb ->> 'personalPersonMonthlyBudgetUsd')::numeric AS person"
                                + " FROM auth_event WHERE event_type = 'LLM_SETTINGS_CHANGED'"
                                + " AND (details::jsonb ->> 'personalCloudModelId')::bigint = ?",
                        cloud.getId()))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event).containsEntry("acting_account_id", admin);
                    assertThat((BigDecimal) event.get("everyone")).isEqualByComparingTo(SHARED);
                    assertThat((BigDecimal) event.get("person")).isEqualByComparingTo(EACH);
                });
    }

    @Test
    void shouldRefuseABudgetBelowZeroAndAnyoneWhoIsNotAnOrganizationAdmin() {
        put(organizationAdmin(), new UpdatePersonalAiSettingsRequestDTO(null, null, new BigDecimal("-1"), EACH))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        for (String token : List.of(PERSON, INSTANCE)) {
            put(token, new UpdatePersonalAiSettingsRequestDTO(null, null, SHARED, EACH))
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            client.get()
                    .uri(SETTINGS)
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
    }

    /** A save on another thread that holds its locks until {@code commit} opens. */
    private record HeldSave(int session, Future<?> done) {}

    private HeldSave savedButNotCommitted(
            ExecutorService executor,
            UpdatePersonalAiSettingsRequestDTO request,
            EntityTagPrecondition expected,
            CountDownLatch commit)
            throws Exception {
        var session = new CompletableFuture<Integer>();
        Future<?> done = executor.submit(OrganizationJobs.capture(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    try {
                        settings.update(request, expected);
                        session.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                        assertThat(commit.await(30, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    } catch (RuntimeException | AssertionError failure) {
                        session.completeExceptionally(failure);
                        throw failure;
                    }
                })));
        return new HeldSave(session.get(30, TimeUnit.SECONDS), done);
    }

    /** Runs {@code work} in a transaction on another thread, and names its session before the work starts. */
    private Future<?> inTransaction(ExecutorService executor, CompletableFuture<Integer> session, Runnable work) {
        return executor.submit(OrganizationJobs.capture(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    session.complete(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                    work.run();
                })));
    }

    /** Waits until {@code waiting} is done, or until its session {@code waiter} waits for a lock of {@code holder}. */
    private void awaitWaitingOn(int holder, int waiter, Future<?> waiting) {
        Awaitility.await()
                .atMost(20, TimeUnit.SECONDS)
                .until(() -> waiting.isDone()
                        || Boolean.TRUE.equals(jdbc.queryForObject(
                                "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, holder, waiter)));
    }

    private PersonalAiSettingsDTO saved(UpdatePersonalAiSettingsRequestDTO request) {
        return Objects.requireNonNull(put(organizationAdmin(), request)
                .expectStatus()
                .isOk()
                .expectBody(PersonalAiSettingsDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private ProblemDetail refused(UpdatePersonalAiSettingsRequestDTO request) {
        return Objects.requireNonNull(put(organizationAdmin(), request)
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
    }

    /** A change that starts from the settings as they are now. */
    private WebTestClient.ResponseSpec put(String token, UpdatePersonalAiSettingsRequestDTO request) {
        return put(token, read().etag(), request);
    }

    private WebTestClient.ResponseSpec put(
            String token, @Nullable String etag, UpdatePersonalAiSettingsRequestDTO request) {
        Map<String, @Nullable Object> body = new LinkedHashMap<>();
        body.put("inHouseModelId", request.inHouseModelId());
        body.put("cloudModelId", request.cloudModelId());
        body.put("monthlyBudgetUsd", request.monthlyBudgetUsd());
        body.put("personMonthlyBudgetUsd", request.personMonthlyBudgetUsd());
        return put(token, etag, body);
    }

    /**
     * Writes the body by hand: the JSON writer that the test client shares with the server leaves a null value out,
     * and the endpoint refuses a request without a key.
     */
    private WebTestClient.ResponseSpec put(String token, @Nullable String etag, Map<String, @Nullable Object> body) {
        String json = body.entrySet().stream()
                .map(field -> "\"" + field.getKey() + "\":"
                        + (field.getValue() instanceof BigDecimal amount
                                ? amount.toPlainString()
                                : String.valueOf(field.getValue())))
                .collect(Collectors.joining(",", "{", "}"));
        return client.put()
                .uri(SETTINGS)
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    if (etag != null) headers.setIfMatch(etag);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(json)
                .exchange();
    }

    private PersonalAiSettingsDTO read() {
        return Objects.requireNonNull(client.get()
                .uri(SETTINGS)
                .headers(headers -> headers.setBearerAuth(organizationAdmin()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PersonalAiSettingsDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private LlmModel model(LlmDataOperator operator, PricingMode mode) {
        String slug = "personal-settings-" + System.nanoTime();
        LlmModel model =
                LlmCatalogTestFixtures.model(connections.save(LlmCatalogTestFixtures.connection(slug)), slug, slug);
        model.setDataHandling(DataHandlingFacts.of(operator, null));
        model.setContextWindow(100_000);
        model.setMaxOutputTokens(4_000);
        model = models.save(model);
        @Nullable BigDecimal rate = mode == PricingMode.PRICED ? BigDecimal.ONE : null;
        LlmModelPrice price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(mode);
        if (mode == PricingMode.NO_CHARGE) price.setNote("Runs on the organization's own hardware");
        price.setPer1mInputUsd(rate);
        price.setPer1mOutputUsd(rate);
        price.setPer1mCacheReadUsd(rate);
        price.setPer1mCacheWriteUsd(rate);
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        return model;
    }
}
