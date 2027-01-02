package de.tum.cit.aet.hephaestus.mentoring.conversations;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import org.jspecify.annotations.NonNull;

/**
 * Sources of one kind that an answer's turn opened, or tried to open, counted in the person's terms. It never names a
 * tool, a path or a repository, because a name could outlive the person's access to it.
 */
@Schema(description = "Sources of one kind that Hephaestus opened for an answer, or could not open")
public record ConversationUsedSourceDTO(
        @NonNull Kind kind,

        @Schema(description = "How many repositories, files or searches", requiredMode = RequiredMode.REQUIRED)
        int count) {

    /** What kind of source it is. */
    @Schema(name = "ConversationUsedSourceKind")
    public enum Kind {
        /** Repositories that the turn loaded. */
        REPOSITORY,
        /** Files that the turn read. */
        FILES,
        /** Searches of the earlier messages of this conversation. */
        CONVERSATION_SEARCH,
    }
}
