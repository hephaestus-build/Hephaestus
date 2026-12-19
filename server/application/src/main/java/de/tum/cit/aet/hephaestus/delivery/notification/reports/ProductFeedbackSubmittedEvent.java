package de.tum.cit.aet.hephaestus.delivery.notification.reports;

import java.time.Instant;
import java.util.UUID;

public record ProductFeedbackSubmittedEvent(UUID feedbackId, Instant submittedAt, Kind kind) {
    public enum Kind {
        BUG,
        IDEA,
        FEEDBACK
    }
}
