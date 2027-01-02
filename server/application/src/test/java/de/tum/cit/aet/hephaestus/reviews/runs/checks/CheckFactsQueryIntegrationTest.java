package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CheckFactsQueryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    CheckFactsQuery query;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldReadOnlyTheNamedResultsOfTheWorkspace() {
        var own = data.scenario();
        var other = data.scenario();
        var named = data.check(own, CheckOutcome.NOT_MET, Instant.now());
        var unnamed = data.check(data.onOtherWork(own), CheckOutcome.MET, Instant.now());
        var foreign = data.check(other, CheckOutcome.NOT_MET, Instant.now());

        assertThat(query.facts(own.workspace().getId(), List.of(named.getId(), foreign.getId(), UUID.randomUUID())))
                .singleElement()
                .satisfies(facts -> {
                    assertThat(facts.id()).isEqualTo(named.getId());
                    assertThat(facts.workspaceId()).isEqualTo(own.workspace().getId());
                    assertThat(facts.about().accountId())
                            .isEqualTo(own.account().getId());
                    assertThat(facts.outcome()).isEqualTo(CheckOutcome.NOT_MET);
                });
        assertThat(query.facts(own.workspace().getId(), List.of(named.getId(), unnamed.getId())))
                .extracting(CheckFacts::id)
                .containsExactlyInAnyOrder(named.getId(), unnamed.getId());
        assertThat(query.facts(own.workspace().getId(), List.of())).isEmpty();
    }

    @Test
    void shouldLetStaffReadOnlyOperationalResultsOfTheWorkspaceWithoutATeam() {
        var own = data.scenario();
        var personal = data.check(own, CheckOutcome.NOT_MET, Instant.now());
        var operational = data.operationalCheck(data.onOtherWork(own), CheckOutcome.NOT_MET, Instant.now());
        var foreign = data.operationalCheck(data.scenario(), CheckOutcome.NOT_MET, Instant.now());

        assertThat(query.readableByStaff(
                        own.workspace().getId(), List.of(personal.getId(), operational.getId(), foreign.getId())))
                .containsExactly(operational.getId());
        assertThat(query.readableByStaff(own.workspace().getId(), List.of())).isEmpty();
    }
}
