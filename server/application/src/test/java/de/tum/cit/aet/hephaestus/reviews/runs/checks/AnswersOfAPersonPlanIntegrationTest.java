package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Scope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AnswersOfAPersonPlanIntegrationTest extends BaseIntegrationTest {
    @Test
    void shouldStartFromTheAnswersOfThePersonWhateverTheWorkspaceHolds(@Autowired QueryPlans plans) {
        for (var sql : List.of(
                CriterionAnswersRepository.MINE + "c.ended_at IS NULL",
                CheckSummaryRepository.pieces(new Scope(true, null)))) {
            var read = List.of(sql.replaceAll("(?<!:):\\w+", "?"));
            assertThat(plans.storedQueries(read)).contains("mine");
            assertThat(plans.indexScans(read))
                    .extracting(QueryPlans.IndexScan::index)
                    .contains("idx_check_person_account", "idx_check_person_provider_user")
                    .anyMatch(index -> index.contains("review_check"));
            assertThat(plans.fullScans(read)).isEmpty();
        }
    }
}
