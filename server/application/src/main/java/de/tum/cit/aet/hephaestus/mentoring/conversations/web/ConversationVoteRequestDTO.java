package de.tum.cit.aet.hephaestus.mentoring.conversations.web;

import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationEntryDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.NonNull;

@Schema(description = "The developer's vote on one of Hephaestus's messages")
public record ConversationVoteRequestDTO(@NotNull ConversationEntryDTO.@NonNull Vote vote) {}
