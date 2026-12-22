package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ResultFactsQueryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ResultFactsQuery query;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldReadOnlyTheNamedResultsOfTheWorkspace() {
        var own = data.scenario();
        var other = data.scenario();
        var named = data.result(own, ResultOutcome.NOT_MET, Instant.now());
        var unnamed = data.result(data.onOtherWork(own), ResultOutcome.MET, Instant.now());
        var foreign = data.result(other, ResultOutcome.NOT_MET, Instant.now());

        assertThat(query.facts(own.workspace().getId(), List.of(named.getId(), foreign.getId(), UUID.randomUUID())))
                .singleElement()
                .satisfies(facts -> {
                    assertThat(facts.id()).isEqualTo(named.getId());
                    assertThat(facts.workspaceId()).isEqualTo(own.workspace().getId());
                    assertThat(facts.developerId()).isEqualTo(own.account().getId());
                    assertThat(facts.outcome()).isEqualTo(ResultOutcome.NOT_MET);
                });
        assertThat(query.facts(own.workspace().getId(), List.of(named.getId(), unnamed.getId())))
                .extracting(ResultFacts::id)
                .containsExactlyInAnyOrder(named.getId(), unnamed.getId());
        assertThat(query.facts(own.workspace().getId(), List.of())).isEmpty();
    }

    @Test
    void shouldLetStaffReadOnlyOperationalResultsOfTheWorkspaceWithoutATeam() {
        var own = data.scenario();
        var personal = data.result(own, ResultOutcome.NOT_MET, Instant.now());
        var operational = data.operationalResult(data.onOtherWork(own), ResultOutcome.NOT_MET, Instant.now());
        var foreign = data.operationalResult(data.scenario(), ResultOutcome.NOT_MET, Instant.now());

        assertThat(query.readableByStaff(
                        own.workspace().getId(),
                        List.of(personal.getId(), operational.getId(), foreign.getId()),
                        TeamContent.NONE))
                .containsExactly(operational.getId());
        assertThat(query.readableByStaff(own.workspace().getId(), List.of(), TeamContent.NONE))
                .isEmpty();
    }
}
