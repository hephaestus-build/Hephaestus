package de.tum.cit.aet.hephaestus.profile.preferences;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * How a person whom the shared session of an item addresses wants feedback.
 *
 * @param practice the name of the practice that it is about, or null when it is about all feedback
 */
@NamedInterface(name = "preferences", propagate = false)
public record FeedbackPreferenceOnItem(
        long accountId, @Nullable String practice, String words) {}
