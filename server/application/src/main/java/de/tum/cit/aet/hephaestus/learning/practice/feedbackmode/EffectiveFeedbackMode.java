package de.tum.cit.aet.hephaestus.learning.practice.feedbackmode;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeSource;

public record EffectiveFeedbackMode(FeedbackMode mode, FeedbackModeSource source) {}
