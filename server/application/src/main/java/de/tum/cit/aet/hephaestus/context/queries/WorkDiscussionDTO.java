package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The permitted part of the current thread. It is not evidence for a past review. */
public record WorkDiscussionDTO(
        @NonNull String threadTs,
        @NonNull List<WorkMessageDTO> messages,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean partial) {
    static WorkDiscussionDTO from(ThreadDiscussion.Discussion discussion) {
        return new WorkDiscussionDTO(
                discussion.threadTs(),
                discussion.messages().stream().map(WorkMessageDTO::from).toList(),
                discussion.partial());
    }

    public record WorkMessageDTO(
            @NonNull String ts,
            @NonNull Instant sentAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean reply,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean edited,

            @NonNull String author,
            @NonNull String text,
            @Nullable WorkMessageDetailsDTO details,
            @Nullable String authorName,
            @Nullable String url) {
        static WorkMessageDTO from(ThreadDiscussion.Message message) {
            var details = message.details();
            return new WorkMessageDTO(
                    message.ts(),
                    message.sentAt(),
                    message.reply(),
                    message.edited(),
                    message.author(),
                    message.text(),
                    details == null ? null : WorkMessageDetailsDTO.from(details),
                    message.authorName(),
                    message.url());
        }
    }

    public record WorkMessageDetailsDTO(
            @NonNull Instant observedAt,
            @NonNull Map<String, Integer> reactions,
            @NonNull List<WorkAttachmentDTO> files) {
        static WorkMessageDetailsDTO from(ThreadDiscussion.Details details) {
            return new WorkMessageDetailsDTO(
                    details.observedAt(),
                    details.reactions(),
                    details.files().stream()
                            .map(file -> new WorkAttachmentDTO(file.type(), file.bytes(), file.name()))
                            .toList());
        }
    }

    public record WorkAttachmentDTO(
            @NonNull String type,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long bytes,

            @Nullable String name) {}
}
