package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Objects;

/** How a practice chooses the mode of its feedback. */
public sealed interface PracticeFeedbackMode {
    record NotDecided() implements PracticeFeedbackMode {}

    record FollowsWorkspace() implements PracticeFeedbackMode {}

    record Own(FeedbackMode mode) implements PracticeFeedbackMode {
        public Own {
            Objects.requireNonNull(mode);
        }
    }
}
