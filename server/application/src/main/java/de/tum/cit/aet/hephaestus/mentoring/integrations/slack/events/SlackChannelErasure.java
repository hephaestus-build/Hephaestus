package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackEventResources;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackDependencies;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.mentoring.runtime.ToolDisconnects;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.work.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases a Slack channel from the workspace: revokes its consent so ingestion stops, and deletes its stored provider
 * events, its messages, its thread aggregates (which hold {@code participant_account_ids}) and the conversation feedback
 * derived from them. Live erasure redacts tool results that could have copied the stored channel content.
 * Replay uses the recorded cutoff for copying tool results and the recorded decision on the answers, and reads no Slack
 * API.
 *
 * <p>Both lock the workspace and the channel row ({@link SlackChannelLocks}), then hold the context fence of the
 * workspace before they select. So a turn's write in flight commits first and its tool results fall under the cutoff, and
 * a later write finds its sandbox revoked ({@code docs/contributor/transactions.mdx} § Lock in one order).
 */
@Component
@ConditionalOnServerRole
public class SlackChannelErasure {
    private static final Logger log = LoggerFactory.getLogger(SlackChannelErasure.class);

    private final SlackChannelLocks locks;
    private final StoredEvents providerEvents;
    private final SlackThreadRepository threads;
    private final SlackThreadRemoval threadRemoval;
    private final SlackMonitoredChannelRepository channels;
    private final SlackChannelConsentEventRepository consentEvents;
    private final List<ItemErasure> modules;
    private final SlackMessageRepository messages;
    private final SlackChannelMembers members;

    private final ConversationEntryService conversationEntries;
    private final ConversationContextFence contextFence;
    private final ToolDisconnects mentors;
    private final ApplicationEventPublisher events;
    private final PrivacyJournal journal;

    public SlackChannelErasure(
            SlackChannelLocks locks,
            StoredEvents providerEvents,
            SlackThreadRepository threads,
            SlackThreadRemoval threadRemoval,
            SlackMonitoredChannelRepository channels,
            SlackChannelConsentEventRepository consentEvents,
            List<ItemErasure> modules,
            SlackMessageRepository messages,
            SlackChannelMembers members,
            ConversationEntryService conversationEntries,
            ConversationContextFence contextFence,
            ToolDisconnects mentors,
            ApplicationEventPublisher events,
            PrivacyJournal journal) {
        this.locks = locks;
        this.journal = journal;
        this.contextFence = contextFence;
        this.mentors = mentors;
        this.events = events;
        this.providerEvents = providerEvents;
        this.threads = threads;
        this.threadRemoval = threadRemoval;
        this.channels = channels;
        this.consentEvents = consentEvents;
        this.modules = modules;
        this.messages = messages;
        this.members = members;
        this.conversationEntries = conversationEntries;
    }

    @Transactional
    public void erase(long workspaceId, String channelId, Instant erasedAt) {
        locks.hold(workspaceId, channelId);
        fence(workspaceId);
        // Slack's deletion time can precede an activation that Hephaestus recorded before the event arrived.
        Instant collectedSince = collectedSince(workspaceId, channelId, erasedAt, null);
        eraseChannelRows(workspaceId, channelId);
        // Slack may deliver a deletion after its event time, while the channel content is still available.
        Instant copiesErasedThrough = conversationEntries
                .redactCopyingToolResults(workspaceId, null, collectedSince)
                .filter(createdAt -> createdAt.isAfter(erasedAt))
                .orElse(erasedAt);
        if (collectedSince != null) {
            Instant looksErasedThrough = mentors.forgetLooks(workspaceId, collectedSince);
            if (looksErasedThrough.isAfter(copiesErasedThrough)) copiesErasedThrough = looksErasedThrough;
        }
        Instant copiesThrough = copiesErasedThrough;
        journal.record(
                PrivacyJournalKind.SLACK_CHANNEL_ERASED,
                Map.of(
                        "workspaceId", workspaceId,
                        "channelId", new NativeId(channelId),
                        "erasedAt", erasedAt,
                        "copiesErasedThrough", copiesErasedThrough,
                        "collected", collectedSince != null));
        // A recovery manifest lists each channel erasure after its recovery point, with its cutoffs.
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "slack.channel_erased")
                .addKeyValue("workspace.id", workspaceId)
                .addKeyValue("slack.channel.id", channelId)
                .addKeyValue("slack.channel.erased_at", erasedAt)
                .addKeyValue("slack.channel.copies_erased_through", copiesThrough)
                .addKeyValue("slack.channel.collected", collectedSince != null)
                .log("A Slack channel was erased"));
    }

    /**
     * @param collected the live erasure's decision on the answers; absent in an entry written before it was recorded,
     *     so the replay decides from the consent history up to {@code erasedAt}
     */
    @Transactional
    public void replay(
            long workspaceId,
            String channelId,
            Instant erasedAt,
            Instant copiesErasedThrough,
            @Nullable Boolean collected) {
        var channel = locks.hold(workspaceId, channelId);
        fence(workspaceId);
        // A registration after the cutoff starts a new period. The prior revoke or disconnect erased the old rows.
        boolean registeredAgain = channel.isPresent()
                && (channel.get().getCreatedAt().isAfter(erasedAt)
                        || consentEvents.existsByWorkspaceIdAndSlackChannelIdAndToStateAndCreatedAtAfter(
                                workspaceId, channelId, ConsentState.PENDING, erasedAt));
        if (!registeredAgain) eraseChannelRows(workspaceId, channelId);
        // A restored database without the activation holds only results from before it, so no answer used the channel.
        Instant collectedSince = Boolean.FALSE.equals(collected)
                ? null
                : collectedSince(workspaceId, channelId, erasedAt, collected == null ? erasedAt : copiesErasedThrough);
        conversationEntries.redactCopyingToolResults(workspaceId, copiesErasedThrough, collectedSince);
        if (collectedSince != null) mentors.forgetLooks(workspaceId, collectedSince, copiesErasedThrough);
    }

    /** Deletes the stored events of the channel, also those that a server handles now. */
    void deleteEvents(long workspaceId, String channelId) {
        providerEvents.deleteResource(workspaceId, IntegrationKind.SLACK, channelId);
    }

    /** Retire any pinned excerpt while the edit or deletion still holds its message row. */
    void invalidateMessage(long workspaceId, String team, String channel, String ts) {
        events.publishEvent(new SourceErased(workspaceId, SlackDependencies.message(workspaceId, team, channel, ts)));
    }

    /** Ends the stored events of one deleted message that no server handled yet, so none of them stores it later. */
    void endWaiting(long workspaceId, String channelId, String ts) {
        providerEvents.endAbout(workspaceId, IntegrationKind.SLACK, null, SlackEventResources.source(channelId, ts));
    }

    /** Orders the erasure after the turn writes in flight and revokes the workspace's turns when it commits. */
    private void fence(long workspaceId) {
        contextFence.exclude(List.of(workspaceId));
        events.publishEvent(new AgentContextChangedEvent(workspaceId));
    }

    /**
     * Since when Hephaestus collected the channel's messages: the first activation after its latest registration, up to
     * {@code through}, or up to now without it. Null if it collected none. Only a later answer can have used what this
     * period collected. An earlier removal answered for the period before it, so a channel that never activated since
     * takes only the tool results with it. A removal keeps the activation before it. The journal entry records whether
     * the live erasure found an activation, so a replay repeats it. The recorded cutoff is later than the erasure, so a
     * registration after {@code erasedAt} does not replace the period that the erasure ended.
     */
    private @Nullable Instant collectedSince(
            long workspaceId, String channelId, Instant erasedAt, @Nullable Instant through) {
        Instant since = null;
        for (var event :
                consentEvents.findByWorkspaceIdAndSlackChannelIdOrderByCreatedAtAscIdAsc(workspaceId, channelId)) {
            Instant at = event.getCreatedAt();
            if (through != null && at != null && at.isAfter(through)) break;
            if (event.getToState() == ConsentState.PENDING) {
                if (through != null && since != null && at != null && at.isAfter(erasedAt)) break;
                since = null;
            }
            if (event.getToState() == ConsentState.ACTIVE && since == null) since = at;
        }
        return since;
    }

    private void eraseChannelRows(long workspaceId, String channelId) {
        deleteEvents(workspaceId, channelId);
        List<Long> threadIds = threads.findIdsByWorkspaceIdAndSlackChannelId(workspaceId, channelId);
        channels.revokeConsent(workspaceId, channelId);
        members.removeAll(workspaceId, channelId);
        if (!threadIds.isEmpty())
            modules.forEach(module ->
                    module.erase(workspaceId, ThreadEvents.THREAD, threadIds, ItemErasure.Reason.REMOVED_HERE));
        messages.deleteByWorkspaceIdAndSlackChannelId(workspaceId, channelId);
        threadRemoval.remove(workspaceId, threadIds);
    }
}
