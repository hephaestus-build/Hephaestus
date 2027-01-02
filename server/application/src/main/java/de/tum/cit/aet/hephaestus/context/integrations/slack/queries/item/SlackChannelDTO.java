package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(name = "SlackChannel", description = "A channel that Hephaestus reads and in which you can read threads")
public record SlackChannelDTO(
        @NonNull String id,

        @NonNull @Schema(description = "Without the sign in front")
        String name,

        @Schema(name = "private", requiredMode = Schema.RequiredMode.REQUIRED) @JsonProperty("private")
        boolean restricted,

        @Nullable
        @Schema(description = "When Hephaestus last compared its messages with Slack; absent before the first time")
        Instant updatedAt,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                description = "False if older messages of the monitored period are known to be missing")
        boolean complete) {

    static SlackChannelDTO from(SlackMonitoredChannel channel, boolean restricted) {
        return new SlackChannelDTO(
                channel.getId().toString(),
                Objects.requireNonNullElse(channel.getChannelName(), channel.getSlackChannelId()),
                restricted,
                channel.getHistorySyncedAt(),
                channel.getHistorySyncedAt() != null && channel.getHistoryGapTs() == null);
    }

    @Schema(
            name = "SlackChannelMembers",
            description = "The people of the workspace who linked their Slack account and are in the channel, by name")
    public record SlackChannelMembersDTO(
            @Nullable @Schema(description = "Absent if the members are not known. The list is then empty")
            Instant readAt,

            @NonNull List<SlackChannelMemberDTO> content) {}

    @Schema(name = "SlackChannelMember")
    public record SlackChannelMemberDTO(
            @NonNull PersonDTO person,

            @NonNull @Schema(description = "The person's Slack accounts that are in the channel. At least one")
            List<SlackChannelMembershipDTO> memberships) {}

    @Schema(name = "SlackChannelMembership")
    public record SlackChannelMembershipDTO(
            @NonNull @Schema(description = "The key of one of the person's accounts")
            String accountKey) {}

    @Schema(
            name = "SlackMemberships",
            description = "One Slack account of a person, with the channels in which you can see that it is a member")
    public record SlackMembershipsDTO(
            @NonNull String personKey,

            @NonNull @Schema(description = "The key of this account among the person's accounts")
            String accountKey,

            @NonNull
            @Schema(description = "Ids of channels. An empty list does not say that the account is in no channel")
            List<String> channelIds) {}
}
