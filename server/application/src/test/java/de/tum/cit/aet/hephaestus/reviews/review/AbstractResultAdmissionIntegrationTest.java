package de.tum.cit.aet.hephaestus.reviews.review;

import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

public abstract class AbstractResultAdmissionIntegrationTest extends BaseIntegrationTest {
    @BeforeEach
    void startReviews(@Autowired ReviewStarts reviewStarts) {
        when(reviewStarts.enabled()).thenReturn(true);
    }
}
