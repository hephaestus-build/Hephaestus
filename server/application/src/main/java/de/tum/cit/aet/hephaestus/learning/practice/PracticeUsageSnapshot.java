package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

public record PracticeUsageSnapshot(@Nullable FeedbackMode feedbackMode, boolean workCopyEnabled)
        implements ConfigAuditSnapshot {}
