package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.CheckSummaryRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionAnswersRepository;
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
            // On an empty table, PostgreSQL can take the unique index for a person: it skips the columns before it.
            // It can also merge the whole index of provider people, which holds nothing.
            assertThat(plans.indexScans(read))
                    .anyMatch(scan -> scan.index().contains("check_person")
                            && scan.condition().contains("account_id = "))
                    .anyMatch(scan -> scan.index().equals("idx_check_person_provider_user")
                            || (scan.index().contains("check_person")
                                    && scan.condition().contains("provider_user_id = ")))
                    .extracting(QueryPlans.IndexScan::index)
                    .anyMatch(index -> index.contains("review_check"));
            assertThat(plans.fullScans(read)).isEmpty();
        }
    }
}
