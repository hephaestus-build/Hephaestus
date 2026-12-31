package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class ResultRepositoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    @Autowired
    ResultRepository results;

    @Autowired
    SightingRepository sightings;

    @Test
    void resultKeepsItsScalarIdentityAndProofWithoutAJob() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var saved = results.findByIdAndWorkspaceId(
                        r.getId(), scenario.workspace().getId())
                .orElseThrow();
        assertThat(saved.getReviewId()).isEqualTo(r.getReviewId());
        assertThat(saved.getAboutAccountId()).isEqualTo(scenarioAccountId);
        assertThat(saved.getEvidenceVersion()).isEqualTo((short) 1);
        assertThat(sightings.findSeen(saved.getWorkspaceId(), List.of(r.getId())))
                .hasSize(1);
    }

    @Test
    void foreignWorkspaceCannotReadResult() {
        var r = data.result(scenario, ResultOutcome.MET, Instant.now());
        var other = data.scenario();
        assertThat(results.findByIdAndWorkspaceId(r.getId(), other.workspace().getId()))
                .isEmpty();
    }

    @Test
    void markingTheNewestResultIncorrectLetsTheOneBeforeItHoldAgain() {
        var at = Instant.now();
        var earlier = data.result(scenario, ResultOutcome.MET, at.minusSeconds(60));
        var newest = data.result(scenario, ResultOutcome.NOT_MET, at);
        assertThat(holdingWith(newest)).extracting(Result::getId).containsExactly(newest.getId());
        data.mark(newest, ResultMarkKind.INCORRECT, scenarioAccountId);
        assertThat(holdingWith(newest)).extracting(Result::getId).containsExactly(earlier.getId());
    }

    private List<Result> holdingWith(Result r) {
        return results.findHolding(
                r.getWorkspaceId(), r.getItemId(), r.getPracticeId(), r.getAboutAccountId(), r.getAboutRole());
    }

    @Test
    void acceptedDoesNotChangeNotMetOutcome() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        data.mark(r, ResultMarkKind.ACCEPTED, scenarioAccountId);
        assertThat(results.findById(r.getId()).orElseThrow().getOutcome()).isEqualTo(ResultOutcome.NOT_MET);
        assertThat(sightings.findSeen(r.getWorkspaceId(), List.of(r.getId()))).hasSize(1);
    }
}
