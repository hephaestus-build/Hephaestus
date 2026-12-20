package de.tum.cit.aet.hephaestus.mentor.conversation.dto;

import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * The discussion of one team review, as a reader reads it. It names no person but a message's author, and it is read
 * only through the content audience guard (ADR 0167 decision 3).
 */
public record TeamDiscussionDTO(
        @Schema(description = "The review's thread; absent while the review has no discussion") @Nullable
        UUID threadId,

        @NonNull CursorPageDTO<TeamEntryDTO> entries) {}
