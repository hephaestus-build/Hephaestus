package de.tum.cit.aet.hephaestus.mentoring.settings;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class FeedbackSettingsTest extends BaseUnitTest {

    @Test
    void shouldHoldTheFeedbackOfEarlierReviewsOnlyWhenSendingGoesFromActiveToPaused() {
        var settings = new FeedbackSettings(1);
        settings.changeDelivery(PracticeDeliveryStatus.ACTIVE);
        assertThat(settings.getPauseCount()).isZero();

        settings.changeDelivery(PracticeDeliveryStatus.PAUSED);
        settings.changeDelivery(PracticeDeliveryStatus.PAUSED);
        assertThat(settings.getPauseCount()).isOne();

        settings.changeDelivery(PracticeDeliveryStatus.ACTIVE);
        assertThat(settings.getDeliveryStatus()).isEqualTo(PracticeDeliveryStatus.ACTIVE);
        assertThat(settings.getPauseCount()).isOne();
    }
}
