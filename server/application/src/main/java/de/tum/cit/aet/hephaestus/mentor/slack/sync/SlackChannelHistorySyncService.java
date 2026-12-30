package de.tum.cit.aet.hephaestus.mentor.slack.sync;

import com.slack.api.model.Message;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.delivery.action.SlackRefusal;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackLiveMessage;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.HistoryPage;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService.MemberPage;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.slack.retention.SlackRetentionSweeper;
import de.tum.cit.aet.hephaestus.mentor.slack.webhook.SlackChannelMessageHandler;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Replays {@code conversations.history} and {@code conversations.replies} (every thread's in the first window after
 * activation, then only where the stored thread is short) for every ACTIVE monitored
 * channel through the SAME consent-gated ingest stack the event path uses — Slack's Events API drops an event after
 * three failed retries within ~6 minutes, so an outage longer than that would otherwise lose messages permanently.
 *
 * <p><strong>Consent invariants:</strong>
 * <ul>
 *   <li>The fetch floor is {@code max(ingest_after, retention cutoff, last watermark)}. A first activation reads the
 *       channel's history from before its announcement; content older than the retention window is never even
 *       requested. An ACTIVE channel with no announcement stamp is skipped (fail closed).</li>
 *   <li>Every message flows through {@link SlackIngestService#ingestChannelMessage}/{@code editMessage}, which
 *       re-check channel consent, the monitoring period, and the per-person opt-out firewall per message; the
 *       insert is idempotent ({@code ON CONFLICT DO NOTHING}), so overlap with delivered events is free.</li>
 *   <li>Channel consent is re-read before every API request, so a channel revoked mid-sync stops consuming budget
 *       immediately.</li>
 *   <li>The first read after activation keeps only the authors who are in the channel now. What it leaves out is a
 *       history gap, like what it cannot read. It reads the member list before the first history page. A failed or
 *       empty list ends the run without a watermark advance.</li>
 *   <li>A resume never reads the pause: resuming a channel stamps the watermark to the resume instant
 *       (see {@code SlackChannelConsentService}), and PAUSED/PENDING/REVOKED channels are not in the sync set.</li>
 *   <li>A message that Slack no longer holds is removed only through {@link SlackHistoryReconciler}, which owns what
 *       proves an absence. Paused and revoked channels are not read, so only the {@code message_deleted} event covers
 *       them while they stay that way.</li>
 * </ul>
 *
 * <p>The watermark advances when a channel's window completed cleanly (cursor exhausted, no errors); a partial window
 * is re-fetched next night. A window that one run's whole budget cannot read keeps what was read (the newest messages
 * first) and advances too. Otherwise it would repeat forever and hold every channel behind it.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelHistorySyncService {

    private static final Logger log = LoggerFactory.getLogger(SlackChannelHistorySyncService.class);
    private static final int MEMBER_PAGE_LIMIT = 1000;
    private static final String SLACKBOT = "USLACKBOT";

    private final SlackMonitoredChannelRepository monitoredChannelRepository;
    private final SlackThreadRepository threadRepository;
    private final SlackMessageService slackMessageService;
    private final SlackIngestService ingestService;
    private final MessageHistory history;
    private final SlackHistoryReconciler reconciler;
    private final SlackSyncProperties properties;
    private final Clock clock;

    public SlackChannelHistorySyncService(
            SlackMonitoredChannelRepository monitoredChannelRepository,
            SlackThreadRepository threadRepository,
            SlackMessageService slackMessageService,
            SlackIngestService ingestService,
            MessageHistory history,
            SlackHistoryReconciler reconciler,
            SlackSyncProperties properties,
            Clock clock) {
        this.monitoredChannelRepository = monitoredChannelRepository;
        this.threadRepository = threadRepository;
        this.slackMessageService = slackMessageService;
        this.ingestService = ingestService;
        this.history = history;
        this.reconciler = reconciler;
        this.properties = properties;
        this.clock = clock;
    }

    /** Reconcile one workspace's ACTIVE channels within the request budget. Returns a summary for logging. */
    public WorkspaceSyncSummary syncWorkspace(long workspaceId) {
        return syncWorkspace(workspaceId, () -> false);
    }

    public WorkspaceSyncSummary syncWorkspace(long workspaceId, BooleanSupplier cancelled) {
        return sync(workspaceId, cancelled, null);
    }

    /**
     * Reconcile a single ACTIVE channel — the consent-activation kick's entry point, the Slack counterpart of
     * {@code OutlineDocumentSyncService#syncCollection}.
     *
     * <p>Scoped to one channel rather than reusing the workspace pass so consenting one channel cannot spend
     * the workspace's whole request budget replaying every other channel that happens to be behind. Idempotent
     * and safe to fire repeatedly: {@code lastHistorySyncedTs} is the floor and {@link SlackSyncBudget} the
     * pacing, exactly as on the nightly path, so a kick with nothing to fetch makes zero API calls.
     *
     * <p>A disconnect deletes the channel's row, so a read that was queued before it finds no channel, also when the
     * same channel is registered again.
     */
    public WorkspaceSyncSummary syncChannel(long workspaceId, long channelRowId, BooleanSupplier cancelled) {
        return sync(workspaceId, cancelled, channelRowId);
    }

    private WorkspaceSyncSummary sync(long workspaceId, BooleanSupplier cancelled, @Nullable Long channelRowId) {
        // One run reads one connection, so a team that connects during the run gets no question about this team's
        // channels.
        MessageGrant connection = slackMessageService
                .connection(workspaceId)
                .filter(active -> !active.teamId().isBlank())
                .orElse(null);
        if (connection == null) return WorkspaceSyncSummary.notConnected();
        SlackSyncBudget historyBudget =
                new SlackSyncBudget(properties.historyRequestBudget(), properties.historyRequestInterval());
        SlackSyncBudget repliesBudget =
                new SlackSyncBudget(properties.repliesRequestBudget(), properties.historyRequestInterval());
        Instant now = clock.instant();
        String retentionFloor = SlackTs.ofInstant(now.minus(Duration.ofDays(retentionWindowDays(workspaceId))));
        List<SlackMonitoredChannel> channels =
                monitoredChannelRepository.findForHistorySync(workspaceId, ConsentState.ACTIVE).stream()
                        .filter(c -> connection.teamId().equals(c.getSlackTeamId())
                                && Long.valueOf(connection.connectionId()).equals(c.getConnectionId()))
                        .filter(c -> channelRowId == null || channelRowId.equals(c.getId()))
                        .toList();

        int synced = 0;
        int skipped = 0;
        long ingested = 0;
        int failed = 0;
        AtomicBoolean repliesBudgetExhausted = new AtomicBoolean();
        Set<String> failedChannels = new HashSet<>();
        boolean connectionEnded = false;
        for (SlackMonitoredChannel channel : channels) {
            if (cancelled.getAsBoolean() || !historyBudget.available()) {
                skipped += channels.size() - synced - skipped;
                break;
            }
            try {
                Long count = syncChannel(
                        connection,
                        channel,
                        retentionFloor,
                        historyBudget,
                        repliesBudget,
                        repliesBudgetExhausted,
                        now,
                        cancelled);
                if (count == null) {
                    skipped++;
                } else {
                    synced++;
                    ingested += count;
                }
            } catch (RuntimeException e) {
                if (hasLostConnection(e)) {
                    // No channel failed, so none is marked or goes behind the others. The next run reads them all.
                    connectionEnded = true;
                    failed++;
                    skipped += channels.size() - synced - skipped;
                    log.warn("slack.sync: the connection of workspaceId={} ended during its history sync", workspaceId);
                    break;
                }
                // `failed` is the signal the runner elevates to SUCCEEDED_WITH_WARNINGS; `skipped` is a
                // coarse "not synced this pass" figure that also covers benign nothing-to-sync channels.
                skipped++;
                failed++;
                failedChannels.add(channel.getSlackChannelId());
                // It goes behind the others, so a channel that keeps failing takes no run's whole budget from them.
                monitoredChannelRepository.deferHistorySync(workspaceId, channel.getSlackChannelId(), now);
                String reason = reasonOf(e);
                monitoredChannelRepository.recordHistorySyncError(
                        workspaceId, channel.getSlackChannelId(), "History sync failed (" + reason + ")");
                log.warn(
                        "slack.sync: history sync failed for workspaceId={} channelId={} (watermark not advanced): {}",
                        workspaceId,
                        channel.getSlackChannelId(),
                        reason);
            }
        }
        // The pass over older messages runs last and only at night: a consent kick stays bounded to its channel's
        // window.
        if (channelRowId == null && !connectionEnded && !cancelled.getAsBoolean()) {
            failed += reconciler.reconcileOlder(
                    connection,
                    channels.stream()
                            .filter(c -> !failedChannels.contains(c.getSlackChannelId()))
                            .toList(),
                    retentionFloor,
                    cancelled);
        }
        return new WorkspaceSyncSummary(
                channels.size(),
                synced,
                skipped,
                ingested,
                historyBudget.used() + repliesBudget.used(),
                !historyBudget.available() || repliesBudgetExhausted.get(),
                failed);
    }

    /** The connection that the run reads ended or holds no token. One that was made since gets a run of its own. */
    static boolean hasLostConnection(RuntimeException e) {
        return e instanceof SlackSendException slack && slack.isNotConnected();
    }

    /** A Slack error code, or the exception's type: never Slack's free text. */
    static String reasonOf(RuntimeException e) {
        return e instanceof SlackSendException slack && SlackRefusal.isCode(slack.slackError())
                ? slack.slackError()
                : e.getClass().getSimpleName();
    }

    /**
     * Sync one channel's window. Returns the number of messages routed through ingest when the watermark advanced, or
     * {@code null} when the channel was skipped (no announcement stamp, consent flipped mid-sync, budget out).
     */
    private @Nullable Long syncChannel(
            MessageGrant connection,
            SlackMonitoredChannel channel,
            String retentionFloor,
            SlackSyncBudget historyBudget,
            SlackSyncBudget repliesBudget,
            AtomicBoolean repliesBudgetExhausted,
            Instant windowEnd,
            BooleanSupplier cancelled) {
        long workspaceId = connection.workspaceId();
        String channelId = channel.getSlackChannelId();
        Instant announcedAt = channel.getConsentAnnouncedAt();
        Instant ingestAfter = channel.getIngestAfter();
        if (announcedAt == null || ingestAfter == null) {
            // An ACTIVE channel is always stamped at activation; a missing stamp fails closed, like ingest.
            return null;
        }
        String floor = SlackTs.max(
                SlackTs.max(SlackTs.ofInstant(ingestAfter), retentionFloor), channel.getLastHistorySyncedTs());
        String latest = SlackTs.ofInstant(windowEnd);
        if (floor == null || SlackTs.compare(floor, latest) >= 0) {
            return null;
        }

        List<SlackLiveMessage> stored =
                reconciler.stored(workspaceId, channel.getSlackTeamId(), channelId, floor, latest);
        Map<String, Message> returned = new HashMap<>();
        long ingested = 0;
        // Only a window that gets a whole budget and still does not fit is passed; with less, it waits for its turn.
        boolean wholeHistoryBudget = historyBudget.used() == 0;
        boolean wholeRepliesBudget = repliesBudget.used() == 0;
        boolean readToTheEnd = true;
        // The window that activation opened ends after the announcement. Until one run completes it, its whole range
        // counts as a history gap.
        boolean firstWindow = SlackTs.compare(channel.getLastHistorySyncedTs(), SlackTs.ofInstant(announcedAt)) < 0;
        String gap = null;
        // The first read keeps only the authors who are in the channel now.
        Set<String> members = null;
        if (firstWindow) {
            members = readMembers(connection, channelId, cancelled);
            if (members == null) {
                return null; // cancelled: no watermark advance, read again next night
            }
        }
        String cursor = null;
        do {
            // Re-check consent before every request: a channel revoked mid-sync must stop consuming budget, and its
            // just-erased history must not be re-fetched.
            ConsentState state = monitoredChannelRepository
                    .findConsentState(workspaceId, connection.connectionId(), channel.getSlackTeamId(), channelId)
                    .orElse(null);
            if (state != ConsentState.ACTIVE) {
                return null;
            }
            if (!historyBudget.acquire(cancelled)) {
                if (!wholeHistoryBudget || historyBudget.available() || cancelled.getAsBoolean()) {
                    return null; // no watermark advance, re-fetched next night
                }
                readToTheEnd = false;
                // Pages come newest first, so everything older than the oldest message read here stays unread.
                gap = SlackTs.max(
                        gap, returned.keySet().stream().min(SlackTs::compare).orElse(latest));
                break;
            }
            HistoryPage page = slackMessageService.fetchHistoryPage(
                    connection, channelId, floor, latest, cursor, properties.historyPageLimit());
            if (cancelled.getAsBoolean()) return null;
            for (Message message : page.messages()) {
                returned.put(message.getTs(), message);
                Routed routed = routeThroughIngest(channel, message, members);
                if (routed == Routed.INGESTED) reconciler.updateDetails(connection, channel, message, page.scopes());
                ingested += routed == Routed.INGESTED ? 1 : 0;
                if (routed == Routed.LEFT_CHANNEL) {
                    gap = SlackTs.max(gap, message.getTs());
                }
                // In the first window the stored thread proves nothing: a live reply that arrives after Slack answered
                // this page can make the counts match while an older reply is still unread.
                if (firstWindow && !properties.repliesEnabled() && hasReplies(message)) {
                    // Nothing sent these replies live and no run reads them: the thread is not whole.
                    gap = SlackTs.max(gap, message.getTs());
                }
                if (properties.repliesEnabled()
                        && hasReplies(message)
                        && (firstWindow || hasReplyGap(workspaceId, channel.getSlackTeamId(), channelId, message))) {
                    ReplySync replySync = syncReplies(
                            connection,
                            channel,
                            message,
                            floor,
                            members,
                            repliesBudget,
                            repliesBudgetExhausted,
                            cancelled);
                    ingested += replySync.ingested();
                    if (replySync.leftChannel()) {
                        gap = SlackTs.max(gap, message.getTs());
                    }
                    if (!replySync.complete()) {
                        if (!wholeRepliesBudget || repliesBudget.available() || cancelled.getAsBoolean()) {
                            return null;
                        }
                        gap = SlackTs.max(gap, message.getTs());
                    }
                }
            }
            cursor = page.nextCursor();
        } while (cursor != null);

        if (readToTheEnd) {
            // A reply the budget leaves unread here is compared later, by the pass over older messages.
            reconciler.removeAbsent(connection, channel, stored, returned, repliesBudget, cancelled);
        } else {
            // A message that was not read proves no deletion.
            log.warn(
                    "slack.sync: window of workspaceId={} channelId={} needs more than one run's history budget",
                    workspaceId,
                    channelId);
        }
        if (!firstWindow && gap != null) {
            monitoredChannelRepository.recordHistoryGap(workspaceId, channelId, gap);
        }
        if (monitoredChannelRepository.advanceHistoryWatermark(workspaceId, channelId, latest, clock.instant()) != 1) {
            return null;
        }
        if (firstWindow) {
            // Whatever lies before the floor stays unread, so a thread that began there is never a whole one.
            monitoredChannelRepository.closeFirstHistoryWindow(workspaceId, channelId, latest, SlackTs.max(gap, floor));
        }
        return ingested;
    }

    /**
     * Route one fetched message through the gated ingest stack, applying the same author/subtype filters as the
     * event-path handler ({@link SlackChannelMessageHandler#CONTENT_BEARING_SUBTYPES}). Returns whether it was
     * eligible (the ingest stack itself may still refuse it — consent gates run inside).
     */
    private Routed routeThroughIngest(SlackMonitoredChannel channel, Message message, @Nullable Set<String> members) {
        if (message.getBotId() != null) {
            return Routed.IGNORED;
        }
        String subtype = message.getSubtype() == null ? "" : message.getSubtype();
        if (!subtype.isEmpty() && !SlackChannelMessageHandler.CONTENT_BEARING_SUBTYPES.contains(subtype)) {
            return Routed.IGNORED;
        }
        String text = message.getText() == null ? "" : message.getText();
        if ("file_share".equals(subtype) && text.isBlank()) {
            return Routed.IGNORED;
        }
        // A message without a person (no author, or Slackbot) says nothing about who is in the channel: ingest decides.
        String author = message.getUser();
        if (members != null && author != null && !SLACKBOT.equals(author) && !members.contains(author)) {
            return Routed.LEFT_CHANNEL;
        }
        String teamId = channel.getSlackTeamId();
        String channelId = channel.getSlackChannelId();
        if (message.getEdited() != null) {
            ingestService.editMessage(
                    teamId,
                    channelId,
                    new SlackIngestService.Edit(
                            message.getTs(),
                            message.getThreadTs(),
                            message.getUser(),
                            text,
                            message.getEdited().getTs()),
                    EventSteps.untracked());
        } else {
            ingestService.ingestChannelMessage(
                    teamId,
                    channelId,
                    new SlackIngestService.ChannelMessage(
                            message.getTs(), message.getThreadTs(), message.getUser(), text),
                    EventSteps.untracked());
        }
        return Routed.INGESTED;
    }

    /** What the sync did with one fetched message. */
    private enum Routed {
        /** The message went to the ingest stack, which may still refuse it. */
        INGESTED,
        /** Not content: a bot, a system subtype or an empty file. */
        IGNORED,
        /** Its author is no longer in the channel, so the first read leaves it out. */
        LEFT_CHANNEL
    }

    /**
     * The people in the channel now, or {@code null} when the run was cancelled. A failed read throws, and the channel
     * is read again next night: a first read never guesses who is a member. The pages are few (1000 people each) and
     * do not draw on the history budget.
     */
    private @Nullable Set<String> readMembers(MessageGrant connection, String channelId, BooleanSupplier cancelled) {
        Set<String> members = new HashSet<>();
        Set<String> cursors = new HashSet<>();
        String cursor = null;
        do {
            if (cancelled.getAsBoolean()) {
                return null;
            }
            MemberPage page = slackMessageService.fetchMemberPage(connection, channelId, cursor, MEMBER_PAGE_LIMIT);
            members.addAll(page.members());
            cursor = page.nextCursor();
            if (cursor != null && (!cursors.add(cursor) || cursors.size() >= 10))
                throw new SlackSendException(connection.workspaceId(), channelId, "incomplete_member_list");
        } while (cursor != null);
        if (members.isEmpty()) {
            // The app is in the channel, so an empty list is no answer. Closing the window on it would leave the whole
            // window unread for good.
            throw new SlackSendException(connection.workspaceId(), channelId, "empty_member_list");
        }
        return members;
    }

    private static boolean hasReplies(Message parent) {
        String latestReply = parent.getLatestReply();
        Integer replyCount = parent.getReplyCount();
        return (latestReply != null && !latestReply.isBlank()) || (replyCount != null && replyCount > 0);
    }

    /** Reply-gap detector: the parent claims more/nearer replies than our thread aggregate has seen. */
    private boolean hasReplyGap(long workspaceId, String teamId, String channelId, Message parent) {
        String latestReply = parent.getLatestReply();
        Integer replyCount = parent.getReplyCount();
        SlackThread thread = threadRepository
                .findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(
                        workspaceId, teamId, channelId, parent.getTs())
                .orElse(null);
        if (thread == null) {
            return true; // parent has replies we have never aggregated
        }
        if (latestReply != null && !latestReply.isBlank() && SlackTs.compare(latestReply, thread.getLastTs()) > 0) {
            return true;
        }
        // The stored count includes the root and Slack's reply count does not, so an equal count is one reply short.
        return replyCount != null && replyCount > 0 && replyCount >= thread.getMessageCount();
    }

    /** Fetch a gapped thread's replies (bounded by the replies budget) through the same ingest stack. */
    private ReplySync syncReplies(
            MessageGrant connection,
            SlackMonitoredChannel channel,
            Message parent,
            String floor,
            @Nullable Set<String> members,
            SlackSyncBudget repliesBudget,
            AtomicBoolean repliesBudgetExhausted,
            BooleanSupplier cancelled) {
        long ingested = 0;
        boolean leftChannel = false;
        String cursor = null;
        do {
            if (!repliesBudget.acquire(cancelled)) {
                repliesBudgetExhausted.set(true);
                log.debug(
                        "slack.sync: replies budget exhausted for workspaceId={} channelId={} thread={}",
                        connection.workspaceId(),
                        channel.getSlackChannelId(),
                        parent.getTs());
                return new ReplySync(ingested, false, leftChannel);
            }
            HistoryPage page = slackMessageService.fetchRepliesPage(
                    connection,
                    channel.getSlackChannelId(),
                    parent.getTs(),
                    floor,
                    cursor,
                    properties.historyPageLimit());
            if (cancelled.getAsBoolean()) return new ReplySync(ingested, false, leftChannel);
            for (Message reply : page.messages()) {
                if (parent.getTs().equals(reply.getTs())) {
                    continue; // Slack includes the parent in conversations.replies
                }
                Routed routed = routeThroughIngest(channel, reply, members);
                if (routed == Routed.INGESTED) reconciler.updateDetails(connection, channel, reply, page.scopes());
                ingested += routed == Routed.INGESTED ? 1 : 0;
                leftChannel |= routed == Routed.LEFT_CHANNEL;
            }
            cursor = page.nextCursor();
        } while (cursor != null);
        return new ReplySync(ingested, true, leftChannel);
    }

    private record ReplySync(long ingested, boolean complete, boolean leftChannel) {}

    private int retentionWindowDays(long workspaceId) {
        int configured = history.retentionDays(workspaceId);
        return Math.min(configured, SlackRetentionSweeper.MAX_RETENTION_DAYS);
    }

    /**
     * One workspace's sync outcome, for the scheduler's summary log. {@code failed} counts channels whose
     * history sync or deletion check threw (a genuine partial failure); {@code failed > 0} is the
     * signal {@code SlackIntegrationSyncRunner} maps to {@code SUCCEEDED_WITH_WARNINGS}.
     */
    public record WorkspaceSyncSummary(
            int channels,
            int synced,
            int skipped,
            long ingested,
            int requestsUsed,
            boolean budgetExhausted,
            int failed) {
        /** The workspace has no ACTIVE Slack connection, so nothing was attempted and no budget was spent. */
        public static WorkspaceSyncSummary notConnected() {
            return new WorkspaceSyncSummary(0, 0, 0, 0L, 0, false, 0);
        }
    }
}
