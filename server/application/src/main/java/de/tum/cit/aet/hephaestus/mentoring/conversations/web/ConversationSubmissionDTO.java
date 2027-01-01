package de.tum.cit.aet.hephaestus.mentoring.conversations.web;

import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationTurnDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;

@Schema(description = "A stored question and the turn that answers it")
public record ConversationSubmissionDTO(
        @NonNull ConversationTurnDTO turn, @NonNull ConversationEntryDTO question) {}
