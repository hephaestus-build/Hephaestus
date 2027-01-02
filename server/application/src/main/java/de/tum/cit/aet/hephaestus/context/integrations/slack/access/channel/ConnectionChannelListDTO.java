package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The channels that a Slack connection includes")
public record ConnectionChannelListDTO(@NonNull List<ConnectionChannelDTO> channels) {}
