package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.List;
import org.junit.jupiter.api.Test;

class DeliveredGuidanceIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Test
    void shouldGiveTheGuidanceOfFeedbackThatReachedTheDeveloperAlsoWhenOnlyPartOfItAppeared() {
        var delivered = check();
        bind(piece(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, AT), delivered);
        var partly = check();
        bind(piece(FeedbackDestination.ON_WORK, FeedbackState.FAILED, AT), partly);
        var neverShown = check();
        bind(piece(FeedbackDestination.ON_WORK, FeedbackState.FAILED, null), neverShown);

        assertThat(checks
                        .deliveredGuidance(
                                workspace.getId(), List.of(delivered.getId(), partly.getId(), neverShown.getId()))
                        .stream()
                        .map(CheckRepository.DeliveredGuidance::getCheckId))
                .containsExactlyInAnyOrder(delivered.getId(), partly.getId());
    }
}
