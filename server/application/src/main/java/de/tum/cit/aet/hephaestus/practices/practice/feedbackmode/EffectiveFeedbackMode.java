package de.tum.cit.aet.hephaestus.practices.practice.feedbackmode;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeSource;

public record EffectiveFeedbackMode(FeedbackMode mode, FeedbackModeSource source) {}
