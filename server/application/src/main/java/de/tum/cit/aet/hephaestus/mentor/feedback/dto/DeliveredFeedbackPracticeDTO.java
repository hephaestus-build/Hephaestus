package de.tum.cit.aet.hephaestus.mentor.feedback.dto;

import org.jspecify.annotations.NonNull;

public record DeliveredFeedbackPracticeDTO(
        @NonNull String slug, @NonNull String name) {}
