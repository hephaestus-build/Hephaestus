package de.tum.cit.aet.hephaestus.mentoring.memory;

import org.jspecify.annotations.Nullable;

/** How a person whom the shared session of an item addresses wants feedback. */
public interface FeedbackPreferenceOnItem {
    long getAccountId();

    /** The name of the practice that it is about. Null when it is about all feedback. */
    @Nullable
    String getPractice();

    String getWords();
}
