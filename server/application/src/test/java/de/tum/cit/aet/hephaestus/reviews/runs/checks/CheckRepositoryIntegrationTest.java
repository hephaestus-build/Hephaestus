package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@Transactional("fixtureTransactionManager")
class CheckRepositoryIntegrationTest extends BaseIntegrationTest {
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
    CheckRepository checks;

    @Autowired
    FindingRepository findings;

    @Autowired
    WorkspaceRepository workspaces;

    @Test
    void resultKeepsItsScalarIdentityAndProofWithoutAJob() {
        var r = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        var saved = checks.findByIdAndWorkspaceId(
                        r.getId(), scenario.workspace().getId())
                .orElseThrow();
        assertThat(saved.getReviewId()).isEqualTo(r.getReviewId());
        assertThat(saved.getAboutAccountId()).isEqualTo(scenarioAccountId);
        assertThat(findings.findSeen(saved.getWorkspaceId(), List.of(r.getId())))
                .hasSize(1);
    }

    @Test
    void foreignWorkspaceCannotReadCheck() {
        var r = data.check(scenario, CheckOutcome.MET, Instant.now());
        // A whole second scenario would wait for the server that the transaction of this test registers.
        var other = fixtureSql.anotherCaller(
                () -> workspaces.save(WorkspaceTestFixtures.activeWorkspace("foreign-check-" + UUID.randomUUID())));
        assertThat(checks.findByIdAndWorkspaceId(r.getId(), other.getId())).isEmpty();
    }

    @Test
    void markingTheNewestResultIncorrectLetsTheOneBeforeItHoldAgain() {
        var at = Instant.now();
        var earlier = data.check(scenario, CheckOutcome.MET, at.minusSeconds(60));
        var newest = data.check(scenario, CheckOutcome.NOT_MET, at);
        assertThat(holdingWith(newest)).extracting(ReviewCheck::getId).containsExactly(newest.getId());
        data.mark(newest, CheckMarkKind.INCORRECT, scenarioAccountId);
        assertThat(holdingWith(newest)).extracting(ReviewCheck::getId).containsExactly(earlier.getId());
    }

    private List<ReviewCheck> holdingWith(ReviewCheck r) {
        return checks.findHolding(
                r.getWorkspaceId(), r.getItemId(), r.getPracticeId(), r.getAboutAccountId(), r.getAboutRole());
    }

    @Test
    void acceptedDoesNotChangeNotMetOutcome() {
        var r = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        data.mark(r, CheckMarkKind.ACCEPTED, scenarioAccountId);
        assertThat(checks.findById(r.getId()).orElseThrow().getOutcome()).isEqualTo(CheckOutcome.NOT_MET);
        assertThat(findings.findSeen(r.getWorkspaceId(), List.of(r.getId()))).hasSize(1);
    }
}
