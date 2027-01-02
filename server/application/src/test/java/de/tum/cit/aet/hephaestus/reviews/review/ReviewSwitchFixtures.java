package de.tum.cit.aet.hephaestus.reviews.review;

import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

public final class ReviewSwitchFixtures {

    private ReviewSwitchFixtures() {}

    /** Reviews are on for the organization and never were off. */
    public static ReviewPermission on() {
        var permission = mock(ReviewPermission.class);
        lenient().when(permission.enabled()).thenReturn(true);
        lenient().when(permission.hold()).thenReturn(true);
        return permission;
    }
}
