package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

class FeedbackWorkflowErasureUpgradeIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PersonDataService personData;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ObjectMapper mapper;

    @Test
    void shouldFinishAnErasureThatSelectedTheRetiredFeedbackStores() throws Exception {
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long operator =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long person = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Writer")).getId());
        var id = personData.preview(operator, person, List.of()).request().getId();
        personData.requestErasure(id, operator, true, false);

        var receipt = new PersonDataStoreReceipt(0, Instant.parse("2026-12-01T12:00:00Z"), operator);
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update(
                """
                UPDATE person_data_request SET selected_again_at=now(),
                    selections_json=(CAST(selections_json AS jsonb) || CAST(? AS jsonb))::text,
                    counts_json=(CAST(counts_json AS jsonb) || CAST(? AS jsonb))::text,
                    completed_json=(CAST(completed_json AS jsonb) || CAST(? AS jsonb))::text
                WHERE id=?
                """,
                "{\"review_composition_basis\":{\"rows\":[]},\"composer_transcript_part\":{\"rows\":[]}}",
                "{\"review_composition_basis\":0,\"composer_transcript_part\":0}",
                mapper.writeValueAsString(
                        Map.of("review_composition_basis", receipt, "composer_transcript_part", receipt)),
                id);
        owner.execute(PracticeMigrationFixture.statement("-feat-feedback-workflow.xml", 2));

        personData.run(id);

        var request = personData.get(id).request();
        assertThat(request.getState())
                .as("erasure failure: %s", request.getFailureCode())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(PersonDataStoreReceipt.read(mapper, request.getCompletedJson()))
                .containsKey("review_step")
                .doesNotContainKeys("review_composition_basis", "composer_transcript_part");
    }
}
