package de.tum.cit.aet.hephaestus.mentoring.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlannedWords;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The check step of a person's erasure also clears the words that a feedback plan took from the erased check. */
class ErasedResultPlanWordsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PracticesPersonDataCatalog practices;

    @Autowired
    private OwnerScope owners;

    private Scenario scenario;
    private PersonScope person;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario(DefinitionTestFixtures.definition());
        person = new PersonScope(scenario.account().getId(), List.of(), List.of());
    }

    /** The entry is of somebody else, so the person's own step on the plan does not reach the problem. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldForgetTheWordsThatAPlanTookFromAnErasedResultAndKeepWhoWasTold(boolean accountBound) {
        UUID check = data.check(scenario, CheckOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)))
                .getId();
        var told = PlannedWords.of(check);
        var kept = PlannedWords.of(data.check(
                        data.inAnotherWorkspace(scenario),
                        CheckOutcome.NOT_MET,
                        Instant.now().minus(Duration.ofHours(1)))
                .getId());
        var ofChecks = new PersonDataSelection(List.of(new PersonDataSelection.RowKey(Map.of(
                "id", check.toString(),
                "workspace_id", String.valueOf(scenario.workspace().getId())))));
        var checks = practices.contributors().stream()
                .filter(store -> store.store().equals("review_check"))
                .findFirst()
                .orElseThrow();

        transactions.executeWithoutResult(status -> {
            owners.ofPerson(accountBound ? person.accountId() : null, person.identities());
            checks.erase(ofChecks, person);
        });

        assertThat(jdbc.queryForObject("SELECT count(*) FROM review_check WHERE id=?", Long.class, check))
                .isZero();
        assertThat(told.forgotten()).isTrue();
        assertThat(kept.forgotten()).isFalse();
    }
}
