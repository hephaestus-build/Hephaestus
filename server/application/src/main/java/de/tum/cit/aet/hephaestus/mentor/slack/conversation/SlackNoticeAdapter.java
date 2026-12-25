package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import com.slack.api.model.block.LayoutBlock;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConnections;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.mentor.slack.onboarding.SlackOnboardingService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Executes DM notices with the same fenced Slack transport as completed answers. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackNoticeAdapter implements ActionAdapter {
    private final SlackPostAdapter posts;
    private final ObjectProvider<SlackOnboardingService> onboarding;
    private final SlackConnections connections;
    private final ObjectMapper mapper;

    @Override
    public ActionKind kind() {
        return ActionKind.SLACK_NOTICE;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(SlackNotice.class);
    }

    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode body, boolean writeStarted) {
        // A started notice only reads back behind the fence.
        if (!writeStarted) posts.requireWriteAllowed();
        return true;
    }

    @Override
    public CheckResult check(ActionCheck check) {
        var recipient = check.nativeRecipient();
        String team = recipient == null ? null : recipient.teamId();
        if (team == null) return new CheckResult.Unknown();
        var notice = mapper.treeToValue(check.payload(), SlackNotice.class);
        return posts.checkHistory(
                check,
                team,
                new SlackPostAdapter.Destination(notice.channelId(), notice.threadTs(), notice.postedAfter(), null),
                message -> SlackConversationPosts.isNoticeOf(message, check.deliveryKey()));
    }

    /** A notice ends no domain row. */
    @Override
    public void holdOwner(ActionRef action) {}

    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.WITHHELD;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        long workspaceId = Objects.requireNonNull(attempt.workspaceId());
        var recipient = attempt.nativeRecipient();
        if (recipient == null
                || connections
                        .findActiveTeamId(workspaceId)
                        .filter(teamId -> Objects.equals(teamId, recipient.teamId()))
                        .isEmpty())
            return SlackPostAdapter.unavailable(attempt, ActionStopReason.RECIPIENT_UNAVAILABLE);
        var notice = mapper.treeToValue(attempt.payload(), SlackNotice.class);
        var links = onboarding.getIfAvailable();
        if (notice.linkAccount() && links == null)
            return SlackPostAdapter.unavailable(attempt, ActionStopReason.NOT_CONFIGURED);
        List<LayoutBlock> blocks = notice.linkAccount() && links != null ? links.linkCtaBlocks() : List.of();
        // Only an earlier notice can be older than the edit that asks for this one.
        String oldestTs = attempt.lookFirst() ? notice.postedAfter() : notice.messageTs();
        return posts.postNotice(
                attempt,
                new SlackPostAdapter.Post(
                        new SlackPostAdapter.Destination(notice.channelId(), notice.threadTs(), oldestTs, null),
                        blocks,
                        notice.text()),
                Set.of(),
                1);
    }
}
