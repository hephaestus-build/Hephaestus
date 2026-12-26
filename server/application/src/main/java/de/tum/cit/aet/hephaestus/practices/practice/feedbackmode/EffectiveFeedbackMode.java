package de.tum.cit.aet.hephaestus.practices.practice.feedbackmode;

import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackModeSource;

public record EffectiveFeedbackMode(FeedbackMode mode, FeedbackModeSource source) {}
