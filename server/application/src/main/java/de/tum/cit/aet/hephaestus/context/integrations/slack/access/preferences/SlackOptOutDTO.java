package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "A person whose Slack messages Hephaestus does not read")
@JsonInclude(JsonInclude.Include.ALWAYS)
public record SlackOptOutDTO(
        @NonNull @Schema(description = "Slack user ID") String slackUserId,

        @Schema(description = "The name on the Hephaestus account, or null when no linked account is known") @Nullable
        String name,

        @NonNull @Schema(description = "When the exclusion took effect")
        Instant optedOutAt) {}
