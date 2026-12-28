package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import de.tum.cit.aet.hephaestus.reviews.review.BoardStorageData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ProblemLinksIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private ProblemLinks links;

    @Test
    void shouldReturnOnlyMatchingLinksWhenProblemsComeFromTwoWorkspaces() {
        databaseTestUtils.cleanDatabase();
        var own = data.result(data.scenario(), ResultOutcome.NOT_MET, Instant.now());
        var foreign = data.result(data.scenario(), ResultOutcome.NOT_MET, Instant.now());
        var problem = boards.problemOf(own.getId());
        var other = boards.problemOf(foreign.getId());
        long workspaceId = own.getWorkspaceId();

        assertThat(links.parents(workspaceId, List.of(problem, other, problem, UUID.randomUUID())))
                .containsOnly(entry(problem, own.getId()));
        assertThat(links.parents(workspaceId, List.of())).isEmpty();
    }
}
