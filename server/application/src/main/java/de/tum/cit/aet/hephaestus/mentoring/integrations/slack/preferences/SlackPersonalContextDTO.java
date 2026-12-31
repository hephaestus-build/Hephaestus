package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.preferences;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The owner's grant to use their personal context in the DMs of this workspace's Slack app.
 *
 * @param granted whether a grant under the current terms is active
 * @param grantedAt when the active grant was given
 * @param termsVersion the current retention and export terms
 */
public record SlackPersonalContextDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean granted,
        @Nullable Instant grantedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int termsVersion) {}
