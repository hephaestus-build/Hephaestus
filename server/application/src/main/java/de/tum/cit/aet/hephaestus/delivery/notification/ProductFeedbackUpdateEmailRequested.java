package de.tum.cit.aet.hephaestus.delivery.notification;

import de.tum.cit.aet.hephaestus.delivery.notification.reports.ProductFeedbackUpdatedEvent;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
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
