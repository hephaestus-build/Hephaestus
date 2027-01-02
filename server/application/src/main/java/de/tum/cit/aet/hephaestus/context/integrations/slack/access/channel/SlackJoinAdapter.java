package de.tum.cit.aet.hephaestus.context.integrations.slack.access.channel;

import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionCheck;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionEnded;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionKind;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionRef;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.actions.outbox.CheckResult;
import de.tum.cit.aet.hephaestus.context.actions.outbox.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.actions.outbox.SlackRefusal;
import de.tum.cit.aet.hephaestus.context.actions.outbox.ToolActionAdapter;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Public-channel membership is a fenced, durable effect; unknown writes read membership before any retry. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SlackJoinAdapter implements ToolActionAdapter {
    private static final Duration REREAD = Duration.ofMinutes(1);

    private static final Duration UNTIL_RESUME = Duration.ofMinutes(5);

    /** The restore reason of a join whose workspace has no Slack credential that can read the channel any more. */
    static final String NO_CONNECTION = "NO_CONNECTION";

    /**
     * Slack's answers, and the lookup's own ({@code no_active_slack_connection}), when no credential can make the read.
     * Hephaestus never refreshes a Slack token, so an expired one stays expired until Slack is reconnected.
     */
    private static final Set<String> NO_CREDENTIAL = Set.of(
            "no_active_slack_connection",
            "invalid_auth",
            "account_inactive",
            "token_revoked",
            "token_expired",
            "not_authed");

    /** The restore reason of a join whose Slack app may no longer read the channel. */
    static final String NO_PERMISSION = "NO_PERMISSION";

    /**
     * Slack's answers when the installed app lacks a scope or the right to read. A reconnect that grants the scope
     * changes {@code missing_scope}; a Slack admin changes {@code team_access_not_granted}, {@code ekm_access_denied} and
     * the access rules behind the others. No retry does, so the restore barrier does not wait for one: it would hold
     * every workspace's outbox. The list is explicit: a join that a check ends has no way back, because retrying a
     * failed channel activation queues no new join.
     */
    private static final Set<String> NO_PERMISSION_ERRORS = Set.of(
            "missing_scope",
            "team_access_not_granted",
            "not_allowed_token_type",
            "ekm_access_denied",
            "access_denied",
            "no_permission",
            "channel_is_limited_access",
            "enterprise_is_restricted",
            "accesslimited");

    private final ObjectProvider<SlackMessageService> clients;
    private final SlackMonitoredChannelRepository channels;
    private final SlackChannelConsentEventRepository events;
    private final MessageTeams connections;
    private final Workspaces workspaces;
    private final ObjectMapper mapper;

    @Override
    public ActionKind kind() {
        return SlackChannelJoinActions.KIND;
    }

    /** A join that ends has no way back, so it waits for the resume. */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.WAITS;
    }

    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        var join = mapper.treeToValue(payload, SlackChannelJoin.class);
        long workspace = Objects.requireNonNull(workspaceId);
        // The channel stays locked until the join's start commits, so its setup cannot change in between.
        return channels.findForUpdate(workspace, join.channelId()).isPresent() && wanted(workspace, join);
    }

    /** Hephaestus joins a channel to read it, and says nothing there. */
    @Override
    public @Nullable ActionStopReason switchedOff(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return null;
    }

    @Override
    public boolean toolPaused(@Nullable Long workspaceId, JsonNode payload) {
        return connections.paused(Objects.requireNonNull(workspaceId));
    }

    /** The end of a join changes no channel. The next sync reads the membership. */
    @Override
    public void holdOwner(ActionRef action) {}

    @Override
    public void ended(ActionEnded ended) {}

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        var join = mapper.treeToValue(attempt.payload(), SlackChannelJoin.class);
        var client = clients.getIfAvailable();
        if (client == null || !wanted(workspace, join))
            return attempt.writeStarted()
                    ? new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED)
                    : new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        var lookup = client.lookupConversationDetailed(workspace, join.channelId());
        if (lookup instanceof SlackMessageService.ConversationLookup.Unavailable)
            return attempt.writeStarted() ? new ActionResult.Reread(REREAD) : new ActionResult.Retry(REREAD);
        if (!(lookup instanceof SlackMessageService.ConversationLookup.Found found)
                || found.info().archived()) return new ActionResult.Failed(ActionStopReason.RECIPIENT_UNAVAILABLE);
        if (found.info().member()) return new ActionResult.Done(join.channelId());
        if (found.info().privateChannel()) return new ActionResult.Failed(ActionStopReason.RECIPIENT_UNAVAILABLE);
        if (attempt.writeStarted()) return new ActionResult.Absent(Duration.ZERO, true);
        if (!attempt.fence().beginWrite()) return new ActionResult.Abandoned();
        try {
            client.joinPublicChannel(workspace, join.channelId());
            return new ActionResult.Done(join.channelId());
        } catch (SlackSendException failed) {
            if ("restore_hold".equals(failed.slackError()))
                return new ActionResult.Cancelled(ActionStopReason.SILENCED);
            // The workspace stopped during this attempt, before anything left.
            if (failed.isNotConnected() && !active(workspace)) return new ActionResult.NotWritten(UNTIL_RESUME);
            if (failed.isRefusedForNow()) return new ActionResult.NotWritten(failed.retryAfter(REREAD));
            return failed.isOutcomeUnknown()
                    ? new ActionResult.Reread(REREAD)
                    : new SlackRefusal(failed.slackError()).end(attempt);
        }
    }

    /**
     * Reads the app's membership of the channel for a join that a restore left live. It writes nothing. A join that
     * nobody wants any more, or that no credential can read, ends here instead of holding the restore barrier.
     *
     * <p>A channel that Slack reports gone, archived or private without the app is a complete read without the
     * membership: the join runs again after the barrier lifts, and that run ends it as unavailable.
     */
    @Override
    public CheckResult check(ActionCheck check) {
        Long workspace = check.workspaceId();
        if (workspace == null) return new CheckResult.Unprovable(ActionStopReason.WITHDRAWN.name());
        var join = ActionCheck.decode(() -> mapper.treeToValue(check.payload(), SlackChannelJoin.class));
        if (!wanted(workspace, join)) return new CheckResult.Unprovable(ActionStopReason.WITHDRAWN.name());
        var client = clients.getIfAvailable();
        if (client == null) return new CheckResult.Unprovable(ActionStopReason.NOT_CONFIGURED.name());
        SlackMessageService.ConversationLookup lookup;
        try {
            lookup = client.lookupConversationDetailed(workspace, join.channelId(), ConnectionPurpose.RESTORE_READBACK);
        } catch (MissingCredentialKeyException | CredentialUnreadableException unreadable) {
            return new CheckResult.Unprovable(NO_CONNECTION);
        }
        return switch (lookup) {
            case SlackMessageService.ConversationLookup.Found found
            when found.info().member() -> new CheckResult.Found(join.channelId());
            case SlackMessageService.ConversationLookup.Found _, SlackMessageService.ConversationLookup.NotFound _ ->
                new CheckResult.Absent();
            // A rate limit or a transport error proves nothing: the barrier stays, and the check reads again later.
            case SlackMessageService.ConversationLookup.Unavailable unavailable
            when NO_CREDENTIAL.contains(unavailable.slackError()) -> new CheckResult.Unprovable(NO_CONNECTION);
            case SlackMessageService.ConversationLookup.Unavailable unavailable
            when NO_PERMISSION_ERRORS.contains(unavailable.slackError()) -> new CheckResult.Unprovable(NO_PERMISSION);
            case SlackMessageService.ConversationLookup.Unavailable _ -> new CheckResult.Unknown();
        };
    }

    private boolean active(long workspace) {
        return workspaces.find(workspace).filter(WorkspaceFacts::active).isPresent();
    }

    /** The join's channel row, consent setup and Slack team are still the ones it was proposed for. */
    private boolean wanted(long workspace, SlackChannelJoin join) {
        Long revision = events.findLatestSetupRevision(workspace, join.channelId());
        return channels.findByWorkspaceIdAndSlackChannelId(workspace, join.channelId())
                        .filter(channel -> channel.getId() == join.channelRowId()
                                && channel.getConsentState() != ConsentState.REVOKED
                                && channel.getSlackTeamId().equals(join.teamId()))
                        .isPresent()
                && (revision == null ? 0L : revision) == join.setupRevision()
                && connections
                        .findActive(workspace)
                        .filter(team -> team.teamId().equals(join.teamId()))
                        .isPresent();
    }
}
