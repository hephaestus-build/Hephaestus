package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import org.jspecify.annotations.Nullable;

public record PracticeUsageSnapshot(@Nullable FeedbackMode feedbackMode, boolean workCopyEnabled)
        implements ConfigAuditSnapshot {}
