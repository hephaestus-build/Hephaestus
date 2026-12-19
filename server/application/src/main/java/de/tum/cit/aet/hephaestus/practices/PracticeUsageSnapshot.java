package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import org.jspecify.annotations.Nullable;

public record PracticeUsageSnapshot(@Nullable FeedbackMode feedbackMode, boolean workCopyEnabled)
        implements ConfigAuditSnapshot {}
