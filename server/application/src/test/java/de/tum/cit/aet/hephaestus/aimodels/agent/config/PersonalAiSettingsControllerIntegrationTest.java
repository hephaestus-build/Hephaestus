package de.tum.cit.aet.hephaestus.aimodels.agent.config;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalReadiness;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** An admin's settings decide whether a person who allowed personal conversations can start one. */
@Tag("integration")
class PersonalAiSettingsControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String ADMIN = "mock-jwt-token-for-admin-user";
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
    private JdbcTemplate jdbc;

    private long account;

    @BeforeEach
    void setUpAnAdminAndAPersonWhoAllowedIt() {
        assignments.deleteAll();
        persistUser("admin");
        account = accountId(persistUser("testuser"));
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " ai_personal_scope_at = now() WHERE id = ?",
                account);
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

        assertThat(problem.getProperties()).containsEntry("declaredTier", "IN_HOUSE");
        PersonalAiSettingsDTO now = read();
        assertThat(now.cloudModelId()).isNull();
        assertThat(now.monthlyBudgetUsd())
                .as("the budgets of the refused change")
                .isNull();
    }

    @Test
    void shouldRefuseAModelWithoutACompletePrice() {
        LlmModel unpriced = model(LlmDataOperator.PROVIDER, PricingMode.UNPRICED);

        ProblemDetail problem = refused(new UpdatePersonalAiSettingsRequestDTO(null, unpriced.getId(), SHARED, EACH));

        assertThat(problem.getProperties()).containsEntry("problem", "PRICE_INCOMPLETE");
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
                .headers(headers -> headers.setBearerAuth(ADMIN))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(ProblemDetail.class)
                .value(problem -> assertThat(problem.getDetail()).contains("still use it"));
        assertThat(models.existsById(cloud.getId())).isTrue();
    }

    @Test
    void shouldRecordWhoChangedWhatInTheAuditLog() {
        LlmModel cloud = model(LlmDataOperator.PROVIDER, PricingMode.PRICED);

        saved(new UpdatePersonalAiSettingsRequestDTO(null, cloud.getId(), SHARED, EACH));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type = 'LLM_SETTINGS_CHANGED'"
                                + " AND (details::jsonb ->> 'personalCloudModelId')::bigint = ?",
                        Long.class,
                        cloud.getId()))
                .isOne();
    }

    @Test
    void shouldRefuseABudgetBelowZeroAndAnyoneWhoIsNotAnInstanceAdmin() {
        put(ADMIN, new UpdatePersonalAiSettingsRequestDTO(null, null, new BigDecimal("-1"), EACH))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        put(PERSON, new UpdatePersonalAiSettingsRequestDTO(null, null, SHARED, EACH))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        client.get()
                .uri(SETTINGS)
                .headers(headers -> headers.setBearerAuth(PERSON))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    private PersonalAiSettingsDTO saved(UpdatePersonalAiSettingsRequestDTO request) {
        return Objects.requireNonNull(put(ADMIN, request)
                .expectStatus()
                .isOk()
                .expectBody(PersonalAiSettingsDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private ProblemDetail refused(UpdatePersonalAiSettingsRequestDTO request) {
        return Objects.requireNonNull(put(ADMIN, request)
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec put(String token, UpdatePersonalAiSettingsRequestDTO request) {
        return client.put()
                .uri(SETTINGS)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange();
    }

    private PersonalAiSettingsDTO read() {
        return Objects.requireNonNull(client.get()
                .uri(SETTINGS)
                .headers(headers -> headers.setBearerAuth(ADMIN))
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
        price.setPer1mInputUsd(rate);
        price.setPer1mOutputUsd(rate);
        price.setPer1mCacheReadUsd(rate);
        price.setPer1mCacheWriteUsd(rate);
        price.setEffectiveFrom(Instant.now());
        prices.save(price);
        return model;
    }
}
