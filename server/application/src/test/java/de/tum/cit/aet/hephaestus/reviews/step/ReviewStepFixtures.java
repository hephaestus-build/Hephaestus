package de.tum.cit.aet.hephaestus.reviews.step;

import static org.mockito.Mockito.mock;

/** The routes of a step for a test of the gateway in another package. */
public final class ReviewStepFixtures {
    private ReviewStepFixtures() {}

    /** A mock behind the routes, to check what reached it. */
    public static Object steps() {
        return mock(ReviewSteps.class);
    }

    public static ReviewStepController controller(Object steps) {
        return new ReviewStepController((ReviewSteps) steps);
    }
}
