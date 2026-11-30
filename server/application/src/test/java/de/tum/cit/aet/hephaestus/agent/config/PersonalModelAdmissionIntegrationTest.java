package de.tum.cit.aet.hephaestus.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agent.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.agent.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.core.auth.AccountDirectoryService;
import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalRoute;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.spi.DataHandlingTier;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Admission reads the committed account under its fence, the instance's caps and the personal assignment. The tier
 * slots and the caps belong to the whole instance, so each test sets both before it runs.
 */
@Tag("integration")
class PersonalModelAdmissionIntegrationTest extends AbstractWorkspaceIntegrationTest {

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
    private AccountDirectoryService accounts;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private LlmModel cloud;

    private long account;

    @BeforeEach
    void setUpTheInstance() {
        assignments.deleteAll();
        cloud = model(LlmDataOperator.PROVIDER);
        assignments.save(new PersonalModelAssignment(DataHandlingTier.CLOUD, cloud, Instant.now()));
        // The test cleanup truncates the seeded singleton, so the test writes the whole row.
        jdbc.update("INSERT INTO instance_llm_settings (id, allow_workspace_connections, personal_monthly_budget_usd,"
                + " personal_account_monthly_budget_usd) VALUES (1, true, 100, 5) ON CONFLICT (id) DO UPDATE SET"
                + " personal_monthly_budget_usd = 100, personal_account_monthly_budget_usd = 5");
        account = accountId(persistUser("personal-admission-" + System.nanoTime()));
        jdbc.update(
                "UPDATE account SET status = 'ACTIVE', ai_choice = 'CLOUD', ai_choice_at = now(),"
                        + " ai_personal_scope_at = now() WHERE id = ?",
                account);
    }

    @Test
    void shouldAdmitAndFreezeTheRouteWhenEverythingHolds() {
        var admitted = inTransaction(() -> admission.admit(account));

        long priceId = Objects.requireNonNull(prices.findByModelIdAndEffectiveToIsNull(cloud.getId())
                .orElseThrow()
                .getId());
        assertThat(admitted)
                .isEqualTo(new PersonalAdmission.Admitted(new PersonalRoute(
                        account,
                        cloud.getId(),
                        cloud.getConnection().getId(),
                        DataHandlingTier.CLOUD,
                        priceId,
                        100_000,
                        4_000)));
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.READY);
    }

    @Test
    void shouldRefuseAnAccountThatIsNotActive() {
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account);

        assertThat(inTransaction(() -> admission.admit(account)))
                .isEqualTo(new PersonalAdmission.Refused(PersonalReadiness.PERSON_UNAVAILABLE));
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.PERSON_UNAVAILABLE);
    }

    @Test
    void shouldAskForConfirmationAgainWhenTheChoiceChangesWithoutOne() {
        accounts.setAiChoice(account, AiChoice.CLOUD);

        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.CONFIRM_SCOPE);

        jdbc.update("UPDATE account SET ai_personal_scope_at = now() WHERE id = ?", account);
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.READY);
    }

    @Test
    void shouldNotBeSetUpWhenTheModelMissesARateOrItsConnectionIsOff() {
        jdbc.update("UPDATE llm_model_price SET per_1m_cache_write_usd = NULL WHERE model_id = ?", cloud.getId());
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.NOT_SET_UP);

        jdbc.update("UPDATE llm_model_price SET per_1m_cache_write_usd = 1 WHERE model_id = ?", cloud.getId());
        jdbc.update(
                "UPDATE llm_connection SET enabled = false WHERE id = ?",
                cloud.getConnection().getId());
        assertThat(admission.status(account)).isEqualTo(PersonalReadiness.NOT_SET_UP);
    }

    @Test
    void shouldFallBackToTheInHouseModelWhenTheCloudModelIsDisabled() {
        LlmModel inHouse = model(LlmDataOperator.OWN_ORGANISATION);
        assignments.save(new PersonalModelAssignment(DataHandlingTier.IN_HOUSE, inHouse, Instant.now()));
        jdbc.update("UPDATE llm_model SET enabled = false WHERE id = ?", cloud.getId());

        var admitted = inTransaction(() -> admission.admit(account));

        assertThat(admitted)
                .isInstanceOfSatisfying(
                        PersonalAdmission.Admitted.class,
                        route -> assertThat(route.route().modelId()).isEqualTo(inHouse.getId()));
    }

    @Test
    void shouldRefuseTheResultAfterAWithdrawalButNotAfterAReassignment() {
        var route = ((PersonalAdmission.Admitted) inTransaction(() -> admission.admit(account))).route();

        jdbc.update(
                "UPDATE personal_model_assignment SET llm_model_id = ? WHERE tier = 'CLOUD'",
                model(LlmDataOperator.PROVIDER).getId());
        assertThat(inTransaction(() -> admission.authorizeResult(route)))
                .as("the granted calls ran on a valid route")
                .isEqualTo(PersonalResultAuthority.AUTHORIZED);

        jdbc.update("UPDATE account SET ai_personal_scope_at = NULL WHERE id = ?", account);
        assertThat(inTransaction(() -> admission.authorizeResult(route)))
                .isEqualTo(PersonalResultAuthority.CONSENT_CHANGED);
    }

    @Test
    void shouldRequireTheCallersTransactionToAdmit() {
        assertThatThrownBy(() -> admission.admit(account)).isInstanceOf(IllegalTransactionStateException.class);
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> work.get()));
    }

    private LlmModel model(LlmDataOperator operator) {
        var connection = connections.save(LlmCatalogTestFixtures.connection("personal-" + System.nanoTime()));
        LlmModel model = LlmCatalogTestFixtures.model(connection, "personal-" + System.nanoTime(), "personal-test");
        model.setDataHandling(DataHandlingFacts.of(operator, null));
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
