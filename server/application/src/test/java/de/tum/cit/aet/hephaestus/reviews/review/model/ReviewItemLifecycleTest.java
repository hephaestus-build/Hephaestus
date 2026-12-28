package de.tum.cit.aet.hephaestus.reviews.review.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ReviewItemLifecycleTest extends BaseUnitTest {
    private static final UUID RESULT = UUID.fromString("00000000-0000-0000-0000-000000000042");

    /**
     * pair that a rule or a failure withheld, and one still listed or staged, produced none.
     */
    @ParameterizedTest
    @EnumSource(ReviewItemState.class)
    void shouldTellWhetherItsRunProducedACandidateInEveryState(ReviewItemState state) {
        var member = ReviewItem.builder().state(state).build();
        switch (state) {
            case JUDGED, TRIED -> assertThat(member.producedCandidate()).isTrue();
            case LISTED -> assertThat(member.producedCandidate()).isFalse();
            case WITHHELD -> {
                assertThat(withheld(CandidateRefusal.QUOTE_UNVERIFIED.wireValue())
                                .producedCandidate())
                        .isTrue();
                assertThat(withheld("EXECUTION_FAILED").producedCandidate()).isFalse();
                assertThat(withheld("TEAM_AI_NOT_PERMITTED").producedCandidate())
                        .isFalse();
            }
        }
    }

    private static ReviewItem withheld(String reason) {
        return ReviewItem.builder()
                .state(ReviewItemState.WITHHELD)
                .reason(reason)
                .build();
    }

    @Test
    void shouldJudgeAMembershipWhenEachMoveIsLegal() {
        var member = new ReviewItem();
        member.judge();

        assertThat(member.getState()).isEqualTo(ReviewItemState.JUDGED);
    }

    @Test
    void shouldWithholdAMembershipWithItsReasonAndMessage() {
        var member = new ReviewItem();
        member.withhold("EXECUTION_FAILED", "The practice script stopped.", Instant.EPOCH);

        assertThat(member.getState()).isEqualTo(ReviewItemState.WITHHELD);
        assertThat(member.getReason()).isEqualTo("EXECUTION_FAILED");
        assertThat(member.getAttemptedAt()).isEqualTo(Instant.EPOCH);
        var detail = member.getDetail();
        assertThat(detail).isNotNull();
        assertThat(detail.path("withholdingMessage").asString()).isEqualTo("The practice script stopped.");
    }

    @Test
    void shouldRefuseEveryMoveWhenTheMembershipHasAnOutcome() {
        var judged = new ReviewItem();
        judged.judge();
        var withheld = new ReviewItem();
        withheld.withhold("PLAN_REFUSED");

        for (var member : List.of(judged, withheld)) {
            var before = member.getState();
            assertThatIllegalStateException().isThrownBy(() -> member.judge());
            assertThatIllegalStateException().isThrownBy(() -> member.withhold("LATE"));
            assertThat(member.getState()).isEqualTo(before);
        }
        assertThat(withheld.getReason()).isEqualTo("PLAN_REFUSED");
    }
}
