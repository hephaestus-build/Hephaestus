package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "SlackThread", description = "The opening message and the newest messages of a thread")
public record SlackThreadDTO(
        @NonNull String channelId,

        @NonNull
        @Schema(
                description =
                        "Oldest first. If the thread is long, the older messages between the first and the second one are in earlier")
        List<SlackMessageDTO> messages,

        @Nullable
        @Schema(
                description =
                        "Pass as cursor to the messages of this thread to read older ones; absent if all are here")
        String earlier,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description =
                        "True if Slack is known to have messages of this thread that Hephaestus does not store or show")
        boolean incomplete) {

    @Schema(name = "SlackMessage")
    public record SlackMessageDTO(
            @NonNull @Schema(description = "Slack's own time of the message, which is unique in its channel")
            String id,

            @NonNull Instant sentAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean reply,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean edited,

            @Nullable @Schema(description = "Absent for a person whom Hephaestus does not show by name")
            Visible author,

            @NonNull @Schema(description = "In Slack's markup")
            String text,

            @Nullable String url,

            @Nullable @Schema(description = "Absent if Slack did not confirm any just now")
            SlackMessageExtrasDTO extras) {}

    @Schema(name = "SlackMessageExtras")
    public record SlackMessageExtrasDTO(
            @NonNull Instant observedAt,

            @NonNull @Schema(description = "How often each reaction was used")
            Map<String, Integer> reactions,

            @NonNull List<SlackFileDTO> files) {}

    @Schema(name = "SlackFile")
    public record SlackFileDTO(
            @NonNull String type,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long bytes,

            @Nullable String name) {}

    @Schema(name = "SlackThreadRow")
    public record SlackThreadRowDTO(
            @NonNull String id,

            @NonNull @Schema(description = "Its title is the start of the opening message")
            Visible reference,

            @NonNull String channelId,

            @Nullable
            @Schema(description = "Absent if the opening message is not here or its author is not shown by name")
            Visible author,

            @NonNull Instant startedAt,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "The replies that you can read here, also those that do not match the filter")
            int replies,

            @NonNull
            @Schema(
                    description =
                            "Everybody shown by name with a message that you can read here, in the order in which they joined")
            List<Visible> participants,

            @NonNull Instant lastMessageAt,

            @Nullable @Schema(description = "Absent without a reply, and for a person who is not shown by name")
            Visible lastReplyBy,

            @Nullable
            @Schema(
                    description =
                            "False only if Slack is known to have no reply; absent if a reply can exist that Hephaestus does not store")
            Boolean answered) {}
}
