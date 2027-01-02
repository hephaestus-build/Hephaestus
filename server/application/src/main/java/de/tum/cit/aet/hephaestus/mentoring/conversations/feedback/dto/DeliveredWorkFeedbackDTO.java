package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto;

import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record DeliveredWorkFeedbackDTO(
        @Nullable ItemRefDTO item, @NonNull List<DeliveredWorkFeedbackItemDTO> feedback) {
    public DeliveredWorkFeedbackDTO {
        feedback = List.copyOf(feedback);
    }
}
