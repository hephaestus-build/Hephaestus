package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackEventResources;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackDependencies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.NativeId;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases a Slack channel from the workspace: revokes its consent so ingestion stops, and deletes its stored provider
 * events, its messages, its thread aggregates (which hold {@code participant_account_ids}) and the conversation feedback
 * derived from them. Live erasure redacts tool results that could have copied the stored channel content, and takes back
 * the comments on shared work whose writer had looked at a thread of the channel.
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
    private final SlackMonitoredChannelRepository channels;
    private final SlackChannelConsentEventRepository consentEvents;
    private final SlackChannelContent content;
    private final ConversationContextLocks contextFence;
    private final ConversationCopies mentors;
    private final ApplicationEventPublisher events;
    private final PrivacyJournal journal;

    public SlackChannelErasure(
            SlackChannelLocks locks,
            StoredEvents providerEvents,
            SlackMonitoredChannelRepository channels,
            SlackChannelConsentEventRepository consentEvents,
            SlackChannelContent content,
            ConversationContextLocks contextFence,
            ConversationCopies mentors,
            ApplicationEventPublisher events,
            PrivacyJournal journal) {
        this.locks = locks;
        this.journal = journal;
        this.contextFence = contextFence;
        this.mentors = mentors;
        this.events = events;
        this.providerEvents = providerEvents;
        this.channels = channels;
        this.consentEvents = consentEvents;
        this.content = content;
    }

    /** An admin's revoke or Slack's {@code channel_deleted} ends here now, and not in the retention sweep. */
    @Transactional
    public void erase(long workspaceId, String channelId, Instant erasedAt, EventSteps attempt) {
        if (!attempt.claim("slack.channel.erase")) return;
        locks.hold(workspaceId, channelId);
        fence(workspaceId);
        // Slack's deletion time can precede an activation that Hephaestus recorded before the event arrived.
        Instant collectedSince = collectedSince(workspaceId, channelId, erasedAt, null);
        var threads = content.itemsOf(workspaceId, channelId);
        eraseChannelRows(workspaceId, channelId);
        // A session can look at the channel until its erasure commits, which can be long after Slack's event time.
        Instant looksErasedThrough = collectedSince == null
                ? erasedAt
                : mentors.forgetLooks(workspaceId, collectedSince, since(threads, collectedSince));
        Instant copiesErasedThrough = looksErasedThrough.isAfter(erasedAt) ? looksErasedThrough : erasedAt;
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
                .addKeyValue("slack.channel.copies_erased_through", copiesErasedThrough)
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
        var threads = content.itemsOf(workspaceId, channelId);
        if (!registeredAgain) eraseChannelRows(workspaceId, channelId);
        // A restored database without the activation holds only results from before it, so no answer used the channel.
        Instant collectedSince = Boolean.FALSE.equals(collected)
                ? null
                : collectedSince(workspaceId, channelId, erasedAt, collected == null ? erasedAt : copiesErasedThrough);
        if (collectedSince != null)
            mentors.forgetLooks(workspaceId, collectedSince, copiesErasedThrough, since(threads, collectedSince));
    }

    /** No session could look at a thread before Hephaestus collected the messages. */
    private static Map<Long, Instant> since(List<Long> threads, Instant collectedSince) {
        return threads.stream().distinct().collect(Collectors.toUnmodifiableMap(item -> item, _ -> collectedSince));
    }

    /** Deletes the stored events of the channel, also those that a server handles now. */
    public void deleteEvents(long workspaceId, String channelId) {
        providerEvents.deleteResource(workspaceId, IntegrationKind.SLACK, channelId);
    }

    /** Retire any pinned excerpt while the edit or deletion still holds its message row. */
    public void invalidateMessage(long workspaceId, String team, String channel, String ts) {
        events.publishEvent(new SourceErased(workspaceId, SlackDependencies.message(workspaceId, team, channel, ts)));
    }

    /**
     * Ends what a session wrote after a look at the thread of a deleted message. A session can look at a thread only
     * through its item. The retention can have removed the thread before, also when a new one has its place.
     *
     * @param threadId the stored thread, or null if there is none
     * @return for each item, what a restore needs to end the same again
     */
    public List<Map<String, Object>> forgetMessage(
            long workspaceId, String team, String channel, String ts, String rootTs, @Nullable Long threadId) {
        var items = new TreeSet<>(content.agedItemsOf(workspaceId, team, channel, rootTs));
        if (threadId != null) content.itemOf(workspaceId, threadId).ifPresent(items::add);
        if (items.isEmpty()) return List.of();
        Instant postedAt = Objects.requireNonNullElse(SlackTs.toInstant(ts), Instant.EPOCH);
        Instant through = mentors.forgetItems(workspaceId, items, postedAt);
        return items.stream()
                .map(item ->
                        Map.<String, Object>of("itemId", item, "postedAt", postedAt, "copiesErasedThrough", through))
                .toList();
    }

    /** Ends the stored events of one deleted message that no server handled yet, so none of them stores it later. */
    public void endWaiting(long workspaceId, String channelId, String ts) {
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
        channels.revokeConsent(workspaceId, channelId);
        content.erase(workspaceId, channelId);
    }
}
