package de.tum.cit.aet.hephaestus.profile.preferences;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** How a person whom the shared session of an item addresses wants feedback. */
@NamedInterface(name = "preferences", propagate = false)
public interface FeedbackPreferenceOnItem {
    long getAccountId();

    /** The name of the practice that it is about. Null when it is about all feedback. */
    @Nullable
    String getPractice();

    String getWords();
}
