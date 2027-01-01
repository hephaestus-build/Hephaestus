package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.delivery;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public final class FeedbackTargetResolverMocks {
    private FeedbackTargetResolverMocks() {}

    /** A resolver for which every target still stands at the place it has. */
    public static FeedbackTargetResolver unmoved() {
        var targets = mock(FeedbackTargetResolver.class);
        when(targets.current(any())).thenAnswer(call -> call.getArgument(0));
        return targets;
    }
}
