package de.tum.cit.aet.hephaestus.reviews.practices.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ResultAdmissionPolicyTest extends BaseUnitTest {

    /** #5527 row 7: the team AI rule names a review that no model may read before every other reason. */
    @Test
    void shouldWithholdEveryMemberOfRefusedTeamWorkWithTheTeamReasonBeforeAnyOther() {
        var assessment = new ResultAdmissionPolicy.Assessment(
                true,
                new HistoryCustody(false, false, List.of(), List.of(), List.of()),
                true,
                ReviewWithholdings.STALE_ROLLOUT_REVISION,
                Set.of());

        assertThat(assessment.reason(5L)).isEqualTo(ReviewStopReason.TEAM_AI_NOT_PERMITTED.name());
        assertThat(assessment.reason(null)).isEqualTo(ReviewStopReason.TEAM_AI_NOT_PERMITTED.name());
    }

    /** #5527 row 12: a rule that cannot be read is no answer: the assessment throws before it reads anything else. */
    @Test
    void shouldThrowWhenTheTeamAiRuleCannotBeRead() {
        var workspaces = mock(WorkspaceQueries.class);
        var custody = mock(HistoryCustodyQuery.class);
        var policy = new ResultAdmissionPolicy(workspaces, mock(MembershipReviewSelection.class), custody, (ws, id) -> {
            throw new IllegalStateException("The rule cannot be read");
        });

        assertThatThrownBy(() ->
                        policy.assess(1L, Review.builder().id(UUID.randomUUID()).build(), UUID.randomUUID()))
                .hasMessage("The rule cannot be read");
        verifyNoInteractions(workspaces, custody);
    }
}
