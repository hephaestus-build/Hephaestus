package de.tum.cit.aet.hephaestus.notifications.delivery;

import de.tum.cit.aet.hephaestus.notifications.delivery.reports.ProductFeedbackUpdatedEvent;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ProductFeedbackUpdateEmailRequested(
        UUID feedbackId,
        long accountId,
        ProductFeedbackUpdatedEvent.Kind kind,
        @ContentFree @Nullable String issueUrl,
        boolean publicIssue,
        Instant requestedAt,
        Instant expiresAt) {}
