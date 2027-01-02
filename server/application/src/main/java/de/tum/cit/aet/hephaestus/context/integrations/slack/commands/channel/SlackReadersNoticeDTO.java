package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The notice that tells a channel who can read it in Hephaestus")
public record SlackReadersNoticeDTO(
        @NonNull
        @Schema(
                description = "The exact words of the notice, one entry for each paragraph",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<@NonNull String> paragraphs) {}
