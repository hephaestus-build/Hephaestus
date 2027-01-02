package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.conversation;

import com.slack.api.model.block.LayoutBlock;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The fixed notices that can accompany a refusal or a request to link an account. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackNoticeContent {
    private final MessageTeams connections;
    private final ObjectProvider<SlackOnboardingService> onboarding;
    /** Null when the notice can go. */
    @Nullable
    ActionStopReason refusal(ActionAttempt attempt, SlackNotice notice) {
        long workspaceId = Objects.requireNonNull(attempt.workspaceId());
        var recipient = attempt.nativeRecipient();
        if (recipient == null
                || connections
                        .findActive(workspaceId)
                        .filter(team -> team.teamId().equals(recipient.teamId()))
                        .isEmpty()) return ActionStopReason.RECIPIENT_UNAVAILABLE;
        return notice.linkAccount() && onboarding.getIfAvailable() == null ? ActionStopReason.NOT_CONFIGURED : null;
    }

    record Shown(List<LayoutBlock> blocks, String text) {}

    Shown shown(SlackNotice notice) {
        return new Shown(notice.linkAccount() ? onboarding.getObject().linkCtaBlocks() : List.of(), notice.text());
    }
}
