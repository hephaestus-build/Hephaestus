package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging;

import com.slack.api.model.block.LayoutBlock;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService.EphemeralMessage;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService.HomeView;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService.Reader;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** The direct interaction replies permitted by {@code docs/contributor/outbox.mdx#effect-boundary}. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SlackInteractiveReplyAdapter {
    private final SlackMessageService client;

    public void sendEphemeralForWorkspace(
            long workspaceId, String channelId, String actingUserId, List<LayoutBlock> blocks, String text) {
        client.sendEphemeralForWorkspace(workspaceId, channelId, actingUserId, blocks, text);
    }

    public void sendEphemeralForTeam(
            long workspaceId,
            String teamId,
            Reader reader,
            EphemeralMessage message,
            ConnectionPurpose purpose,
            BooleanSupplier eligible) {
        client.sendEphemeralForTeam(workspaceId, teamId, reader, message, purpose, eligible);
    }

    public void publishHomeView(
            long workspaceId,
            String teamId,
            String actingUserId,
            HomeView home,
            ConnectionPurpose purpose,
            BooleanSupplier eligible) {
        client.publishHomeView(workspaceId, teamId, actingUserId, home, purpose, eligible);
    }
}
