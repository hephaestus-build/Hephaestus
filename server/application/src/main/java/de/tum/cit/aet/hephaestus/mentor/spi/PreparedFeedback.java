package de.tum.cit.aet.hephaestus.mentor.spi;

import java.time.Instant;
import java.util.UUID;

public record PreparedFeedback(UUID feedbackId, String packageDigest, Instant preparedAt) {}
